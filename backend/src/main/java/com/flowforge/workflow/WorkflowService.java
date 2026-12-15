package com.flowforge.workflow;

import java.util.List;
import java.util.UUID;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.common.web.ApiFailure;
import com.flowforge.common.web.BusinessJson;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkflowService {
    private final WorkflowRepository repository;
    private final BusinessJson json;
    private final SecurityAudit audit;

    public WorkflowService(WorkflowRepository repository, BusinessJson json, SecurityAudit audit) {
        this.repository = repository;
        this.json = json;
        this.audit = audit;
    }

    List<WorkflowRepository.Definition> list(int page, int size) {
        return repository.list(size, (long) page * size);
    }

    List<WorkflowRepository.PublishedDefinition> publishedDefinitions(int page, int size) {
        return repository.publishedDefinitions(size, (long) page * size);
    }

    WorkflowRepository.Definition get(UUID id) {
        return repository.find(id, false).orElseThrow(WorkflowService::missing);
    }

    List<WorkflowRepository.Version> versions(UUID id, int page, int size) {
        get(id);
        return repository.versions(id, size, (long) page * size);
    }

    WorkflowRepository.Version version(UUID id, UUID version) {
        return repository.version(id, version).orElseThrow(WorkflowService::missing);
    }

    @Transactional
    public WorkflowRepository.Definition create(String code, String name, UUID actor) {
        UUID id = UUID.randomUUID();
        if (!repository.insert(id, code, name.strip(), actor)) {
            throw conflict("WORKFLOW_CODE_IN_USE", "The workflow code is already in use.");
        }
        audit.record("WORKFLOW_CREATED", actor, "WORKFLOW", id);
        return get(id);
    }

    @Transactional
    public WorkflowRepository.Definition saveDraft(UUID id, long expected, PurchasePolicy policy,
                                                    boolean create, UUID actor) {
        var definition = lock(id, expected);
        if (create != definition.draft().isEmpty()) {
            throw conflict("WORKFLOW_DRAFT_STATE", create ? "A draft already exists." : "Create a draft first.");
        }
        repository.saveDraft(id, json.write(policy));
        audit.record(create ? "WORKFLOW_DRAFT_CREATED" : "WORKFLOW_DRAFT_UPDATED", actor, "WORKFLOW", id);
        return get(id);
    }

    void validate(UUID id, long expected) {
        var definition = get(id);
        assertVersion(definition, expected);
        validateDraft(definition);
    }

    @Transactional
    public WorkflowRepository.Version publish(UUID id, long expected, UUID actor) {
        var definition = lock(id, expected);
        var version = repository.publish(id, validateDraft(definition), actor);
        audit.record("WORKFLOW_PUBLISHED", actor, "WORKFLOW_VERSION", version.workflowVersionId());
        return version;
    }

    @Transactional
    public WorkflowRepository.Definition retire(UUID id, long expected, UUID actor) {
        var definition = lock(id, expected);
        if (!"ACTIVE".equals(definition.status())) {
            throw conflict("WORKFLOW_NOT_ACTIVE", "Only an active workflow can be retired.");
        }
        repository.status(id, "RETIRED");
        audit.record("WORKFLOW_RETIRED", actor, "WORKFLOW", id);
        return get(id);
    }

    private PurchasePolicy validateDraft(WorkflowRepository.Definition definition) {
        if (definition.draft().isEmpty()) {
            throw conflict("WORKFLOW_DRAFT_MISSING", "The workflow has no draft to validate or publish.");
        }
        var policy = json.decode(definition.draft().toString(), PurchasePolicy.class);
        policy.validate();
        for (var stage : policy.stages()) {
            if (stage.departmentId()!=null && !repository.activeDepartment(stage.departmentId()))
                throw PurchasePolicy.invalid("Select an active department.");
            if (repository.role(stage.assigneeRole()) == null) {
                throw PurchasePolicy.invalid("The approval role must exist in the database.");
            }
        }
        return policy;
    }

    private WorkflowRepository.Definition lock(UUID id, long expected) {
        var definition = repository.find(id, true).orElseThrow(WorkflowService::missing);
        assertVersion(definition, expected);
        return definition;
    }

    private void assertVersion(WorkflowRepository.Definition definition, long expected) {
        if (definition.draftVersion() != expected) {
            throw conflict("STALE_WORKFLOW_DRAFT", "Reload the workflow before making this change.");
        }
    }

    private static ApiFailure missing() {
        return new ApiFailure(HttpStatus.NOT_FOUND, "WORKFLOW_NOT_FOUND", "Workflow or published version was not found.");
    }

    private static ApiFailure conflict(String code, String detail) {
        return new ApiFailure(HttpStatus.CONFLICT, code, detail);
    }
}
