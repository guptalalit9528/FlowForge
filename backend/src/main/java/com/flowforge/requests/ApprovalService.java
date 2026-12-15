package com.flowforge.requests;

import java.util.List;
import java.util.UUID;

import com.flowforge.audit.PurchaseEvents;
import com.flowforge.auth.CurrentActor;
import com.flowforge.authorization.RecordAuthorization;
import com.flowforge.common.web.ApiFailure;
import com.flowforge.identity.RoleCode;
import com.flowforge.requests.PurchaseViews.Request;
import com.flowforge.requests.PurchaseViews.Status;
import com.flowforge.requests.PurchaseViews.Task;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApprovalService {
    public enum Action { APPROVE, REJECT, RETURN_FOR_CORRECTION }

    public record Receipt(UUID decisionId, UUID requestId, UUID taskId, int revision,
                          Status status, UUID nextTaskId) {}

    private final PurchaseRepository requests;
    private final ApprovalTaskRepository tasks;
    private final RecordAuthorization authorization;
    private final IdempotentCommand idempotency;
    private final PurchaseEvents events;

    public ApprovalService(PurchaseRepository requests, ApprovalTaskRepository tasks,
                           RecordAuthorization authorization, IdempotentCommand idempotency, PurchaseEvents events) {
        this.requests = requests;
        this.tasks = tasks;
        this.authorization = authorization;
        this.idempotency = idempotency;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<Task> inbox(JwtAuthenticationToken authentication, int page, int size, boolean history) {
        UUID actor = actor(authentication);
        long offset = (long) page * size;
        return history ? tasks.decisions(actor, size, offset) : tasks.inbox(actor, size, offset);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Task task(JwtAuthenticationToken authentication, UUID task) {
        if (!authorization.canReadTask(authentication, task)) {
            throw taskNotFound();
        }
        return tasks.find(task).orElseThrow(ApprovalService::taskNotFound);
    }

    @Transactional
    public Receipt decide(JwtAuthenticationToken authentication, UUID task, Action action, String text, String key) {
        UUID actor = actor(authentication);
        String comment = text == null ? "" : text.strip();
        if ((action != Action.APPROVE && comment.isEmpty()) || comment.indexOf('\0') >= 0) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_DECISION_COMMENT",
                    "Rejection and return require a reason or correction instructions.");
        }
        UUID requestId = tasks.requestOf(task).orElseThrow(ApprovalService::denied);
        Request request = requests.get(requestId, true).orElseThrow(ApprovalService::denied);
        if (request.requesterId().equals(actor) || !authorization.lockActiveRole(actor, RoleCode.APPROVER)
                || !authorization.canReadTask(authentication, task)) {
            throw denied();
        }
        return idempotency.run(actor, "APPROVAL_DECISION", key, List.of(task, action, comment), 200, Receipt.class,
                () -> recordDecision(authentication, request, task, action, comment), Receipt::decisionId);
    }

    private Receipt recordDecision(JwtAuthenticationToken authentication, Request request, UUID taskId, Action action,
                                   String comment) {
        request.status().require(Status.PENDING_APPROVAL);
        Task task = tasks.find(taskId).orElseThrow(ApprovalService::denied);
        UUID actor = actor(authentication);
        if (task.revision() != request.currentRevision() || !"OPEN".equals(task.status())) {
            throw new ApiFailure(HttpStatus.CONFLICT, "TASK_NOT_ACTIVE", "Only the open task can accept a decision.");
        }
        tasks.lockDepartment(actor);
        if (!authorization.canDecideTask(authentication, taskId)) {
            throw denied();
        }
        UUID decision = tasks.decide(taskId, actor, action.name(), comment.isEmpty() ? null : comment);
        return switch (action) {
            case APPROVE -> advance(request, task, actor, decision);
            case REJECT -> end(request, task, actor, decision, Status.REJECTED);
            case RETURN_FOR_CORRECTION -> end(request, task, actor, decision, Status.RETURNED_FOR_CORRECTION);
        };
    }

    private Receipt advance(Request request, Task task, UUID actor, UUID decision) {
        UUID requestId = request.requestId();
        int revision = task.revision();
        events.append("TASK_APPROVED", actor, requestId, revision, task.taskId(), true);
        var next = tasks.nextWaiting(requestId, revision);
        if (next.isEmpty()) {
            requests.transition(requestId, Status.APPROVED);
            events.append("REQUEST_APPROVED", actor, requestId, revision, task.taskId(), true);
            return new Receipt(decision, requestId, task.taskId(), revision, Status.APPROVED, null);
        }
        var waiting = next.orElseThrow();
        UUID assignee = tasks.eligibleAssignee(request.requesterId(), waiting.roleId(), waiting.preferred(),
                waiting.departmentId());
        tasks.activate(waiting.id(), assignee, waiting.slaSeconds());
        requests.transition(requestId, Status.PENDING_APPROVAL);
        events.append("APPROVAL_TASK_ACTIVATED", actor, requestId, revision, waiting.id(), true);
        return new Receipt(decision, requestId, task.taskId(), revision, Status.PENDING_APPROVAL, waiting.id());
    }

    private Receipt end(Request request, Task task, UUID actor, UUID decision, Status status) {
        UUID requestId = request.requestId();
        if (status == Status.REJECTED) {
            events.append("TASK_REJECTED", actor, requestId, task.revision(), task.taskId(), true);
        }
        tasks.skipWaiting(requestId, task.revision());
        requests.transition(requestId, status);
        events.append("REQUEST_" + status.name(), actor, requestId, task.revision(), task.taskId(), true);
        return new Receipt(decision, requestId, task.taskId(), task.revision(), status, null);
    }

    private static UUID actor(JwtAuthenticationToken authentication) {
        return CurrentActor.from(authentication.getToken()).userId();
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("Only the assigned eligible approver may decide this task.");
    }

    private static ApiFailure taskNotFound() {
        return new ApiFailure(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", "The approval task was not found.");
    }
}
