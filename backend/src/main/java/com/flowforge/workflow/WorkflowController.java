package com.flowforge.workflow;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.flowforge.auth.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workflows")
@PreAuthorize("hasRole('WORKFLOW_ADMIN')")
public class WorkflowController {
    public record Create(@NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{0,63}") String code,
                         @NotBlank @Size(max = 160) String name) {}

    public record Expected(@NotNull @Min(0) Long expectedDraftVersion) {}

    public record Draft(@NotNull @Min(0) Long expectedDraftVersion,
                        @NotNull @Size(max = 30) List<PurchasePolicy.Stage> stages) {}

    private final WorkflowService workflows;
    private final PurchaseRouting routing;

    public WorkflowController(WorkflowService workflows, PurchaseRouting routing) {
        this.workflows = workflows;
        this.routing = routing;
    }

    @GetMapping
    public List<WorkflowRepository.Definition> list(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return workflows.list(page, size);
    }

    @PostMapping
    public ResponseEntity<WorkflowRepository.Definition> create(@Valid @RequestBody Create body,
                                                               @AuthenticationPrincipal Jwt jwt) {
        var created = workflows.create(body.code(), body.name(), CurrentActor.from(jwt).userId());
        return ResponseEntity.created(URI.create("/api/v1/workflows/" + created.id())).body(created);
    }

    @GetMapping("/published-definitions")
    @PreAuthorize("hasAnyRole('WORKFLOW_ADMIN','AUDITOR')")
    public List<WorkflowRepository.PublishedDefinition> publishedDefinitions(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return workflows.publishedDefinitions(page, size);
    }

    @GetMapping("/{id}")
    public WorkflowRepository.Definition get(@PathVariable UUID id) {
        return workflows.get(id);
    }

    @PostMapping("/{id}/drafts")
    public WorkflowRepository.Definition createDraft(@PathVariable UUID id, @Valid @RequestBody Draft body,
                                                     @AuthenticationPrincipal Jwt jwt) {
        return workflows.saveDraft(id, body.expectedDraftVersion(), new PurchasePolicy(body.stages()), true,
                CurrentActor.from(jwt).userId());
    }

    @PatchMapping("/{id}")
    public WorkflowRepository.Definition updateDraft(@PathVariable UUID id, @Valid @RequestBody Draft body,
                                                     @AuthenticationPrincipal Jwt jwt) {
        return workflows.saveDraft(id, body.expectedDraftVersion(), new PurchasePolicy(body.stages()), false,
                CurrentActor.from(jwt).userId());
    }

    @PostMapping("/{id}/validate")
    public Map<String, Boolean> validate(@PathVariable UUID id, @Valid @RequestBody Expected body) {
        workflows.validate(id, body.expectedDraftVersion());
        return Map.of("valid", true);
    }

    @PostMapping("/{id}/publish")
    public WorkflowRepository.Version publish(@PathVariable UUID id, @Valid @RequestBody Expected body,
                                              @AuthenticationPrincipal Jwt jwt) {
        return workflows.publish(id, body.expectedDraftVersion(), CurrentActor.from(jwt).userId());
    }

    @GetMapping("/{id}/versions")
    @PreAuthorize("hasAnyRole('WORKFLOW_ADMIN','AUDITOR')")
    public List<WorkflowRepository.Version> versions(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return workflows.versions(id, page, size);
    }

    @GetMapping("/{id}/versions/{version}")
    @PreAuthorize("hasAnyRole('WORKFLOW_ADMIN','AUDITOR')")
    public WorkflowRepository.Version version(@PathVariable UUID id, @PathVariable UUID version) {
        return workflows.version(id, version);
    }

    @PatchMapping("/{id}/status")
    public WorkflowRepository.Definition retire(@PathVariable UUID id, @Valid @RequestBody Expected body,
                                                 @AuthenticationPrincipal Jwt jwt) {
        return workflows.retire(id, body.expectedDraftVersion(), CurrentActor.from(jwt).userId());
    }

    @PostMapping("/{id}/versions/{version}/preview")
    public PurchaseRouting.Route preview(@PathVariable UUID id, @PathVariable UUID version,
                                         @RequestBody PurchaseInput.Payload body) {
        return routing.preview(id, version, PurchaseInput.from(body));
    }
}
