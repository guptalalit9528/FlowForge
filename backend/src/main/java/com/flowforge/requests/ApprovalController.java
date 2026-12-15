package com.flowforge.requests;

import java.util.List;
import java.util.UUID;

import com.flowforge.requests.ApprovalService.Action;
import com.flowforge.requests.ApprovalService.Receipt;
import com.flowforge.requests.PurchaseViews.Task;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/tasks")
@PreAuthorize("hasRole('APPROVER')")
public class ApprovalController {
    public record SubmitDecision(@NotNull Action decision, @Size(max = 2000) String comment) {}

    private final ApprovalService approvals;

    public ApprovalController(ApprovalService approvals) {
        this.approvals = approvals;
    }

    @GetMapping
    public List<Task> inbox(JwtAuthenticationToken actor, @RequestParam(defaultValue = "0") @Min(0) int page,
                            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                            @RequestParam(defaultValue = "false") boolean history) {
        return approvals.inbox(actor, page, size, history);
    }

    @GetMapping("/{id}")
    public Task task(JwtAuthenticationToken actor, @PathVariable UUID id) {
        return approvals.task(actor, id);
    }

    @PostMapping("/{id}/decisions")
    public Receipt decide(JwtAuthenticationToken actor, @PathVariable UUID id, @Valid @RequestBody SubmitDecision body,
                          @RequestHeader("Idempotency-Key") String key) {
        return approvals.decide(actor, id, body.decision(), body.comment(), key);
    }
}
