package com.flowforge.identity;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.auth.AuthSessions;
import com.flowforge.auth.CurrentActor;
import com.flowforge.common.web.ApiFailure;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {
    record Policy(boolean enabled, boolean approval, boolean verification, boolean recovery, boolean capture) {}
    record Outcome(String status) {}
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final SecurityAudit audit;
    private final AuthSessions sessions;
    private final ApplicationEventPublisher events;
    private final Policy policy;
    @Value("${FLOWFORGE_PUBLIC_DEPARTMENTS:false}")
    private boolean published;
    @Value("${FLOWFORGE_DEMO_AUTO_MEMBERSHIP:false}")
    private boolean demoAuto;

    List<DepartmentService.Option> departments() {
        return policy().enabled() ? DepartmentService.choices(db,true,true) : List.of();
    }

    private void checkMembership(UUID user) {
        var ids=db.query("SELECT requested_department_id FROM flowforge.app_user WHERE id=? FOR UPDATE",
                (rs,n)->rs.getObject(1,UUID.class),user);
        // V9 registrations may predate department selection. Leave them unassigned.
        if (!ids.isEmpty() && ids.getFirst()!=null) DepartmentService.requireActive(db,ids.getFirst(),true);
    }
    private final Set<String> domains = new HashSet<>();
    private final Duration verificationTtl;
    private final Duration resetTtl;
    private final SecureRandom random = new SecureRandom();

    RegistrationService(JdbcTemplate db, PasswordEncoder passwords, SecurityAudit audit, AuthSessions sessions,
            ApplicationEventPublisher events, AccountMail mail,
            @Value("${FLOWFORGE_REGISTRATION_ENABLED:false}") boolean enabled,
            @Value("${FLOWFORGE_APPROVAL_REQUIRED:true}") boolean approval,
            @Value("${FLOWFORGE_VERIFY_EMAIL:true}") boolean verify,
            @Value("${FLOWFORGE_EMAIL_DOMAINS:}") String allowed,
            @Value("${FLOWFORGE_VERIFICATION_TTL:PT24H}") Duration verificationTtl,
            @Value("${FLOWFORGE_RESET_TTL:PT20M}") Duration resetTtl) {
        this.db=db;
        this.passwords=passwords;
        this.audit=audit;
        this.sessions=sessions;
        this.events=events;
        this.policy=new Policy(enabled,approval,verify,mail.configured(),mail.capture());
        if (enabled && verify && !mail.configured()) throw new IllegalStateException("SMTP required for registration");
        for (String domain : allowed.split(",")) if (!domain.isBlank()) domains.add(IdentityDtos.normalizeEmail(domain));
        if (verificationTtl.toSeconds()<1 || resetTtl.toSeconds()<1 || resetTtl.compareTo(Duration.ofHours(1))>0
                || verificationTtl.compareTo(Duration.ofDays(7))>0) throw new IllegalStateException("Invalid account link lifetime");
        this.verificationTtl=verificationTtl;
        this.resetTtl=resetTtl;
    }

    public boolean intakeOpen() { return policy().enabled(); }

    Policy policy() {
        return new Policy(policy.enabled() && published,policy.approval() || !(demoAuto && policy.capture()),
                policy.verification(),policy.recovery(),policy.capture());
    }

    static void validate(String password, String confirmation) {
        IdentityService.validatePassword(password);
        if (!password.equals(confirmation)) throw bad("PASSWORD_MISMATCH","Passwords must match.");
        if (password.codePoints().distinct().count()<5 || password.matches("(?i)(password|qwerty|123456).*")) {
            throw bad("PASSWORD_POLICY","Choose a less predictable passphrase.");
        }
    }

    @Transactional
    public Outcome register(AccountController.RegistrationRequest input) {
        if (!policy().enabled()) throw new ApiFailure(HttpStatus.FORBIDDEN,"REGISTRATION_DISABLED","Registration is closed.");
        String email=input.email();
        String domain=email.substring(email.lastIndexOf('@')+1);
        if (!domain.contains(".") || (!domains.isEmpty() && !domains.contains(domain))) {
            throw bad("EMAIL_DOMAIN","Use an eligible organization email address.");
        }
        validate(input.password(),input.confirmPassword());
        DepartmentService.requireActive(db,input.departmentId(),true);
        UUID id=UUID.randomUUID();
        String state=policy.verification() ? "VERIFY" : policy().approval() ? "PENDING" : "APPROVED";
        int rows=db.update("""
                INSERT INTO flowforge.app_user(id,email,display_name,first_name,last_name,password_hash,enabled,
                  registration_state,approval_required,requested_department_id,department_id) VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (email) DO NOTHING
                """,id,email,input.firstName()+" "+input.lastName(),input.firstName(),input.lastName(),
                passwords.encode(input.password()),state.equals("APPROVED"),state,policy().approval(),
                state.equals("APPROVED")?null:input.departmentId(),state.equals("APPROVED")?input.departmentId():null);
        if (rows==1) {
            if (db.update("INSERT INTO flowforge.user_role SELECT ?,id FROM flowforge.app_role WHERE code='REQUESTER'",id)!=1)
                throw new IllegalStateException("Requester role missing");
            audit.record("REGISTERED",id,"USER",id);
            audit.record("ROLE_ASSIGNED",id,"USER",id,"REQUESTER");
            if (policy.verification()) issue(id,email,"VERIFY");
        }
        // Existing addresses get the same outcome. Registration never changes an existing password.
        return new Outcome(state);
    }

    @Transactional
    public void request(String email, String purpose) {
        if (!policy.recovery()) throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE,"MAIL_DISABLED","Email delivery is unavailable.");
        String condition=purpose.equals("RESET") ? "enabled" : "registration_state='VERIFY'";
        db.query("SELECT id FROM flowforge.app_user WHERE email=? AND "+condition+" FOR UPDATE",
                (rs,n)->rs.getObject(1,UUID.class),email).stream().findFirst().ifPresent(id -> issue(id,email,purpose));
    }

    private void issue(UUID id,String email,String purpose) {
        byte[] bytes=new byte[32];
        random.nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Duration ttl=purpose.equals("RESET") ? resetTtl : verificationTtl;
        db.update("DELETE FROM flowforge.account_link WHERE user_id=? AND purpose=?",id,purpose);
        db.update("""
                INSERT INTO flowforge.account_link VALUES(?,?,?,clock_timestamp()+ ? * interval '1 second')
                """,id,purpose,digest(token),ttl.toSeconds());
        audit.record(purpose+"_LINK_REQUESTED",null,"USER",id);
        events.publishEvent(new AccountMail.Delivery(email,purpose,token));
    }

    private UUID consume(String token,String purpose) {
        String hash=digest(token);
        UUID id=db.query("""
                SELECT u.id FROM flowforge.account_link l JOIN flowforge.app_user u ON u.id=l.user_id
                WHERE l.digest=? AND l.purpose=? FOR UPDATE OF u
                """,(rs,n)->rs.getObject(1,UUID.class),hash,purpose).stream().findFirst().orElseThrow(RegistrationService::invalid);
        if (db.update("""
                DELETE FROM flowforge.account_link WHERE digest=? AND user_id=? AND purpose=? AND expires_at>clock_timestamp()
                """,hash,id,purpose)!=1) throw invalid();
        return id;
    }

    @Transactional
    public Outcome verify(String token) {
        UUID id=consume(token,"VERIFY");
        checkMembership(id);
        var states=db.query("""
                UPDATE flowforge.app_user SET verified_at=clock_timestamp(),version=version+1,
                registration_state=CASE WHEN approval_required THEN 'PENDING' ELSE 'APPROVED' END,
                department_id=CASE WHEN NOT approval_required THEN requested_department_id END,
                requested_department_id=CASE WHEN approval_required THEN requested_department_id END,
                enabled=NOT approval_required WHERE id=? AND registration_state='VERIFY' RETURNING registration_state
                """,(rs,n)->rs.getString(1),id);
        if (states.isEmpty()) throw invalid();
        audit.record("EMAIL_VERIFIED",id,"USER",id);
        return new Outcome(states.getFirst());
    }

    @Transactional
    public void reset(String token,String password,String confirm) {
        validate(password,confirm);
        UUID id=consume(token,"RESET");
        if (db.update("UPDATE flowforge.app_user SET password_hash=?,version=version+1 WHERE id=? AND enabled",
                passwords.encode(password),id)!=1) throw invalid();
        sessions.revokeAll(id,Instant.now());
        audit.record("PASSWORD_RESET",id,"USER",id);
    }

    @Transactional
    public void update(CurrentActor actor,String first,String last) {
        if (db.update("""
                UPDATE flowforge.app_user SET first_name=?,last_name=?,display_name=?,version=version+1
                WHERE id=? AND enabled
                """,first,last,first+" "+last,actor.userId())!=1 || !sessions.isActive(actor)) {
            throw new ApiFailure(HttpStatus.UNAUTHORIZED,"SESSION_ENDED","Sign in again.");
        }
        audit.record("PROFILE_UPDATED",actor.userId(),"USER",actor.userId());
    }

    @PreAuthorize("hasRole('IDENTITY_ADMIN')")
    @Transactional
    public void review(CurrentActor actor,UUID id,boolean approve) {
        if(approve) checkMembership(id);
        if (db.update("""
                UPDATE flowforge.app_user SET registration_state=?,enabled=?,version=version+1,
                department_id=CASE WHEN ? THEN requested_department_id END,
                requested_department_id=CASE WHEN NOT ? THEN requested_department_id END
                WHERE id=? AND (registration_state='PENDING' OR (registration_state='VERIFY' AND NOT ?))
                """,approve?"APPROVED":"REJECTED",approve,approve,approve,id,approve)!=1)
            throw bad("REVIEW_UNAVAILABLE","This registration is not eligible for that decision.");
        db.update("DELETE FROM flowforge.account_link WHERE user_id=?",id);
        audit.record(approve?"REGISTRATION_APPROVED":"REGISTRATION_REJECTED",actor.userId(),"USER",id);
    }

    @Scheduled(fixedDelay=3600000,initialDelay=3600000)
    void cleanup() { db.update("DELETE FROM flowforge.account_link WHERE expires_at<=clock_timestamp()"); }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    private static ApiFailure invalid() { return bad("INVALID_LINK","This link is invalid or expired. Request a new link."); }
    private static ApiFailure bad(String code,String message) { return new ApiFailure(HttpStatus.BAD_REQUEST,code,message); }
}
