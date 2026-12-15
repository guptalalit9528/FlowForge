package com.flowforge.identity;

import java.util.UUID;
import java.time.Clock;
import com.flowforge.auth.CurrentActor;
import com.flowforge.auth.LoginRateLimiter;
import com.flowforge.common.web.ApiFailure;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class AccountController {
    private final RegistrationService accounts;
    private final LoginRateLimiter limit;
    private final LoginRateLimiter recipients;
    AccountController(RegistrationService accounts, Clock clock) {
        this.accounts=accounts;
        limit=new LoginRateLimiter(clock);
        recipients=new LoginRateLimiter(clock,3);
    }

    record RegistrationRequest(@NotNull UUID departmentId,@NotBlank @Size(max=79) String firstName,@NotBlank @Size(max=79) String lastName,
            @NotBlank @Email @Size(max=254) String email,@NotBlank @Size(max=72) String password,
            @NotBlank @Size(max=72) String confirmPassword) {
        RegistrationRequest {
            firstName=clean(firstName);
            lastName=clean(lastName);
            if (email!=null) email=IdentityDtos.normalizeEmail(email);
        }
        public String toString() {return "RegistrationRequest[redacted]";}
    }
    record EmailRequest(@NotBlank @Email @Size(max=254) String email) {
        EmailRequest { if (email!=null) email=IdentityDtos.normalizeEmail(email); }
    }
    record Link(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String token) {
        public String toString() {return "Link[redacted]";}
    }
    record Reset(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String token,
                 @NotBlank @Size(max=72) String password,@NotBlank @Size(max=72) String confirmPassword) {
        public String toString() {return "Reset[redacted]";}
    }
    record Names(@NotBlank @Size(max=79) String firstName,@NotBlank @Size(max=79) String lastName) {
        Names { firstName=clean(firstName); lastName=clean(lastName); }
    }
    record Review(@NotNull Boolean approve) {}
    private static String clean(String s) { return s==null || s.chars().anyMatch(Character::isISOControl) ? null : s.strip(); }
    private void check(HttpServletRequest req,String email) {
        String key=req.getRequestURI()+":";
        if (!limit.allow(key+req.getRemoteAddr()) || (email!=null && !recipients.allow(key+email)))
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Please wait a minute before retrying.");
    }

    @GetMapping("/auth/policy")
    RegistrationService.Policy policy() { return accounts.policy(); }

    @PostMapping("/auth/register")
    RegistrationService.Outcome register(@Valid @RequestBody RegistrationRequest body,HttpServletRequest req) {
        check(req,body.email());
        return accounts.register(body);
    }

    @PostMapping("/auth/verify-email")
    RegistrationService.Outcome verify(@Valid @RequestBody Link body,HttpServletRequest req) {
        check(req,null);
        return accounts.verify(body.token());
    }

    @PostMapping("/auth/resend-verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resend(@Valid @RequestBody EmailRequest body,HttpServletRequest req) {
        check(req,body.email());
        accounts.request(body.email(),"VERIFY");
    }

    @PostMapping("/auth/forgot-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forgot(@Valid @RequestBody EmailRequest body,HttpServletRequest req) {
        check(req,body.email());
        accounts.request(body.email(),"RESET");
    }

    @PostMapping("/auth/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset(@Valid @RequestBody Reset body,HttpServletRequest req) {
        check(req,null);
        accounts.reset(body.token(),body.password(),body.confirmPassword());
    }

    @PatchMapping("/users/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody Names body) {
        accounts.update(CurrentActor.from(jwt),body.firstName(),body.lastName());
    }

    @PostMapping("/admin/users/{id}/review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void review(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@Valid @RequestBody Review body) {
        accounts.review(CurrentActor.from(jwt),id,body.approve());
    }
}
