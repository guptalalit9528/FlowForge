package com.flowforge.identity;

import java.net.URI;
import java.util.UUID;

import com.flowforge.auth.CurrentActor;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/users")
@SecurityRequirement(name = "bearerAuth")
class AdminUsersController {

    private final IdentityService identity;

    AdminUsersController(IdentityService identity) {
        this.identity = identity;
    }

    @PostMapping
    ResponseEntity<IdentityDtos.User> create(@AuthenticationPrincipal Jwt jwt,
                                             @Valid @RequestBody IdentityDtos.CreateUser input) {
        var user = identity.create(CurrentActor.from(jwt), input);
        return ResponseEntity.created(URI.create("/api/v1/admin/users/" + user.id())).body(user);
    }

    @GetMapping
    IdentityDtos.UserPage list(@RequestParam(defaultValue = "0") @Min(0) int page,
                               @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                               @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String status,
                               @RequestParam(required=false) UUID departmentId,
                               @RequestParam(defaultValue="") String role,
                               @RequestParam(defaultValue="") String verification,
                               @RequestParam(defaultValue="") String membership) {
        return identity.list(page, size, q, status, departmentId,role,verification,membership);
    }

    @GetMapping("/{id}")
    IdentityDtos.User get(@PathVariable UUID id) {
        return identity.get(id);
    }

    @PutMapping("/{id}/roles")
    IdentityDtos.User changeRoles(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                  @Valid @RequestBody IdentityDtos.ChangeRoles input) {
        return identity.changeRoles(CurrentActor.from(jwt), id, input.roles());
    }

    @PatchMapping("/{id}/status")
    IdentityDtos.User changeStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                   @Valid @RequestBody IdentityDtos.ChangeStatus input) {
        return identity.changeStatus(CurrentActor.from(jwt), id, input.enabled());
    }
}
