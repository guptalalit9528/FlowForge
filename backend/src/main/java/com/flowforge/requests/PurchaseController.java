package com.flowforge.requests;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import com.flowforge.auth.CurrentActor;
import com.flowforge.requests.PurchaseViews.Detail;
import com.flowforge.requests.PurchaseViews.Request;
import com.flowforge.requests.PurchaseViews.Revision;
import com.flowforge.requests.PurchaseViews.Timeline;
import com.flowforge.workflow.PurchaseInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/requests")
@PreAuthorize("hasAnyRole('REQUESTER','APPROVER','AUDITOR')")
public class PurchaseController {
    public record Create(@NotNull @Pattern(regexp = "[A-Z][A-Z0-9_]{0,63}") String workflowCode,
                         @NotNull @Pattern(regexp = "PURCHASE") String requestType, UUID previewVersionId,
                         @NotNull PurchaseInput.Payload payload) {}

    public record Edit(@NotNull @Min(0) Long expectedVersion, @NotNull PurchaseInput.Payload payload) {}

    public record SubmitDraft(@NotNull @Min(0) Long expectedVersion, UUID previewVersionId) {}

    public record Resubmit(@NotNull @Min(1) Integer expectedRevision, @NotNull PurchaseInput.Payload payload) {}

    private final PurchaseService purchases;

    private final PurchaseOptions options;

    public record PreviewInput(@NotNull String workflowCode, @NotNull PurchaseInput.Payload payload, UUID correctionId) {}

    @GetMapping("/types")
    @PreAuthorize("hasRole('REQUESTER')")
    public List<PurchaseOptions.Choice> types(@AuthenticationPrincipal Jwt jwt) {
        return options.list(CurrentActor.from(jwt).userId());
    }

    @PostMapping("/preview")
    @PreAuthorize("hasRole('REQUESTER')")
    public PurchaseOptions.Preview preview(@Valid @RequestBody PreviewInput body,@AuthenticationPrincipal Jwt jwt) {
        return options.preview(CurrentActor.from(jwt).userId(),body.workflowCode(),PurchaseInput.from(body.payload()),body.correctionId());
    }

    public PurchaseController(PurchaseService purchases, PurchaseOptions options) {
        this.options=options;
        this.purchases = purchases;
    }

    @PostMapping
    @PreAuthorize("hasRole('REQUESTER')")
    public ResponseEntity<Request> submit(@Valid @RequestBody Create body,
                                          @RequestHeader("Idempotency-Key") String key,
                                          @AuthenticationPrincipal Jwt jwt) {
        return created(purchases.submit(CurrentActor.from(jwt).userId(), body.workflowCode(),
                PurchaseInput.from(body.payload()), key, body.previewVersionId()));
    }

    @PostMapping("/drafts")
    @PreAuthorize("hasRole('REQUESTER')")
    public ResponseEntity<Request> draft(@Valid @RequestBody Create body, @AuthenticationPrincipal Jwt jwt) {
        return created(purchases.createDraft(CurrentActor.from(jwt).userId(), body.workflowCode(),
                PurchaseInput.from(body.payload())));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasRole('REQUESTER')")
    public Request edit(@PathVariable UUID id, @Valid @RequestBody Edit body, @AuthenticationPrincipal Jwt jwt) {
        return purchases.editDraft(CurrentActor.from(jwt).userId(), id, body.expectedVersion(),
                PurchaseInput.from(body.payload()));
    }

    @PostMapping("/{id}/submissions")
    @PreAuthorize("hasRole('REQUESTER')")
    public Request submitDraft(@PathVariable UUID id, @Valid @RequestBody SubmitDraft body,
                               @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Jwt jwt) {
        return purchases.submitDraft(CurrentActor.from(jwt).userId(), id, body.expectedVersion(), key, body.previewVersionId());
    }

    @PostMapping("/{id}/resubmissions")
    @PreAuthorize("hasRole('REQUESTER')")
    public Request resubmit(@PathVariable UUID id, @Valid @RequestBody Resubmit body,
                            @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Jwt jwt) {
        return purchases.resubmit(CurrentActor.from(jwt).userId(), id, body.expectedRevision(),
                PurchaseInput.from(body.payload()), key);
    }

    @GetMapping
    public List<Request> list(Authentication actor, @RequestParam(defaultValue = "0") @Min(0) int page,
                              @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                              @RequestParam(required = false) PurchaseViews.Status status) {
        return purchases.list(actor, page, size, status);
    }

    @GetMapping("/{id}")
    public Detail detail(@PathVariable UUID id, Authentication actor) {
        return purchases.detail(actor, id);
    }

    @GetMapping("/{id}/status")
    public Request status(@PathVariable UUID id, Authentication actor) {
        return purchases.status(actor, id);
    }

    @GetMapping("/{id}/revisions")
    public List<Revision> revisions(@PathVariable UUID id, Authentication actor,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return purchases.revisions(actor, id, page, size);
    }

    @GetMapping("/{id}/timeline")
    public Timeline timeline(@PathVariable UUID id, Authentication actor,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return purchases.timeline(actor, id, page, size);
    }

    private static ResponseEntity<Request> created(Request request) {
        return ResponseEntity.created(URI.create("/api/v1/requests/" + request.requestId())).body(request);
    }
}
