package com.flowforge.identity;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.auth.AuthSessions;
import com.flowforge.auth.CurrentActor;
import com.flowforge.common.web.ApiFailure;
import jakarta.validation.Validator;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityService {

    // Historical upgrade tests run the application against pre-V9 schemas.
    @org.springframework.beans.factory.annotation.Value("${spring.flyway.target:latest}")
    private String target;

    private boolean lifecycle() {
        return !target.matches("[1-8]");
    }

    private IdentityDtos.User details(AppUser user) {
        var u = IdentityDtos.User.from(user);
        if (!lifecycle()) return u;
        return jdbc.queryForObject("""
                SELECT u.first_name,u.last_name,u.verified_at,u.registration_state,
                       d.id AS current_id,d.department_code AS current_code,d.name AS current_name,
                       p.id AS pending_id,p.department_code AS pending_code,p.name AS pending_name
                FROM flowforge.app_user u
                LEFT JOIN flowforge.department d ON u.department_id=d.id
                LEFT JOIN flowforge.department p ON u.requested_department_id=p.id WHERE u.id=?
                """, (rs,n) -> new IdentityDtos.User(u.id(),u.email(),u.displayName(),u.enabled(),u.createdAt(),
                u.roles(),rs.getString(1),rs.getString(2),
                rs.getTimestamp(3)==null ? null : rs.getTimestamp(3).toInstant(),
                "APPROVED".equals(rs.getString(4)) ? u.status() : rs.getString(4),
                DepartmentService.option(rs,"current"),DepartmentService.option(rs,"pending")), user.id());
    }

    private final AppUserRepository users;
    private final AppRoleRepository roles;
    private final PasswordEncoder passwords;
    private final AuthSessions sessions;
    private final SecurityAudit audit;
    private final JdbcTemplate jdbc;
    private final Validator validator;
    private final Clock clock;
    private final String dummyHash;

    IdentityService(AppUserRepository users, AppRoleRepository roles, PasswordEncoder passwords,
                    AuthSessions sessions, SecurityAudit audit, JdbcTemplate jdbc, Validator validator, Clock clock) {
        this.users = users;
        this.roles = roles;
        this.passwords = passwords;
        this.sessions = sessions;
        this.audit = audit;
        this.jdbc = jdbc;
        this.validator = validator;
        this.clock = clock;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID verifyAndLock(String email, String password) {
        AppUser user = users.lockByEmail(IdentityDtos.normalizeEmail(email)).orElse(null);
        String hash = user == null || user.passwordHash() == null ? dummyHash : user.passwordHash();
        boolean matched = matches(password, hash);
        if (matched && user != null && !user.enabled() && lifecycle()) {
            String status = details(user).status();
            if ("VERIFY".equals(status) || "PENDING".equals(status)) {
                throw new ApiFailure(HttpStatus.FORBIDDEN, "ACCOUNT_" + status,
                    "VERIFY".equals(status) ? "Verify your email before signing in." : "Administrator approval is pending.");
            }
        }
        return matched && user != null && user.enabled() && user.passwordHash() != null ? user.id() : null;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActive(UUID id) {
        return users.lockById(id).filter(AppUser::enabled).isPresent();
    }

    @Transactional(readOnly = true)
    public IdentityDtos.User current(CurrentActor actor) {
        return users.findById(actor.userId()).filter(AppUser::enabled).map(this::details)
                .orElseThrow(IdentityService::authFailure);
    }

    @Transactional
    public void changePassword(CurrentActor actor, String currentPassword, String newPassword) {
        AppUser user = users.lockById(actor.userId()).filter(AppUser::enabled)
                .orElseThrow(IdentityService::authFailure);
        if (!sessions.isActive(actor) || user.passwordHash() == null || !matches(currentPassword, user.passwordHash())) {
            throw authFailure();
        }
        RegistrationService.validate(newPassword,newPassword);
        if (currentPassword.equals(newPassword)) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "PASSWORD_UNCHANGED", "Choose a different password.");
        }
        user.setPasswordHash(passwords.encode(newPassword));
        if (lifecycle()) jdbc.update("DELETE FROM flowforge.account_link WHERE user_id=? AND purpose='RESET'",user.id());
        sessions.revokeAll(user.id(), clock.instant());
        audit.record("PASSWORD_CHANGED", user.id(), "USER", user.id());
    }

    @PreAuthorize("hasRole('IDENTITY_ADMIN')")
    @Transactional
    public IdentityDtos.User create(CurrentActor actor, IdentityDtos.CreateUser input) {
        rejectOperatorRole(input.roles());
        return IdentityDtos.User.from(createAccount(actor.userId(), input));
    }

    @PreAuthorize("hasRole('IDENTITY_ADMIN')")
    @Transactional(readOnly = true)
    public IdentityDtos.User get(UUID id) {
        return users.findById(id).map(this::details).orElseThrow(IdentityService::notFound);
    }

    @PreAuthorize("hasRole('IDENTITY_ADMIN')")
    @Transactional(readOnly = true)
    public IdentityDtos.UserPage list(int page, int size, String q, String status, UUID departmentId, String role,String verification,String membership) {
        var result = lifecycle() ? users.search(IdentityDtos.normalizeEmail(q), status, departmentId, role, verification, membership, PageRequest.of(page,size))
                : users.findAll(PageRequest.of(page, size, Sort.by("email")));
        return new IdentityDtos.UserPage(result.map(this::details).getContent(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    @PreAuthorize("hasRole('IDENTITY_ADMIN')")
    @Transactional
    public IdentityDtos.User changeRoles(CurrentActor actor, UUID id, Set<RoleCode> replacement) {
        rejectOperatorRole(replacement);
        AppUser user = manageable(id);
        Set<RoleCode> previous = user.roleCodes();
        if (!previous.equals(replacement)) {
            user.replaceRoles(roles.findByCodeIn(replacement));
            sessions.revokeAll(id, clock.instant());
            for (RoleCode role : previous) {
                if (!replacement.contains(role)) {
                    audit.record("ROLE_REMOVED", actor.userId(), "USER", id, role.name());
                }
            }
            for (RoleCode role : replacement) {
                if (!previous.contains(role)) {
                    audit.record("ROLE_ASSIGNED", actor.userId(), "USER", id, role.name());
                }
            }
        }
        return details(user);
    }

    @PreAuthorize("hasRole('IDENTITY_ADMIN')")
    @Transactional
    public IdentityDtos.User changeStatus(CurrentActor actor, UUID id, boolean enabled) {
        AppUser user = manageable(id);
        if (lifecycle() && !Set.of("ACTIVE","DISABLED").contains(details(user).status())) {
            throw new ApiFailure(HttpStatus.CONFLICT,"REGISTRATION_PENDING","Review the registration first.");
        }
        if (user.enabled() != enabled) {
            user.setEnabled(enabled);
            if (lifecycle()) jdbc.update("DELETE FROM flowforge.account_link WHERE user_id=?",id);
            sessions.revokeAll(id, clock.instant());
            audit.record(enabled ? "ACCOUNT_ACTIVATED" : "ACCOUNT_DEACTIVATED", actor.userId(), "USER", id);
        }
        return details(user);
    }

    @Transactional
    public void bootstrapAdministrator(String email, String password) {
        if (email.isEmpty() && password.isEmpty()) {
            return;
        }
        // The transaction-scoped lock protects first-start provisioning across application instances.
        jdbc.execute("SELECT pg_advisory_xact_lock(3298426172)");
        if (users.existsByRoles_Code(RoleCode.IDENTITY_ADMIN)) {
            return;
        }
        var input = new IdentityDtos.CreateUser(email, "Identity administrator", password, Set.of(RoleCode.IDENTITY_ADMIN));
        if (!validator.validate(input).isEmpty()) {
            throw new IllegalStateException("Bootstrap requires a valid email and a 12–72 byte password.");
        }
        createAccount(null, input);
    }

    @Transactional
    public void initializeDemoPasswords(String password) {
        if (password.isEmpty()) {
            return;
        }
        if (!"flowforge_demo".equals(jdbc.queryForObject("SELECT current_database()", String.class))) {
            throw new IllegalStateException("Synthetic credentials require the dedicated flowforge_demo database.");
        }
        validatePassword(password);
        for (String account : Set.of("requester", "manager", "finance", "senior", "workflow-admin", "auditor")) {
            users.lockByEmail(account + "@example.invalid").filter(user -> user.passwordHash() == null)
                    .ifPresent(user -> {
                        user.setPasswordHash(passwords.encode(password));
                        audit.record("DEMO_CREDENTIAL_INITIALIZED", null, "USER", user.id());
                    });
        }
    }

    private AppUser createAccount(UUID actor, IdentityDtos.CreateUser input) {
        validatePassword(input.password());
        AppUser user = new AppUser(input.email(), input.displayName(), passwords.encode(input.password()),
                clock.instant(), roles.findByCodeIn(input.roles()));
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            if (usersConflict(ex)) {
                throw new ApiFailure(HttpStatus.CONFLICT, "EMAIL_IN_USE", "An account with this email already exists.");
            }
            throw ex;
        }
        audit.record("ACCOUNT_CREATED", actor, "USER", user.id());
        for (RoleCode role : input.roles()) {
            audit.record("ROLE_ASSIGNED", actor, "USER", user.id(), role.name());
        }
        return user;
    }

    private AppUser manageable(UUID id) {
        AppUser user = users.lockById(id).orElseThrow(IdentityService::notFound);
        rejectOperatorRole(user.roleCodes());
        return user;
    }

    private static void rejectOperatorRole(Set<RoleCode> requested) {
        if (requested.contains(RoleCode.IDENTITY_ADMIN)) {
            throw new ApiFailure(HttpStatus.FORBIDDEN, "OPERATOR_ACCOUNT_REQUIRED",
                    "An operator must manage identity administrators.");
        }
    }

    private boolean matches(String password, String hash) {
        boolean withinLimit = password.getBytes(StandardCharsets.UTF_8).length <= 72;
        boolean matched = passwords.matches(withinLimit ? password : "invalid-password-over-byte-limit", hash);
        return withinLimit && matched;
    }

    static void validatePassword(String password) {
        if (password.codePointCount(0, password.length()) < 12 || password.isBlank()
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "PASSWORD_POLICY",
                    "Password must contain at least 12 characters and at most 72 UTF-8 bytes.");
        }
    }

    private static boolean usersConflict(DataIntegrityViolationException ex) {
        return ex.getMostSpecificCause() instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState());
    }

    private static ApiFailure notFound() {
        return new ApiFailure(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found.");
    }

    private static ApiFailure authFailure() {
        return new ApiFailure(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_FAILED", "Authentication failed.");
    }
}
