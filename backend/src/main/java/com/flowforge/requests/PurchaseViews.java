package com.flowforge.requests;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.flowforge.common.web.ApiFailure;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

public final class PurchaseViews {
    private PurchaseViews() {}

    public enum Status {
        DRAFT, PENDING_APPROVAL, RETURNED_FOR_CORRECTION, APPROVED, REJECTED;

        void require(Status expected) {
            if (this != expected) {
                throw new ApiFailure(HttpStatus.CONFLICT, "INVALID_REQUEST_STATE",
                        "This command requires status " + expected + ".");
            }
        }
    }

    public record Request(UUID requestId, String publicReference, UUID requesterId, String workflowCode,
                          String requestType, Status status, UUID workflowVersionId, Integer currentRevision,
                          UUID currentTaskId, long version, OffsetDateTime createdAt, OffsetDateTime updatedAt,
                          OffsetDateTime completedAt, UUID departmentId, String departmentCode, String departmentName, String workflowName, Integer versionNumber, OffsetDateTime submittedAt) {}

    public record Detail(Request request, JsonNode payload) {}

    public record Revision(int revision, UUID workflowVersionId, UUID submittedBy, OffsetDateTime submittedAt,
                           JsonNode payload, JsonNode route, JsonNode trace) {}

    public record Task(UUID taskId, UUID requestId, int revision, int sequence, String name, String role,
                       UUID assigneeId, String status, OffsetDateTime activatedAt, OffsetDateTime dueAt,
                       OffsetDateTime completedAt, Decision decision, String scope, UUID requiredDepartmentId,
                       String departmentName, String purpose, java.math.BigDecimal amount, OffsetDateTime submittedAt) {}

    public record Decision(UUID decisionId, UUID actorId, String decision, String comment, OffsetDateTime decidedAt) {}

    public record Event(String action, UUID actorId, OffsetDateTime occurredAt, String correlationId, JsonNode metadata) {}

    public record Timeline(List<Task> tasks, List<Event> events) {}
}
