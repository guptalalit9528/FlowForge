package com.flowforge;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import com.flowforge.auth.AuthProperties;
import com.flowforge.auth.CurrentActor;
import com.flowforge.auth.DatabaseJwtAuthentication;
import com.flowforge.authorization.RecordAuthorization;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

final class IdentityApiChecks implements AutoCloseable {

    private static final String AUTH = "/api/v1/auth";
    private static final String USERS = "/api/v1/admin/users";
    private static final String CORRELATION = "identity-it";
    private final ConfigurableApplicationContext app;
    private final JdbcTemplate jdbc;
    private final String demoPassword;
    private final String adminPassword;
    private final ObjectMapper mapper;
    private final String url;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    IdentityApiChecks(ConfigurableApplicationContext app, JdbcTemplate jdbc, String demoPassword, String adminPassword) {
        this.app = app;
        this.jdbc = jdbc;
        this.demoPassword = demoPassword;
        this.adminPassword = adminPassword;
        this.mapper = app.getBean(ObjectMapper.class);
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        this.url = "http://127.0.0.1:" + port;
    }

    void verify(Connection owner) throws Exception {
        checkCors();
        expect(call("GET", AUTH + "/me", null, null), 401, "AUTHENTICATION_REQUIRED");
        HttpResponse<String> wrong = call("POST", AUTH + "/login", null,
                Map.of("email", "requester@example.invalid", "password", "wrong-value"));
        HttpResponse<String> unknown = call("POST", AUTH + "/login", null,
                Map.of("email", "unknown@example.invalid", "password", "wrong-value"));
        expect(wrong, 401, "AUTHENTICATION_FAILED");
        assertThat(unknown.body()).isEqualTo(wrong.body());

        Tokens employee = login("  REQUESTER@example.invalid ", demoPassword);
        Tokens operator = login("operator@example.invalid", adminPassword);
        Tokens manager = login("manager@example.invalid", demoPassword);
        Tokens finance = login("finance@example.invalid", demoPassword);
        Tokens workflowAdmin = login("workflow-admin@example.invalid", demoPassword);
        Tokens auditor = login("auditor@example.invalid", demoPassword);
        JsonNode employeeView = expect(call("GET", AUTH + "/me", employee.access(), null), 200, null);
        assertThat(employeeView.get("email").asString()).isEqualTo("requester@example.invalid");
        assertThat(employeeView.has("passwordHash")).isFalse();
        assertThat(employeeView.has("password")).isFalse();

        verifyJwtRejections(employee);
        verifyRecordRules(employee, manager, finance, workflowAdmin, auditor);
        verifyRotationAndLogout(employee, manager);
        verifyIdentityAdministration(operator, auditor, owner);
        verifyAuditEvents();
    }

    private void verifyIdentityAdministration(Tokens operator, Tokens auditor, Connection owner) throws Exception {
        String admin = operator.access();
        String newUserPassword = UUID.randomUUID().toString();
        Map<String, Object> candidate = Map.of("email", "  Review@Example.Invalid ", "displayName", "Review ",
                "password", newUserPassword, "roles", List.of("REQUESTER"));
        expect(call("POST", USERS, auditor.access(), candidate), 403, "ACCESS_DENIED");
        expect(call("POST", USERS, admin, Map.of("email", "broken", "displayName", "",
                "password", "short", "roles", List.of("REQUESTER"))), 400, "INVALID_REQUEST");
        Map<String, Object> injected = new HashMap<>(candidate);
        injected.put("enabled", true);
        expect(call("POST", USERS, admin, injected), 400, "INVALID_REQUEST");
        JsonNode created = expect(call("POST", USERS, admin, candidate), 201, null);
        assertThat(created.get("email").asString()).isEqualTo("review@example.invalid");
        assertThat(created.has("passwordHash")).isFalse();
        UUID id = UUID.fromString(created.get("id").asString());
        String userPath = USERS + "/" + id;
        expect(call("POST", USERS, admin, candidate), 409, "EMAIL_IN_USE");
        expect(call("GET", USERS + "/" + UUID.randomUUID(), admin, null), 404, "USER_NOT_FOUND");
        assertThat(expect(call("GET", USERS + "?page=0&size=2", admin, null), 200, null)
                .get("users").size()).isEqualTo(2);
        expect(call("GET", USERS + "?size=101", admin, null), 400, "INVALID_REQUEST");
        expect(call("PUT", userPath + "/roles", admin, Map.of("roles", List.of("IDENTITY_ADMIN"))),
                403, "OPERATOR_ACCOUNT_REQUIRED");
        runRollbackProbe(owner, admin);
        String encoded = jdbc.queryForObject("SELECT password_hash FROM flowforge.app_user WHERE id = ?",
                String.class, id);
        assertThat(encoded != null && encoded.startsWith("$2") && !encoded.equals(newUserPassword)).isTrue();

        Tokens subject = login("review@example.invalid", newUserPassword);
        String changedPassword = UUID.randomUUID().toString();
        expect(call("POST", AUTH + "/change-password", subject.access(),
                Map.of("currentPassword", "wrong-password", "newPassword", changedPassword)), 401,
                "AUTHENTICATION_FAILED");
        expect(call("POST", AUTH + "/change-password", subject.access(),
                Map.of("currentPassword", newUserPassword, "newPassword", changedPassword)), 204, null);
        expect(call("GET", AUTH + "/me", subject.access(), null), 401, "AUTHENTICATION_REQUIRED");
        expect(call("POST", AUTH + "/refresh", null, Map.of("refreshToken", subject.refresh())),
                401, "AUTHENTICATION_FAILED");

        Tokens afterPassword = login("review@example.invalid", changedPassword);
        expect(call("PUT", userPath + "/roles", afterPassword.access(), Map.of("roles", List.of("AUDITOR"))),
                403, "ACCESS_DENIED");
        expect(call("GET", USERS, afterPassword.access(), null), 403, "ACCESS_DENIED");
        JsonNode roleChanged = expect(call("PUT", userPath + "/roles", admin, Map.of("roles", List.of("AUDITOR"))),
                200, null);
        assertThat(roleChanged.get("roles").get(0).asString()).isEqualTo("AUDITOR");
        expect(call("GET", AUTH + "/me", afterPassword.access(), null), 401, "AUTHENTICATION_REQUIRED");
        Tokens beforeDisable = login("review@example.invalid", changedPassword);
        expect(call("PATCH", userPath + "/status", admin, Map.of("enabled", false)), 200, null);
        expect(call("GET", AUTH + "/me", beforeDisable.access(), null), 401, "AUTHENTICATION_REQUIRED");
        expect(call("POST", AUTH + "/refresh", null, Map.of("refreshToken", beforeDisable.refresh())),
                401, "AUTHENTICATION_FAILED");
        expect(call("POST", AUTH + "/login", null, Map.of("email", "review@example.invalid",
                "password", changedPassword)), 401, "AUTHENTICATION_FAILED");
    }

    private void verifyJwtRejections(Tokens employee) throws Exception {
        Jwt token = decode(employee);
        JwtEncoder trusted = app.getBean(JwtEncoder.class);
        AuthProperties settings = app.getBean(AuthProperties.class);
        var untrusted = NimbusJwtEncoder.withSecretKey(new SecretKeySpec(randomBytes(), "HmacSHA256"))
                .algorithm(MacAlgorithm.HS256).build();

        expect(call("GET", AUTH + "/me", sign(untrusted, token, settings.issuer(), settings.audience(),
                Instant.now().plusSeconds(60)), null), 401, "AUTHENTICATION_REQUIRED");
        expect(call("GET", AUTH + "/me", sign(trusted, token, "urn:wrong", settings.audience(),
                Instant.now().plusSeconds(60)), null), 401, "AUTHENTICATION_REQUIRED");
        expect(call("GET", AUTH + "/me", sign(trusted, token, settings.issuer(), "wrong-audience",
                Instant.now().plusSeconds(60)), null), 401, "AUTHENTICATION_REQUIRED");
        expect(call("GET", AUTH + "/me", sign(trusted, token, settings.issuer(), settings.audience(),
                Instant.now().minusSeconds(60)), null), 401, "AUTHENTICATION_REQUIRED");
    }

    private static String sign(JwtEncoder encoder, Jwt original, String issuer, String audience, Instant expiry) {
        var claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience)).subject(original.getSubject())
                .issuedAt(Instant.now().minusSeconds(120)).expiresAt(expiry).id(UUID.randomUUID().toString())
                .claim("sid", original.getClaimAsString("sid")).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private void verifyRotationAndLogout(Tokens employee, Tokens manager) throws Exception {
        UUID id = CurrentActor.from(decode(employee)).sessionId();
        Tokens rotated = tokens(expect(call("POST", AUTH + "/refresh", null,
                Map.of("refreshToken", employee.refresh())), 200, null));
        assertThat(rotated.refresh().equals(employee.refresh())).isFalse();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flowforge.refresh_credential WHERE session_id = ?
                """, Integer.class, id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flowforge.refresh_credential
                WHERE session_id = ? AND token_hash = ? AND consumed_at IS NOT NULL
                """, Integer.class, id, hash(employee.refresh()))).isEqualTo(1);
        expect(call("POST", AUTH + "/refresh", null, Map.of("refreshToken", employee.refresh())),
                401, "AUTHENTICATION_FAILED");
        expect(call("GET", AUTH + "/me", rotated.access(), null), 401, "AUTHENTICATION_REQUIRED");
        expect(call("POST", AUTH + "/refresh", null, Map.of("refreshToken", rotated.refresh())),
                401, "AUTHENTICATION_FAILED");

        expect(call("POST", AUTH + "/logout", manager.access(), null), 204, null);
        expect(call("GET", AUTH + "/me", manager.access(), null), 401, "AUTHENTICATION_REQUIRED");
        expect(call("POST", AUTH + "/refresh", null, Map.of("refreshToken", manager.refresh())),
                401, "AUTHENTICATION_FAILED");

        UUID expiredSession = UUID.randomUUID();
        UUID owner = CurrentActor.from(decode(manager)).userId();
        String expired = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        OffsetDateTime now = OffsetDateTime.now();
        jdbc.update("""
                INSERT INTO flowforge.auth_session (id, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)
                """, expiredSession, owner, now.minusDays(2), now.minusDays(1));
        jdbc.update("""
                INSERT INTO flowforge.refresh_credential (token_hash, session_id, issued_at) VALUES (?, ?, ?)
                """, hash(expired), expiredSession, now.minusDays(2));
        expect(call("POST", AUTH + "/refresh", null, Map.of("refreshToken", expired)),
                401, "AUTHENTICATION_FAILED");
    }

    private void verifyRecordRules(Tokens employee, Tokens manager, Tokens finance, Tokens workflowAdmin,
                                   Tokens auditor) {
        var converter = app.getBean(DatabaseJwtAuthentication.class);
        var requesterAuth = converter.convert(decode(employee));
        var managerAuth = converter.convert(decode(manager));
        var financeAuth = converter.convert(decode(finance));
        var workflowAuth = converter.convert(decode(workflowAdmin));
        var auditorAuth = converter.convert(decode(auditor));

        UUID requester = CurrentActor.from(decode(employee)).userId();
        UUID assignee = CurrentActor.from(decode(manager)).userId();
        var fixture = createRequest(requester, assignee, "AUTHZ-ASSIGNED");
        var self = createRequest(assignee, assignee, "AUTHZ-SELF");
        var policy = app.getBean(RecordAuthorization.class);

        assertThat(policy.canReadRequest(requesterAuth, fixture.request())).isTrue();
        assertThat(policy.canReadRequest(requesterAuth, self.request())).isFalse();
        assertThat(policy.canReadRequest(requesterAuth, UUID.randomUUID())).isFalse();
        assertThat(policy.canReadRequest(managerAuth, fixture.request())).isTrue();
        assertThat(policy.canReadTask(managerAuth, fixture.task())).isTrue();
        assertThat(policy.canReadTask(financeAuth, fixture.task())).isFalse();
        assertThat(policy.canDecideTask(financeAuth, fixture.task())).isFalse();
        assertThat(policy.canDecideTask(managerAuth, fixture.task())).isTrue();
        assertThat(policy.canDecideTask(managerAuth, self.task())).isFalse();
        assertThat(policy.canDecideTask(requesterAuth, fixture.task())).isFalse();
        assertThat(policy.canManageWorkflows(workflowAuth)).isTrue();
        assertThat(policy.canDecideTask(workflowAuth, fixture.task())).isFalse();
        assertThat(policy.canReadAudit(auditorAuth)).isTrue();
        assertThat(policy.canReadRequest(auditorAuth, fixture.request())).isTrue();
        assertThat(policy.canDecideTask(auditorAuth, fixture.task())).isFalse();
        assertThat(policy.canManageWorkflows(auditorAuth)).isFalse();
    }

    private Fixture createRequest(UUID owner, UUID assignee, String reference) {
        UUID version = jdbc.queryForObject("SELECT id FROM flowforge.workflow_version WHERE published_at IS NOT NULL",
                UUID.class);
        UUID stage = jdbc.queryForObject("SELECT id FROM flowforge.workflow_stage WHERE sequence_no = 1", UUID.class);
        var fixture = new Fixture(UUID.randomUUID(), UUID.randomUUID());
        new TransactionTemplate(app.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO flowforge.approval_request
                       (id, public_reference, requester_id, workflow_version_id, request_type, status, current_revision_no)
                    VALUES (?, ?, ?, ?, 'PURCHASE', 'PENDING_APPROVAL', 1)
                    """, fixture.request(), reference, owner, version);
            jdbc.update("""
                    INSERT INTO flowforge.approval_request_revision (request_id, revision_no, workflow_version_id,
                         submitted_by, amount, currency, payload_json, route_snapshot_json)
                    VALUES (?, 1, ?, ?, 100, 'INR', '{}', '[1]')
                    """, fixture.request(), version, owner);
            jdbc.update("""
                    INSERT INTO flowforge.approval_task
                        (id, request_id, revision_no, workflow_version_id, workflow_stage_id, assignee_id)
                    VALUES (?, ?, 1, ?, ?, ?)
                    """, fixture.task(), fixture.request(), version, stage, assignee);
        });
        return fixture;
    }

    private void runRollbackProbe(Connection owner, String admin) throws Exception {
        try (var statement = owner.createStatement()) {
            statement.execute("""
                    CREATE FUNCTION flowforge.reject_audit_probe() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        IF NEW.action = 'ACCOUNT_CREATED' AND NEW.correlation_id = 'rollback-probe' THEN
                            RAISE EXCEPTION 'Synthetic audit write failure';
                        END IF;
                        RETURN NEW;
                    END;
                    $$
                    """);
            statement.execute("""
                    CREATE TRIGGER reject_audit_probe BEFORE INSERT ON flowforge.audit_event
                    FOR EACH ROW EXECUTE FUNCTION flowforge.reject_audit_probe()
                    """);
            try {
                var response = call("POST", USERS, admin, Map.of("email", "rollback@example.invalid",
                        "displayName", "Rollback", "password", UUID.randomUUID().toString(),
                        "roles", List.of("REQUESTER")), "rollback-probe");
                assertThat(response.statusCode()).isEqualTo(500);
                assertThat(mapper.readTree(response.body()).get("code").asString()).isEqualTo("INTERNAL_ERROR");
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM flowforge.app_user WHERE email = 'rollback@example.invalid'
                        """, Integer.class)).isZero();
            } finally {
                statement.execute("DROP TRIGGER reject_audit_probe ON flowforge.audit_event");
                statement.execute("DROP FUNCTION flowforge.reject_audit_probe()");
            }
        }
    }

    private void verifyAuditEvents() {
        assertThat(jdbc.queryForList("""
                SELECT DISTINCT action FROM flowforge.audit_event WHERE correlation_id = ?
                """, String.class, CORRELATION)).contains(
                "LOGIN_FAILED", "LOGIN_SUCCEEDED", "LOGOUT", "REFRESH_REUSE_DETECTED", "PASSWORD_CHANGED",
                "ACCOUNT_CREATED", "ACCOUNT_DEACTIVATED", "ROLE_ASSIGNED", "ROLE_REMOVED", "ACCESS_DENIED");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flowforge.audit_event WHERE action = 'LOGIN_FAILED'
                  AND (actor_id IS NOT NULL OR payload_json <> '{}'::jsonb)
                """, Integer.class)).isZero();
    }

    private void checkCors() throws Exception {
        var allowed = http.send(HttpRequest.newBuilder(URI.create(url + AUTH + "/login"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "http://localhost:5173").header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type").build(), HttpResponse.BodyHandlers.ofString());
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Origin")).contains("http://localhost:5173");
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();

        var rejected = http.send(HttpRequest.newBuilder(URI.create(url + AUTH + "/login"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "https://unlisted.example").header("Access-Control-Request-Method", "POST")
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(rejected.statusCode()).isEqualTo(403);
    }

    private Tokens login(String email, String password) throws Exception {
        var response = call("POST", AUTH + "/login", null, Map.of("email", email, "password", password));
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(value -> assertThat(value)
                .contains("no-store"));
        assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        return tokens(expect(response, 200, null));
    }

    private static Tokens tokens(JsonNode node) {
        return new Tokens(node.get("accessToken").asString(), node.get("refreshToken").asString());
    }

    private Jwt decode(Tokens tokens) {
        return app.getBean(JwtDecoder.class).decode(tokens.access());
    }

    private JsonNode expect(HttpResponse<String> response, int status, String code) throws Exception {
        assertThat(response.statusCode()).as(response.uri().getPath()).isEqualTo(status);
        assertThat(response.headers().firstValue("X-Correlation-ID")).contains(CORRELATION);
        if (status == 204) {
            assertThat(response.body()).isEmpty();
            return null;
        }
        JsonNode json = mapper.readTree(response.body());
        if (code != null) {
            assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(value -> assertThat(value)
                    .startsWith("application/problem+json"));
            assertThat(json.get("code").asString()).isEqualTo(code);
            assertThat(json.get("correlationId").asString()).isEqualTo(CORRELATION);
        }
        return json;
    }

    private HttpResponse<String> call(String method, String path, String token, Object body) throws Exception {
        return call(method, path, token, body, CORRELATION);
    }

    private HttpResponse<String> call(String method, String path, String token, Object body, String correlation)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(15))
                .header("X-Correlation-ID", correlation);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String hash(String token) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
    }

    private static byte[] randomBytes() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    @Override
    public void close() {
        http.close();
    }

    private record Fixture(UUID request, UUID task) {
    }

    private record Tokens(String access, String refresh) {
    }
}
