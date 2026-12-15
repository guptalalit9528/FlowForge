package com.flowforge.auth;

import com.flowforge.common.web.ApiFailure;
import com.flowforge.identity.IdentityDtos;
import com.flowforge.identity.IdentityService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final AuthService auth;
    private final IdentityService identity;
    private final LoginRateLimiter attempts;

    AuthController(AuthService auth, IdentityService identity, LoginRateLimiter attempts) {
        this.auth = auth;
        this.identity = identity;
        this.attempts = attempts;
    }

    @PostMapping("/login")
    ResponseEntity<AuthDtos.Tokens> login(@Valid @RequestBody AuthDtos.Login input, HttpServletRequest request) {
        if (!attempts.allow(request.getRemoteAddr())) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_RATE_LIMITED", "Try again later.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(auth.login(input));
    }

    @PostMapping("/refresh")
    ResponseEntity<AuthDtos.Tokens> refresh(@Valid @RequestBody AuthDtos.Refresh input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(auth.refresh(input.refreshToken()));
    }

    @GetMapping("/me")
    @SecurityRequirement(name = "bearerAuth")
    IdentityDtos.User me(@AuthenticationPrincipal Jwt jwt) {
        return identity.current(CurrentActor.from(jwt));
    }

    @PostMapping("/logout")
    @SecurityRequirement(name = "bearerAuth")
    ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt) {
        auth.logout(CurrentActor.from(jwt));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-password")
    @SecurityRequirement(name = "bearerAuth")
    ResponseEntity<Void> changePassword(@AuthenticationPrincipal Jwt jwt,
                                        @Valid @RequestBody AuthDtos.ChangePassword input) {
        identity.changePassword(CurrentActor.from(jwt), input.currentPassword(), input.newPassword());
        return ResponseEntity.noContent().build();
    }
}
