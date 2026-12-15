package com.flowforge.identity;

import java.util.List;
import java.util.UUID;
import java.time.Clock;
import com.flowforge.auth.CurrentActor;
import com.flowforge.auth.LoginRateLimiter;
import com.flowforge.common.web.ApiFailure;
import com.flowforge.identity.DepartmentService.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class DepartmentController {
    private final DepartmentService service;
    private final RegistrationService registration;
    private final LoginRateLimiter limit;
    DepartmentController(DepartmentService service,RegistrationService registration,Clock clock) {
        this.service=service;
        this.registration=registration;
        this.limit=new LoginRateLimiter(clock,60);
    }
    record Status(@NotNull Boolean active) {}
    record Assignment(@NotNull UUID departmentId) {}

    @GetMapping("/auth/registration/departments")
    List<Option> departments(HttpServletRequest request) {
        if(!limit.allow(request.getRemoteAddr()))
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Try again in a minute.");
        return registration.departments();
    }

    @GetMapping("/departments/options")
    List<Option> options(@RequestParam(defaultValue="true") boolean activeOnly) {
        return service.options(activeOnly);
    }

    @GetMapping("/departments")
    List<Department> list(@RequestParam(defaultValue="") @Size(max=120) String q,
            @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return service.list(q,page,size);
    }

    @GetMapping("/departments/{id}")
    Department get(@PathVariable UUID id) { return service.get(id); }

    @GetMapping("/departments/{id}/members")
    List<Member> members(@PathVariable UUID id,@RequestParam(defaultValue="0") @Min(0) int page,
            @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return service.members(id,page,size);
    }

    @PostMapping("/departments")
    @ResponseStatus(HttpStatus.CREATED)
    Department add(@Valid @RequestBody Input input,@AuthenticationPrincipal Jwt jwt) {
        return service.save(null,input,CurrentActor.from(jwt).userId());
    }

    @PutMapping("/departments/{id}")
    Department edit(@PathVariable UUID id,@Valid @RequestBody Input input,@AuthenticationPrincipal Jwt jwt) {
        return service.save(id,input,CurrentActor.from(jwt).userId());
    }

    @PatchMapping("/departments/{id}/status")
    Department status(@PathVariable UUID id,@Valid @RequestBody Status input,@AuthenticationPrincipal Jwt jwt) {
        return service.status(id,input.active(),CurrentActor.from(jwt).userId());
    }

    @PutMapping("/admin/users/{id}/department")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assign(@PathVariable UUID id,@Valid @RequestBody Assignment body,@AuthenticationPrincipal Jwt jwt) {
        service.assign(id,body.departmentId(),CurrentActor.from(jwt).userId());
    }
}
