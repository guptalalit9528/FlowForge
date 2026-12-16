package com.flowforge;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import com.flowforge.requests.ApprovalRequestRevision;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PostgresFoundationIT {

    private static final String DATABASE = "flowforge_demo";
    private final String migratorPassword = UUID.randomUUID().toString();
    private final String applicationPassword = UUID.randomUUID().toString();
    private final String demoPassword = UUID.randomUUID().toString();
    private final String adminPassword = UUID.randomUUID().toString();
    private final String signingKey = newSigningKey();

    @Test
    void verifiesFlywayRuntimePrivilegesHistoryAndHealthAcrossRestarts() throws Exception {
        String externalUrl = System.getenv("FLOWFORGE_IT_ADMIN_URL");
        if (externalUrl != null) {
            assertThat(URI.create(externalUrl.substring("jdbc:".length())).getHost())
                    .as("external integration database host")
                    .isIn("127.0.0.1", "localhost", "[::1]");
            verify(new AdminDatabase(externalUrl, System.getenv("FLOWFORGE_IT_ADMIN_USER"),
                    System.getenv("FLOWFORGE_IT_ADMIN_PASSWORD")));
            return;
        }
        try (var container = new PostgreSQLContainer("postgres:17.12-bookworm")) {
            container.start();
            verify(new AdminDatabase(container.getJdbcUrl(), container.getUsername(), container.getPassword()));
        }
    }

    private void verify(AdminDatabase admin) throws Exception {
        bootstrap(admin);
        try (var app = start(admin.applicationUrl(), "5")) {
            var jdbc = app.getBean(JdbcTemplate.class);
            var flyway = app.getBean(Flyway.class);
            assertThat(flyway.info().applied()).hasSize(5);
            assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
            assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("flowforge_app");
            assertThat(jdbc.queryForObject("SHOW TIME ZONE", String.class)).isEqualTo("UTC");
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM information_schema.tables WHERE table_schema = 'flowforge'
                    """, Integer.class)).isEqualTo(15);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.app_user", Integer.class)).isZero();
            assertSqlState(() -> jdbc.execute("CREATE TABLE flowforge.runtime_ddl_must_fail(id integer)"), "42501");
            assertSqlState(() -> jdbc.execute("SELECT * FROM flowforge.flyway_schema_history"), "42501");
            assertSqlState(() -> jdbc.execute("DELETE FROM flowforge.auth_session"), "42501");
            assertSqlState(() -> jdbc.execute("UPDATE flowforge.refresh_credential SET token_hash = 'invalid'"),
                    "42501");
            assertHttp(app, "/actuator/health", 200, "\"status\":\"UP\"");
            assertHttp(app, "/actuator/health/readiness", 200, "\"status\":\"UP\"");
            assertHttp(app, "/v3/api-docs", 401, "\"code\":\"AUTHENTICATION_REQUIRED\"");
            assertHttp(app, "/api/v1/auth/me", 401, "\"correlationId\":\"integration-check\"");
        }

        try (var app = start(admin.applicationUrl(), "5", "demo")) {
            var jdbc = app.getBean(JdbcTemplate.class);
            assertThat(app.getBean(Flyway.class).info().applied()).hasSize(6);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.app_user", Integer.class)).isEqualTo(7);
            assertThat(jdbc.queryForObject("""
                    SELECT policy_json->'stages'->1->'when'->>'operator'
                    FROM flowforge.workflow_version WHERE published_at IS NOT NULL
                    """, String.class)).isEqualTo("GTE");
            assertThat(jdbc.queryForObject("""
                    SELECT policy_json->'stages'->2->'when'->>'operator'
                    FROM flowforge.workflow_version WHERE published_at IS NOT NULL
                    """, String.class)).isEqualTo("GT");
            assertHttp(app, "/v3/api-docs", 200, "FlowForge API");
            assertHttp(app, "/actuator/health", 200, "\"status\":\"UP\"");
            verifyRevisionHistory(app, jdbc);
            try (var connection = admin.connect(admin.applicationUrl());
                 var checks = new IdentityApiChecks(app, jdbc, demoPassword, adminPassword)) {
                checks.verify(connection);
            }
        }

        long savedNotices;
        long savedOutbox;
        try (var app = start(admin.applicationUrl(), "7", "demo")) {
            var jdbc = app.getBean(JdbcTemplate.class);
            assertThat(app.getBean(Flyway.class).info().applied()).hasSize(8);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.app_user", Integer.class)).isEqualTo(8);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.approval_request_revision",
                    Integer.class)).isEqualTo(4);
            assertThat(jdbc.queryForList("""
                    SELECT r.amount FROM flowforge.approval_request_revision r
                    JOIN flowforge.approval_request q ON q.id = r.request_id
                    WHERE q.public_reference = 'DEMO-IT-01' ORDER BY r.revision_no
                    """, BigDecimal.class)).containsExactly(new BigDecimal("9999.99"), new BigDecimal("10000.00"));
            assertHttp(app, "/actuator/health/readiness", 200, "\"status\":\"UP\"");
        }
        try (var app = start(admin.applicationUrl(), "10", "demo")) {
            var jdbc = app.getBean(JdbcTemplate.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.department",Integer.class)).isEqualTo(10);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.approval_request_revision",Integer.class)).isEqualTo(4);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.app_user WHERE department_id IS NULL",Integer.class)).isEqualTo(8);
            assertSqlState(() -> jdbc.update("DELETE FROM flowforge.department"),"42501");
            try (var checks = new CoreApiChecks(app, demoPassword)) {
                checks.verifyWorkflows();
                checks.verifyRouting();
                checks.verifyRequests();
                checks.verifyApprovals();
                checks.verifyNotifications(new com.flowforge.notifications.NotificationChecks(app), adminPassword);
            }
            savedNotices = jdbc.queryForObject("SELECT count(*) FROM flowforge.notification", Long.class);
            savedOutbox = jdbc.queryForObject("SELECT count(*) FROM flowforge.outbox_message", Long.class);
            assertThat(savedNotices).isPositive();
        }
        try (var app = start(admin.applicationUrl(), "latest", "demo")) {
            var jdbc = app.getBean(JdbcTemplate.class);
            assertThat(app.getBean(Flyway.class).info().applied()).hasSize(11);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.notification", Long.class))
                    .isEqualTo(savedNotices);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.outbox_message", Long.class))
                    .isEqualTo(savedOutbox);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.experiment_measurement", Long.class)).isZero();
            assertSqlState(() -> jdbc.update("DELETE FROM flowforge.notification"), "42501");
            assertSqlState(() -> jdbc.update("UPDATE flowforge.experiment_measurement SET source = 'changed'"), "42501");
            try (var checks = new CoreApiChecks(app, demoPassword)) {
                checks.verifyReporting(app.getBean(PlatformTransactionManager.class), adminPassword);
            }
        }
    }

    private void verifyRevisionHistory(ConfigurableApplicationContext app, JdbcTemplate jdbc) {
        UUID request = UUID.randomUUID();
        UUID original = UUID.randomUUID();
        UUID task = UUID.randomUUID();
        UUID requester = id(jdbc, "SELECT id FROM flowforge.app_user WHERE email = 'requester@example.invalid'");
        UUID manager = id(jdbc, "SELECT id FROM flowforge.app_user WHERE email = 'manager@example.invalid'");
        UUID policy = id(jdbc, "SELECT id FROM flowforge.workflow_version WHERE published_at IS NOT NULL");
        UUID stage = id(jdbc, "SELECT id FROM flowforge.workflow_stage WHERE sequence_no = 1");

        var tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO flowforge.approval_request
                        (id, public_reference, requester_id, workflow_version_id, request_type, status, current_revision_no)
                    VALUES (?, 'DEMO-IT-01', ?, ?, 'PURCHASE', 'PENDING_APPROVAL', 1)
                    """, request, requester, policy);
            insertRevision(jdbc, original, request, 1, requester, policy, new BigDecimal("9999.99"), "[1]");
            insertTask(jdbc, task, request, policy, stage, manager);
        });

        assertSqlState(() -> insertTask(jdbc, UUID.randomUUID(), request, policy, stage, manager), "23505");
        tx.executeWithoutResult(status -> {
            jdbc.update("UPDATE flowforge.approval_task SET status = 'COMPLETED', completed_at = now() WHERE id = ?",
                    task);
            jdbc.update("""
                    INSERT INTO flowforge.approval_decision (task_id, actor_id, decision, comment)
                    VALUES (?, ?, 'RETURN_FOR_CORRECTION', 'Verify the amount')
                    """, task, manager);
            insertRevision(jdbc, UUID.randomUUID(), request, 2, requester, policy,
                    new BigDecimal("10000.00"), "[1,2]");
            jdbc.update("UPDATE flowforge.approval_request SET current_revision_no = 2 WHERE id = ?", request);
        });

        try (var em = app.getBean(EntityManagerFactory.class).createEntityManager()) {
            var revision = em.find(ApprovalRequestRevision.class, original);
            assertThat(revision.getAmount()).isEqualByComparingTo("9999.99");
            assertThat(revision.getCurrency()).isEqualTo("INR");
        }
        assertThat(jdbc.queryForObject("SELECT revision_no FROM flowforge.approval_task WHERE id = ?",
                Integer.class, task)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.approval_decision WHERE task_id = ?",
                Integer.class, task)).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT jsonb_array_length(route_snapshot_json) FROM flowforge.approval_request_revision
                WHERE request_id = ? ORDER BY revision_no
                """, Integer.class, request)).containsExactly(1, 2);
        assertSqlState(() -> jdbc.update("UPDATE flowforge.approval_request_revision SET payload_json = '{}'"),
                "42501");
        assertThatThrownBy(() -> jdbc.update("UPDATE flowforge.approval_task SET due_at = now() WHERE id = ?", task))
                .rootCause().hasMessageContaining("Completed approval tasks are immutable");
        assertThatThrownBy(() -> jdbc.update("UPDATE flowforge.workflow_version SET published_at = now()"))
                .rootCause().hasMessageContaining("Published workflow versions are immutable");
        assertSqlState(() -> jdbc.update("DELETE FROM flowforge.audit_event"), "42501");
    }

    private static void assertSqlState(Runnable operation, String sqlState) {
        assertThatThrownBy(operation::run).rootCause().isInstanceOfSatisfying(SQLException.class,
                cause -> assertThat(cause.getSQLState()).isEqualTo(sqlState));
    }

    private static void insertRevision(JdbcTemplate jdbc, UUID id, UUID request, int number, UUID requester,
                                       UUID policy, BigDecimal amount, String route) {
        jdbc.update("""
                INSERT INTO flowforge.approval_request_revision
                    (id, request_id, revision_no, workflow_version_id, submitted_by,
                     amount, currency, payload_json, route_snapshot_json)
                VALUES (?, ?, ?, ?, ?, ?, 'INR', '{"purpose":"Synthetic fixture"}', CAST(? AS jsonb))
                """, id, request, number, policy, requester, amount, route);
    }

    private static void insertTask(JdbcTemplate jdbc, UUID task, UUID request, UUID policy, UUID stage, UUID manager) {
        jdbc.update("""
                INSERT INTO flowforge.approval_task
                    (id, request_id, revision_no, workflow_version_id, workflow_stage_id, assignee_id)
                VALUES (?, ?, 1, ?, ?, ?)
                """, task, request, policy, stage, manager);
    }

    private static UUID id(JdbcTemplate jdbc, String sql) {
        return jdbc.queryForObject(sql, UUID.class);
    }

    private ConfigurableApplicationContext start(String url, String target, String... profiles) {
        boolean demo = profiles.length != 0;
        return new SpringApplicationBuilder(FlowForgeApplication.class).profiles(profiles).run(
                "--server.port=0", "--server.address=127.0.0.1", "--debug=false",
                "--flowforge.evaluation.baseline=" + (Boolean.getBoolean("flowforge.test.historical")
                        ? "classpath:research/baseline_metrics.csv" : "classpath:fixtures/synthetic-baseline.csv"),
                "--flowforge.notifications.enabled=false",
                "--flowforge.notifications.escalation-email=senior@example.invalid",
                "--flowforge.notifications.escalate-after-due=0s",
                "--spring.datasource.url=" + url, "--spring.datasource.username=flowforge_app",
                "--spring.datasource.password=" + applicationPassword, "--spring.flyway.url=" + url,
                "--spring.flyway.user=flowforge_migrator", "--spring.flyway.password=" + migratorPassword,
                "--spring.flyway.target=" + target,
                "--flowforge.auth.signing-key=" + signingKey,
                "--flowforge.auth.allowed-origins=http://localhost:5173",
                "--FLOWFORGE_DEMO_PASSWORD=" + (demo ? demoPassword : ""),
                "--FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL=" + (demo ? "operator@example.invalid" : ""),
                "--FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD=" + (demo ? adminPassword : ""));
    }

    private static String newSigningKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    private void bootstrap(AdminDatabase admin) throws Exception {
        try (var connection = admin.connect(admin.url()); var statement = connection.createStatement()) {
            statement.execute("CREATE ROLE flowforge_runtime NOLOGIN");
            statement.execute("CREATE ROLE flowforge_migrator LOGIN PASSWORD '" + migratorPassword + "'");
            statement.execute("CREATE ROLE flowforge_app LOGIN PASSWORD '" + applicationPassword
                    + "' IN ROLE flowforge_runtime");
            if (!DATABASE.equals(connection.getCatalog())) {
                statement.execute("CREATE DATABASE " + DATABASE);
            }
        }
        try (var connection = admin.connect(admin.applicationUrl()); var statement = connection.createStatement()) {
            statement.execute("REVOKE ALL ON DATABASE flowforge_demo FROM PUBLIC");
            statement.execute("GRANT CONNECT ON DATABASE flowforge_demo TO flowforge_app, flowforge_migrator");
            statement.execute("CREATE SCHEMA flowforge AUTHORIZATION flowforge_migrator");
        }
    }

    private static void assertHttp(ConfigurableApplicationContext app, String path, int status, String body)
            throws Exception {
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(10)).header("X-Correlation-ID", "integration-check").build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(status);
            assertThat(response.body()).contains(body);
            assertThat(response.headers().firstValue("X-Correlation-ID")).contains("integration-check");
        }
    }

    private record AdminDatabase(String url, String username, String password) {

        Connection connect(String jdbcUrl) throws Exception {
            return DriverManager.getConnection(jdbcUrl, username, password);
        }

        String applicationUrl() {
            URI source = URI.create(url.substring("jdbc:".length()));
            return "jdbc:postgresql://" + source.getRawAuthority() + "/" + DATABASE;
        }
    }
}
