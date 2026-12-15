package com.flowforge.notifications;

import java.util.UUID;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.auth.CurrentActor;
import com.flowforge.common.web.ApiFailure;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/outbox")
@PreAuthorize("hasRole('IDENTITY_ADMIN')")
public class OutboxAdminController {
    private final OutboxRepository outbox;
    private final SecurityAudit audit;

    OutboxAdminController(OutboxRepository outbox, SecurityAudit audit) {
        this.outbox = outbox;
        this.audit = audit;
    }

    @GetMapping("/{id}")
    public OutboxRepository.Status status(@PathVariable UUID id) {
        return outbox.status(id).orElseThrow(() -> new ApiFailure(HttpStatus.NOT_FOUND,
                "OUTBOX_NOT_FOUND", "Outbox event was not found."));
    }

    @PostMapping("/{id}/retry")
    @Transactional
    public OutboxRepository.Status retry(@PathVariable UUID id, JwtAuthenticationToken actor) {
        status(id);
        if (!outbox.retry(id)) {
            throw new ApiFailure(HttpStatus.CONFLICT, "OUTBOX_NOT_DEAD", "Only terminal outbox events can be retried.");
        }
        audit.record("OUTBOX_RETRY_REQUESTED", CurrentActor.from(actor.getToken()).userId(), "OUTBOX", id);
        return status(id);
    }
}
