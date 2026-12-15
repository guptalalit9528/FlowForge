package com.flowforge.requests;

import java.util.List;
import java.util.UUID;

import com.flowforge.audit.PurchaseEvents;
import com.flowforge.authorization.RecordAuthorization;
import com.flowforge.common.web.ApiFailure;
import com.flowforge.common.web.BusinessJson;
import com.flowforge.identity.RoleCode;
import com.flowforge.requests.PurchaseViews.Detail;
import com.flowforge.requests.PurchaseViews.Request;
import com.flowforge.requests.PurchaseViews.Revision;
import com.flowforge.requests.PurchaseViews.Status;
import com.flowforge.requests.PurchaseViews.Timeline;
import com.flowforge.workflow.PurchaseInput;
import com.flowforge.workflow.PurchaseRouting;
import com.flowforge.workflow.PurchaseRouting.Route;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PurchaseService {
    private final PurchaseOptions options;
    private final PurchaseRepository requests;
    private final ApprovalTaskRepository tasks;
    private final PurchaseRouting routing;
    private final IdempotentCommand idempotency;
    private final PurchaseEvents events;
    private final RecordAuthorization authorization;
    private final BusinessJson json;

    public PurchaseService(PurchaseRepository requests, ApprovalTaskRepository tasks, PurchaseRouting routing,
                           IdempotentCommand idempotency, PurchaseEvents events, RecordAuthorization authorization,
                           BusinessJson json, PurchaseOptions options) {
        this.options=options;
        this.requests = requests;
        this.tasks = tasks;
        this.routing = routing;
        this.idempotency = idempotency;
        this.events = events;
        this.authorization = authorization;
        this.json = json;
    }

    @Transactional
    public Request createDraft(UUID actor, String code, PurchaseInput input) {
        requireRequester(actor);
        if (!requests.workflowExists(code)) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "WORKFLOW_NOT_FOUND", "The workflow code was not found.");
        }
        UUID request = UUID.randomUUID();
        options.resolve(actor,code,null);
        requests.insertDraft(request, actor, code, input);
        events.append("REQUEST_DRAFT_CREATED", actor, request, 0, null, false);
        return get(request);
    }

    @Transactional
    public Request editDraft(UUID actor, UUID request, long expected, PurchaseInput input) {
        Request header = lockOwned(actor, request);
        header.status().require(Status.DRAFT);
        requireVersion(header, expected);
        requests.editDraft(request, input);
        events.append("REQUEST_DRAFT_UPDATED", actor, request, 0, null, false);
        return get(request);
    }

    @Transactional
    public Request submit(UUID actor, String code, PurchaseInput input, String key, UUID preview) {
        return idempotency.run(actor, "REQUEST_SUBMIT", key, preview==null ? List.of("new", code, input) : List.of("new",code,input,preview), 201, Request.class, () -> {
            requireRequester(actor);
            UUID request = UUID.randomUUID();
            UUID version = options.resolve(actor,code,preview);
            Route route = routing.evaluate(version, input);
            requests.insertSubmitted(request, actor, version);
            return recordSubmission(actor, request, 1, input, route, "REQUEST_SUBMITTED");
        }, Request::requestId);
    }

    @Transactional
    public Request submitDraft(UUID actor, UUID request, long expected, String key, UUID preview) {
        return idempotency.run(actor, "REQUEST_SUBMIT", key, preview==null ? List.of(request, expected) : List.of(request,expected,preview), 200, Request.class, () -> {
            Request header = lockOwned(actor, request);
            header.status().require(Status.DRAFT);
            requireVersion(header, expected);
            PurchaseInput input = json.decode(requests.payload(header), PurchaseInput.class);
            UUID version = options.resolve(actor,header.workflowCode(),preview);
            Route route = routing.evaluate(version, input);
            requests.submitDraft(request, version);
            return recordSubmission(actor, request, 1, input, route, "REQUEST_SUBMITTED");
        }, Request::requestId);
    }

    @Transactional
    public Request resubmit(UUID actor, UUID request, int expected, PurchaseInput input, String key) {
        return idempotency.run(actor, "REQUEST_RESUBMIT", key, List.of(request, expected, input), 200, Request.class,
                () -> {
                    Request header = lockOwned(actor, request);
                    header.status().require(Status.RETURNED_FOR_CORRECTION);
                    if (header.currentRevision() != expected) {
                        throw new ApiFailure(HttpStatus.CONFLICT, "STALE_REQUEST_REVISION",
                                "Reload the request before resubmitting a correction.");
                    }
                    int revision = expected + 1;
                    Route route = routing.evaluate(header.workflowVersionId(), input);
                    requests.resubmit(request, revision);
                    events.append("REQUEST_CORRECTED", actor, request, revision, null, false);
                    return recordSubmission(actor, request, revision, input, route, "REQUEST_RESUBMITTED");
                }, Request::requestId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(Authentication actor, UUID request) {
        Request header = visible(actor, request);
        return new Detail(header, json.read(requests.payload(header)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Request status(Authentication actor, UUID request) {
        return visible(actor, request);
    }

    @Transactional(readOnly = true)
    public List<Request> list(Authentication actor, int page, int size, Status status) {
        return requests.list(authorization.requestScope(actor), size, (long) page * size, status);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Revision> revisions(Authentication actor, UUID request, int page, int size) {
        visible(actor, request);
        return requests.revisions(request, size, (long) page * size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Timeline timeline(Authentication actor, UUID request, int page, int size) {
        visible(actor, request);
        long offset = (long) page * size;
        return new Timeline(tasks.history(request, size, offset), events.list(request, size, offset));
    }

    private Request recordSubmission(UUID actor, UUID request, int revision, PurchaseInput input, Route route,
                                     String action) {
        UUID department=requests.department(request,revision,actor);
        requests.insertRevision(request, revision, actor, input, route);
        var first = route.stages().getFirst();
        var assignment = tasks.createWaiting(request, route.workflowVersionId(), revision, actor, first, department);
        for (var stage : route.stages().subList(1, route.stages().size())) {
            tasks.createWaiting(request, route.workflowVersionId(), revision, actor, stage, department);
        }
        events.append(action, actor, request, revision, null, true);
        tasks.activate(assignment.taskId(), assignment.assigneeId(), first.slaSeconds());
        events.append("APPROVAL_TASK_ACTIVATED", actor, request, revision, assignment.taskId(), true);
        return get(request);
    }

    private Request lockOwned(UUID actor, UUID request) {
        Request header = requests.get(request, true).filter(row -> row.requesterId().equals(actor))
                .orElseThrow(PurchaseService::notFound);
        requireRequester(actor);
        return header;
    }

    private void requireRequester(UUID actor) {
        if (!authorization.lockActiveRole(actor, RoleCode.REQUESTER)) {
            throw new AccessDeniedException("An enabled requester account is required.");
        }
    }

    private Request visible(Authentication actor, UUID request) {
        if (!authorization.canReadRequest(actor, request)) {
            throw notFound();
        }
        return get(request);
    }

    private Request get(UUID request) {
        return requests.get(request, false).orElseThrow(PurchaseService::notFound);
    }

    private static void requireVersion(Request header, long expected) {
        if (header.version() != expected) {
            throw new ApiFailure(HttpStatus.CONFLICT, "STALE_REQUEST_DRAFT", "Reload the draft before changing it.");
        }
    }

    static ApiFailure notFound() {
        return new ApiFailure(HttpStatus.NOT_FOUND, "REQUEST_NOT_FOUND", "The request was not found.");
    }
}
