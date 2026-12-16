package com.flowforge;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

final class CoreApiChecks implements AutoCloseable {
    private final String base;
    private final String password;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final java.util.Map<String, String> tokens = new java.util.HashMap<>();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    CoreApiChecks(ConfigurableApplicationContext app, String password) {
        this.base = "http://127.0.0.1:" + ((ServletWebServerApplicationContext) app).getWebServer().getPort()
                + "/api/v1";
        this.password = password;
        this.json = app.getBean(ObjectMapper.class);
        this.jdbc = app.getBean(JdbcTemplate.class);
    }

    void verifyWorkflows() {
        String admin = login("workflow-admin");
        String requester = login("requester");
        String auditor = login("auditor");
        String create = """
                {"code":"TEST_POLICY","name":"Integration purchase policy"}
                """;
        check("POST", "/workflows", requester, create, 403);
        String workflow = "/workflows/" + check("POST", "/workflows", admin, create, 201).path("id").asString();
        check("POST", "/workflows", admin, create, 409);
        check("POST", workflow + "/drafts", admin, """
                {"expectedDraftVersion":0,"stages":[]}
                """, 200);
        check("POST", workflow + "/validate", admin, expected(1), 422);
        check("POST", workflow + "/publish", admin, expected(1), 422);
        check("PATCH", workflow, admin, """
                {"expectedDraftVersion":1,"stages":[{"sequence":1,"name":"Manager approval",
                 "assigneeRole":"MANAGER","slaHours":48,"when":{"operator":"ALWAYS"}}]}
                """, 200);
        check("POST", workflow + "/validate", admin, expected(2), 200);
        var first = send("POST", workflow + "/publish", admin, expected(2), null);
        var second = send("POST", workflow + "/publish", admin, expected(2), null);
        assertThat(new int[]{first.join().statusCode(), second.join().statusCode()}).containsExactlyInAnyOrder(200, 409);
        var published = json.readTree((first.join().statusCode() == 200 ? first : second).join().body());
        String version = published.path("workflowVersionId").asString();
        assertThat(check("GET", workflow, admin, null, 200).path("activeVersionId").asString()).isEqualTo(version);
        assertThat(check("GET", workflow + "/versions", auditor, null, 200).size()).isEqualTo(1);
        var discoverable = check("GET", "/workflows/published-definitions", auditor, null, 200);
        assertThat(discoverable.valueStream().anyMatch(row -> "TEST_POLICY".equals(row.path("code").asString())
                && !row.has("draft"))).isTrue();
        check("GET", "/workflows/published-definitions", requester, null, 403);
        check("GET", workflow + "/versions/" + UUID.randomUUID(), admin, null, 404);
        check("PATCH", workflow, admin, """
                {"expectedDraftVersion":3,"stages":[]}
                """, 409);
        check("PATCH", workflow + "/status", admin, expected(3), 200);
        assertThat(check("GET", workflow, admin, null, 200).path("activeVersionId").isNull()).isTrue();
        check("GET", workflow + "/versions/" + version, auditor, null, 200);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flowforge.audit_event WHERE action = 'WORKFLOW_PUBLISHED' AND entity_id = ?
                """, Integer.class, UUID.fromString(version))).isEqualTo(1);
    }

    void verifyRouting() {
        String admin = login("workflow-admin");
        UUID workflow = jdbc.queryForObject("SELECT id FROM flowforge.workflow_definition WHERE code = 'PURCHASE'",
                UUID.class);
        String versions = "/workflows/" + workflow + "/versions";
        String version = check("GET", versions, admin, null, 200).get(0).path("workflowVersionId").asString();
        String preview = versions + "/" + version + "/preview";
        String[] amounts = {"1", "9999.99", "10000", "10000.01", "49999.99", "50000", "50000.01", "80000"};
        int[] counts = {1, 1, 2, 2, 2, 2, 3, 3};
        var roles = List.of("MANAGER", "FINANCE", "SENIOR_MANAGEMENT");
        for (int index = 0; index < amounts.length; index++) {
            var route = check("POST", preview, admin, purchase(amounts[index]), 200).path("stages");
            assertThat(route.size()).as(amounts[index]).isEqualTo(counts[index]);
            for (int stage = 0; stage < counts[index]; stage++) {
                assertThat(route.get(stage).path("role").asString()).isEqualTo(roles.get(stage));
            }
        }
        var first = check("POST", preview, admin, purchase("10000.00"), 200);
        assertThat(check("POST", preview, admin, purchase("10000.00"), 200)).isEqualTo(first);
        for (String bad : List.of("0", "-1", "\"10000\"", "null", "true", "{}", "10000.001", "10000.000",
                "100000000000000000")) {
            check("POST", preview, admin, purchase(bad), 422);
        }
        check("POST", preview, admin, "{\"currency\":\"INR\",\"purpose\":\"Missing amount\"}", 422);
        check("POST", preview, login("requester"), purchase("1"), 403);
        assertThat(check("POST", preview, admin, purchase("99999999999999999.99"), 200).path("stages").size())
                .isEqualTo(3);
        String separate = "/workflows/" + jdbc.queryForObject(
                "SELECT id FROM flowforge.workflow_definition WHERE code = 'TEST_POLICY'", UUID.class);
        String old = check("GET", separate + "/versions", admin, null, 200).get(0)
                .path("workflowVersionId").asString();
        check("POST", separate + "/drafts", admin, draft(4, 500, 50000), 200);
        String next = check("POST", separate + "/publish", admin, expected(5), 200)
                .path("workflowVersionId").asString();
        assertThat(check("POST", separate + "/versions/" + old + "/preview", admin, purchase("1000"), 200)
                .path("stages").size()).isEqualTo(1);
        assertThat(check("POST", separate + "/versions/" + next + "/preview", admin, purchase("1000"), 200)
                .path("stages").size()).isEqualTo(2);
        check("POST", separate + "/versions/" + version + "/preview", admin, purchase("1"), 404);
    }

    private static String purchase(String amount) {
        return "{\"amount\":" + amount + ",\"currency\":\"INR\",\"purpose\":\"Synthetic integration fixture\"}";
    }

    void verifyRequests() {
        String requester = login("requester");
        String manager = login("manager");
        String auditor = login("auditor");
        String workflowAdmin = login("workflow-admin");
        String draftPath = "/requests/" + check("POST", "/requests/drafts", requester,
                submission("8000"), 201).path("requestId").asString();
        assertThat(check("GET", draftPath + "/status", requester, null, 200).path("workflowVersionId").isNull())
                .isTrue();
        check("GET", draftPath, manager, null, 404);
        check("GET", draftPath, workflowAdmin, null, 403);
        check("GET", draftPath, auditor, null, 200);
        String patch = "{\"expectedVersion\":0,\"payload\":" + purchase("25000") + "}";
        check("PATCH", draftPath, requester, patch, 200);
        check("PATCH", draftPath, requester, patch, 409);
        String key = UUID.randomUUID().toString();
        var submitted = check("POST", draftPath + "/submissions", requester, "{\"expectedVersion\":1}", key, 200);
        assertThat(submitted.path("status").asString()).isEqualTo("PENDING_APPROVAL");
        assertThat(submitted.path("workflowVersionId").isTextual()).isTrue();
        assertThat(check("POST", draftPath + "/submissions", requester, "{\"expectedVersion\":1}", key, 200))
                .isEqualTo(submitted);
        var tasks = check("GET", draftPath + "/timeline", requester, null, 200).path("tasks");
        assertThat(tasks.size()).isEqualTo(2);
        assertThat(tasks.get(0).path("status").asString()).isEqualTo("OPEN");
        assertThat(tasks.get(1).path("status").asString()).isEqualTo("WAITING");
        assertThat(tasks.get(1).path("dueAt").isNull()).isTrue();
        var revision = check("GET", draftPath + "/revisions", requester, null, 200).get(0);
        assertThat(revision.path("payload").path("amount").decimalValue()).isEqualByComparingTo("25000");
        assertThat(revision.path("route").size()).isEqualTo(2);
        check("GET", draftPath, manager, null, 200);
        check("GET", draftPath, login("finance"), null, 404);
        assertThat(check("GET", "/requests?page=0&size=1", requester, null, 200).size()).isEqualTo(1);
        assertThat(check("GET", "/requests?status=PENDING_APPROVAL", requester, null, 200).valueStream()
                .allMatch(row -> "PENDING_APPROVAL".equals(row.path("status").asString()))).isTrue();

        String concurrentKey = UUID.randomUUID().toString();
        var first = send("POST", "/requests", requester, submission("8000"), concurrentKey);
        var second = send("POST", "/requests", requester, submission("8000"), concurrentKey);
        assertThat(new int[]{first.join().statusCode(), second.join().statusCode()}).containsExactly(201, 201);
        var single = json.readTree(first.join().body());
        assertThat(json.readTree(second.join().body())).isEqualTo(single);
        check("POST", "/requests", requester, submission("8001"), concurrentKey, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.approval_task WHERE request_id = ?",
                Integer.class, UUID.fromString(single.path("requestId").asString()))).isEqualTo(1);

        long before = jdbc.queryForObject("SELECT count(*) FROM flowforge.approval_request", Long.class);
        String retry = UUID.randomUUID().toString();
        try {
            jdbc.update("UPDATE flowforge.app_user SET enabled = false WHERE email = 'senior@example.invalid'");
            var failure = check("POST", "/requests", requester, submission("80000"), retry, 409);
            assertThat(failure.path("code").asString()).isEqualTo("NO_ELIGIBLE_APPROVER");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.approval_request", Long.class))
                    .isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM flowforge.idempotency_record WHERE idempotency_key = ?",
                    Integer.class, retry)).isZero();
        } finally {
            jdbc.update("UPDATE flowforge.app_user SET enabled = true WHERE email = 'senior@example.invalid'");
        }
        check("POST", "/requests", requester, submission("80000"), retry, 201);
    }

    private static String submission(String amount) {
        return "{\"workflowCode\":\"PURCHASE\",\"requestType\":\"PURCHASE\",\"payload\":" + purchase(amount) + "}";
    }

    void verifyApprovals() {
        String requester = login("requester");
        String manager = login("manager");
        String finance = login("finance");
        String senior = login("senior");
        String admin = login("workflow-admin");
        var single = startPurchase(requester, "8000");
        String singleId = single.path("requestId").asString();
        String singleTask = single.path("currentTaskId").asString();
        check("POST", decisionPath(singleTask), finance, decision("APPROVE"), newKey(), 403);
        check("POST", decisionPath(singleTask), admin, decision("APPROVE"), newKey(), 403);
        assertThat(check("GET", "/tasks?size=100", manager, null, 200).valueStream()
                .map(task -> task.path("taskId").asString())).contains(singleTask);
        String key = newKey();
        var first = send("POST", decisionPath(singleTask), manager, decision("APPROVE"), key);
        String competingKey = newKey();
        var competing = send("POST", decisionPath(singleTask), manager, decision("REJECT"), competingKey);
        assertThat(new int[]{first.join().statusCode(), competing.join().statusCode()}).containsExactlyInAnyOrder(200, 409);
        boolean approved = first.join().statusCode() == 200;
        var winner = json.readTree((approved ? first : competing).join().body());
        assertThat(check("POST", decisionPath(singleTask), manager, decision(approved ? "APPROVE" : "REJECT"),
                approved ? key : competingKey, 200)).isEqualTo(winner);
        check("POST", decisionPath(singleTask), manager, decision("APPROVE"), newKey(), 409);
        assertThat(check("GET", "/tasks/" + singleTask, manager, null, 200).path("decision").path("decisionId")
                .asString()).isEqualTo(winner.path("decisionId").asString());
        assertThat(check("GET", "/tasks?history=true", manager, null, 200).valueStream()
                .anyMatch(task -> singleTask.equals(task.path("taskId").asString()))).isTrue();
        assertThat(check("GET", "/tasks?history=true", finance, null, 200).valueStream()
                .noneMatch(task -> singleTask.equals(task.path("taskId").asString()))).isTrue();
        assertThat(timeline(singleId, requester).path("tasks").size()).isEqualTo(1);

        var two = startPurchase(requester, "25000");
        String twoId = two.path("requestId").asString();
        String managerTask = two.path("currentTaskId").asString();
        String financeTask = timeline(twoId, requester).path("tasks").get(1).path("taskId").asString();
        check("POST", decisionPath(financeTask), finance, decision("APPROVE"), newKey(), 409);
        String retry = newKey();
        try {
            jdbc.update("UPDATE flowforge.app_user SET enabled = false WHERE email = 'finance@example.invalid'");
            check("POST", decisionPath(managerTask), manager, decision("APPROVE"), retry, 409);
            assertThat(timeline(twoId, requester).path("tasks").get(0).path("decision").isNull()).isTrue();
            assertThat(hasEvent(twoId, requester, "TASK_APPROVED")).isFalse();
        } finally {
            jdbc.update("UPDATE flowforge.app_user SET enabled = true WHERE email = 'finance@example.invalid'");
        }
        check("POST", decisionPath(managerTask), manager, decision("APPROVE"), retry, 200);
        assertThat(decide(financeTask, finance, "APPROVE").path("status").asString()).isEqualTo("APPROVED");
        assertThat(check("GET", "/requests/" + twoId + "/status", requester, null, 200)
                .path("completedAt").isTextual()).isTrue();

        var rejected = startPurchase(requester, "80000");
        String rejectedId = rejected.path("requestId").asString();
        String rejectionTask = decide(rejected.path("currentTaskId").asString(), manager, "APPROVE")
                .path("nextTaskId").asString();
        check("POST", decisionPath(rejectionTask), finance, "{\"decision\":\"REJECT\"}", newKey(), 422);
        assertThat(decide(rejectionTask, finance, "REJECT").path("status").asString()).isEqualTo("REJECTED");
        var rejectedTasks = timeline(rejectedId, requester).path("tasks");
        assertThat(rejectedTasks.get(0).path("decision").path("decision").asString()).isEqualTo("APPROVE");
        assertThat(rejectedTasks.get(2).path("status").asString()).isEqualTo("SKIPPED");
        check("POST", decisionPath(rejectedTasks.get(2).path("taskId").asString()), senior, decision("APPROVE"),
                newKey(), 409);
        assertThat(hasEvent(rejectedId, requester, "REQUEST_REJECTED")).isTrue();

        var three = startPurchase(requester, "80000");
        String threeId = three.path("requestId").asString();
        String financeNext = decide(three.path("currentTaskId").asString(), manager, "APPROVE")
                .path("nextTaskId").asString();
        String seniorNext = decide(financeNext, finance, "APPROVE").path("nextTaskId").asString();
        assertThat(decide(seniorNext, senior, "APPROVE").path("status").asString()).isEqualTo("APPROVED");
        assertThat(timeline(threeId, login("auditor")).path("events").valueStream()
                .map(event -> event.path("action").asString()))
                .containsExactly("REQUEST_SUBMITTED", "APPROVAL_TASK_ACTIVATED", "TASK_APPROVED",
                        "APPROVAL_TASK_ACTIVATED", "TASK_APPROVED", "APPROVAL_TASK_ACTIVATED", "TASK_APPROVED",
                        "REQUEST_APPROVED");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flowforge.outbox_message WHERE payload_json->>'requestId' = ?
                """, Integer.class, threeId)).isEqualTo(8);

        verifyCorrectionAndVersion(requester, manager, finance, admin);
        verifySelfApproval(requester);
    }

    private void verifyCorrectionAndVersion(String requester, String manager, String finance, String admin) {
        var original = startPurchase(requester, "80000");
        String request = original.path("requestId").asString();
        String originalVersion = original.path("workflowVersionId").asString();
        String oldTask = original.path("currentTaskId").asString();
        String oldFinance = decide(oldTask, manager, "APPROVE").path("nextTaskId").asString();
        var returned = decide(oldFinance, finance, "RETURN_FOR_CORRECTION");
        assertThat(returned.path("status").asString()).isEqualTo("RETURNED_FOR_CORRECTION");

        UUID definition = jdbc.queryForObject("SELECT id FROM flowforge.workflow_definition WHERE code = 'PURCHASE'",
                UUID.class);
        String workflow = "/workflows/" + definition;
        check("POST", workflow + "/drafts", admin, draft(0, 30000, 60000), 200);
        String version2 = check("POST", workflow + "/publish", admin, expected(1), 200)
                .path("workflowVersionId").asString();
        var next = startPurchase(requester, "25000");
        assertThat(next.path("workflowVersionId").asString()).isEqualTo(version2);
        assertThat(timeline(next.path("requestId").asString(), requester).path("tasks").size()).isEqualTo(1);
        String resubmit = "{\"expectedRevision\":1,\"payload\":" + purchase("25000") + "}";
        String correctionKey = newKey();
        var corrected = check("POST", "/requests/" + request + "/resubmissions", requester, resubmit,
                correctionKey, 200);
        assertThat(check("POST", "/requests/" + request + "/resubmissions", requester, resubmit,
                correctionKey, 200)).isEqualTo(corrected);
        assertThat(corrected.path("workflowVersionId").asString()).isEqualTo(originalVersion);
        assertThat(corrected.path("currentRevision").asInt()).isEqualTo(2);
        var history = check("GET", "/requests/" + request + "/revisions", requester, null, 200);
        assertThat(history.get(0).path("payload").path("amount").decimalValue()).isEqualByComparingTo("80000");
        assertThat(history.get(1).path("payload").path("amount").decimalValue()).isEqualByComparingTo("25000");
        assertThat(history.get(0).path("route").size()).isEqualTo(3);
        assertThat(history.get(1).path("route").size()).isEqualTo(2);
        var timeline = timeline(request, requester);
        assertThat(timeline.path("tasks").get(1).path("decision").path("decision").asString())
                .isEqualTo("RETURN_FOR_CORRECTION");
        assertThat(timeline.path("tasks").get(3).path("role").asString()).isEqualTo("MANAGER");
        assertThat(timeline.path("tasks").get(3).path("status").asString()).isEqualTo("OPEN");
        check("POST", decisionPath(oldFinance), finance, decision("APPROVE"), newKey(), 409);
        String newFinance = decide(corrected.path("currentTaskId").asString(), manager, "APPROVE")
                .path("nextTaskId").asString();
        assertThat(decide(newFinance, finance, "APPROVE").path("status").asString()).isEqualTo("APPROVED");
        check("GET", workflow + "/versions/" + originalVersion, admin, null, 200);
        check("GET", workflow + "/versions/" + version2, admin, null, 200);
    }

    private void verifySelfApproval(String requester) {
        var request = startPurchase(requester, "1");
        UUID owner = UUID.fromString(request.path("requesterId").asString());
        UUID task = UUID.fromString(request.path("currentTaskId").asString());
        UUID assigned = jdbc.queryForObject("SELECT assignee_id FROM flowforge.approval_task WHERE id = ?", UUID.class,
                task);
        assertThat(assigned).isNotEqualTo(owner);
        try {
            jdbc.update("""
                    INSERT INTO flowforge.user_role (user_id, role_id)
                    SELECT ?, id FROM flowforge.app_role WHERE code IN ('APPROVER', 'MANAGER')
                    """, owner);
            // Exercise the explicit self-approval guard even if a legacy task is assigned incorrectly.
            jdbc.update("UPDATE flowforge.approval_task SET assignee_id = ? WHERE id = ?", owner, task);
            check("POST", decisionPath(task.toString()), requester, decision("APPROVE"), newKey(), 403);
        } finally {
            jdbc.update("UPDATE flowforge.approval_task SET assignee_id = ? WHERE id = ?", assigned, task);
            jdbc.update("""
                    DELETE FROM flowforge.user_role WHERE user_id = ?
                    AND role_id IN (SELECT id FROM flowforge.app_role WHERE code IN ('APPROVER', 'MANAGER'))
                    """, owner);
        }
    }

    void verifyNotifications(com.flowforge.notifications.NotificationChecks delivery, String adminPassword) {
        String requester = login("requester");
        String manager = login("manager");
        var purchase = startPurchase(requester, "40000");
        String requestId = purchase.path("requestId").asString();
        UUID task = UUID.fromString(purchase.path("currentTaskId").asString());
        UUID exhausted = delivery.verifyProcessing(UUID.fromString(requestId));
        String outboxPath = "/admin/outbox/" + exhausted;
        check("POST", outboxPath + "/retry", requester, null, 403);
        String operator = operator(adminPassword);
        assertThat(check("GET", outboxPath, operator, null, 200).path("state").asString()).isEqualTo("DEAD");
        check("POST", outboxPath + "/retry", operator, null, 200);
        delivery.drain();
        assertThat(check("GET", outboxPath, operator, null, 200).path("state").asString()).isEqualTo("SENT");
        var notice = check("GET", "/notifications?size=100", manager, null, 200).valueStream()
                .filter(n -> requestId.equals(n.path("requestId").asString())
                        && "APPROVAL_TASK_ACTIVATED".equals(n.path("purpose").asString())).findFirst().orElseThrow();
        String path = "/notifications/" + notice.path("id").asString();
        assertThat(notice.path("readAt").isNull()).isTrue();
        check("GET", path, requester, null, 404);
        check("PATCH", path + "/read", requester, null, 404);
        assertThat(check("PATCH", path + "/read", manager, null, 200).path("readAt").isTextual()).isTrue();
        delivery.verifySla(task);
        delivery.drain();
        var senior = check("GET", "/notifications?size=100", login("senior"), null, 200);
        assertThat(senior.valueStream().anyMatch(n -> "APPROVAL_ESCALATED".equals(n.path("purpose").asString())
                && n.path("requestId").isNull())).isTrue();
        var next = decide(task.toString(), manager, "APPROVE");
        decide(next.path("nextTaskId").asString(), login("finance"), "APPROVE");
        delivery.verifyCompleted(task);
        delivery.drain();
        assertThat(check("GET", "/notifications?size=100", requester, null, 200).valueStream()
                .anyMatch(n -> requestId.equals(n.path("requestId").asString())
                        && "REQUEST_APPROVED".equals(n.path("purpose").asString()))).isTrue();
        check("POST", "/notifications/read-all", requester, null, 200);
        assertThat(check("GET", "/notifications/unread-count", requester, null, 200).path("unread").asInt()).isZero();
        String racedTask = startPurchase(requester, "8000").path("currentTaskId").asString();
        delivery.verifyDecisionRace(UUID.fromString(racedTask), () -> decide(racedTask, manager, "APPROVE"));
    }

    private JsonNode startPurchase(String requester, String amount) {
        return check("POST", "/requests", requester, submission(amount), newKey(), 201);
    }

    void verifyReporting(org.springframework.transaction.PlatformTransactionManager transactions, String adminPassword) {
        String admin = login("workflow-admin");
        String auditor = login("auditor");
        String requester = login("requester");
        String manager = login("manager");
        String operator = operator(adminPassword);
        String path = "/workflows/" + check("POST", "/workflows", admin,
                "{\"code\":\"REPORT_FIXTURE\",\"name\":\"Synthetic reporting integration\"}", 201).path("id").asString();
        check("POST", path + "/drafts", admin, """
                {"expectedDraftVersion":0,"stages":[{"sequence":1,"name":"Manager","assigneeRole":"MANAGER",
                  "slaHours":4,"when":{"operator":"ALWAYS"}}]}
                """, 200);
        UUID version = UUID.fromString(check("POST", path + "/publish", admin, expected(1), 200)
                .path("workflowVersionId").asString());
        new ReportingFixture(jdbc, transactions, version).insert();
        String range = "?workflow=REPORT_FIXTURE&startDate=2026-01-10&endDate=2026-01-11";
        var summary = check("GET", "/reports/summary" + range, auditor, null, 200);
        assertThat(summary.path("totalSubmitted").asInt()).isEqualTo(5);
        assertThat(summary.path("approved").asInt()).isEqualTo(2);
        assertThat(summary.path("rejected").asInt()).isEqualTo(1);
        assertThat(summary.path("drafts").asInt()).isEqualTo(1);
        assertThat(summary.path("returnedForCorrection").asInt()).isEqualTo(1);
        assertThat(summary.path("inProgress").asInt()).isEqualTo(1);
        assertThat(summary.path("approvalPercent").decimalValue()).isEqualByComparingTo("66.67");
        assertThat(summary.path("rejectionPercent").decimalValue()).isEqualByComparingTo("33.33");
        assertThat(summary.path("completionPercent").decimalValue()).isEqualByComparingTo("60");
        assertThat(summary.path("correctionPercent").decimalValue()).isEqualByComparingTo("40");
        assertThat(summary.path("slaCompliancePercent").decimalValue()).isEqualByComparingTo("50");
        assertThat(check("GET", "/reports/summary" + range, manager, null, 200).path("totalSubmitted").asInt()).isZero();
        assertThat(check("GET", "/reports/summary" + range, login("finance"), null, 200).path("activeTasks").asInt())
                .isZero();
        assertThat(check("GET", "/reports/summary" + range, requester, null, 200).path("totalSubmitted").asInt())
                .isEqualTo(5);
        check("GET", "/reports/summary" + range, operator, null, 403);
        check("GET", "/reports/summary?startDate=2026-01-11&endDate=2026-01-11", auditor, null, 400);
        var empty = check("GET", "/reports/summary?workflow=REPORT_FIXTURE&startDate=2026-01-11&endDate=2026-01-12",
                auditor, null, 200);
        assertThat(empty.path("approvalPercent").isNull()).isTrue();
        assertThat(empty.path("totalSubmitted").asInt()).isZero();
        assertThat(check("GET", "/reports/summary" + range + "&status=REJECTED", auditor, null, 200)
                .path("totalSubmitted").asInt()).isEqualTo(1);
        var duration = check("GET", "/reports/approval-duration" + range, auditor, null, 200);
        assertThat(duration.path("completedWithDuration").asInt()).isEqualTo(3);
        assertThat(duration.path("incompleteCount").asInt()).isEqualTo(2);
        assertThat(duration.path("medianSeconds").decimalValue()).isEqualByComparingTo("21600");
        assertThat(duration.path("p90Seconds").decimalValue()).isEqualByComparingTo("33120");
        assertThat(duration.path("p95Seconds").decimalValue()).isEqualByComparingTo("34560");
        assertThat(duration.path("meanCorrectionSeconds").decimalValue()).isEqualByComparingTo("10800");
        var stages = check("GET", "/reports/stage-performance" + range, auditor, null, 200);
        assertThat(stages.get(0).path("medianDecisionSeconds").decimalValue()).isEqualByComparingTo("10800");
        assertThat(stages.get(0).path("overdueTasks").asInt()).isEqualTo(1);
        assertThat(check("GET", "/reports/request-trends" + range, auditor, null, 200)
                .get(0).path("completedOnDayInCohort").asInt()).isEqualTo(3);
        check("GET", "/reports/sla-compliance" + range, auditor, null, 200);
        check("GET", "/reports/workflow-versions" + range + "&workflowVersion=" + version, auditor, null, 200);
        check("GET", "/reports/bottlenecks" + range + "&stage=" + stages.get(0).path("stageId").asString(),
                auditor, null, 200);
        check("GET", "/reports/notifications" + range, auditor, null, 200);
        verifyEvaluation(admin, auditor, requester, version);
    }

    private String operator(String adminPassword) {
        return check("POST", "/auth/login", null, json.writeValueAsString(java.util.Map.of(
                "email", "operator@example.invalid", "password", adminPassword)), 200).path("accessToken").asString();
    }

    private void verifyEvaluation(String admin, String auditor, String requester, UUID version) {
        var baselines = check("GET", "/evaluation/historical-baselines", auditor, null, 200);
        boolean historical = Boolean.getBoolean("flowforge.test.historical");
        assertThat(baselines.path("evidenceClass").asString())
                .isEqualTo(historical ? "HISTORICAL_OBSERVATION" : "SYNTHETIC_BENCHMARK");
        assertThat(baselines.path("sourceFile").asString())
                .isEqualTo(historical ? "reports/baseline_metrics.csv" : "fixtures/synthetic-baseline.csv");
        assertThat(baselines.path("datasets").valueStream().mapToLong(row -> row.path("cases").asLong()).sum())
                .isEqualTo(historical ? 32999 : 10);
        check("GET", "/evaluation/historical-baselines", requester, null, 403);
        String calculation = "/evaluation/cost-benefit/calculate";
        String hypothetical = """
                {"currency":"INR","scenario":"MODERATE","evidenceClass":"ASSUMPTION","monthlyRequests":1000,
                 "manualActiveMinutes":30,"automatedActiveMinutes":10,"hourlyEmployeeCost":341,
                 "monthlyOperatingCost":5000,"monthlyMaintenanceCost":0,"implementationCost":50000,"utilizationPercent":100}
                """;
        assertThat(check("POST", calculation, auditor, hypothetical, 200).path("firstYearRoiPercent").decimalValue())
                .isEqualByComparingTo("1140");
        check("POST", calculation, auditor, hypothetical.replace("Percent\":100", "Percent\":101"), 400);
        check("POST", calculation, auditor, hypothetical.replace("341", "341.001"), 400);
        check("POST", calculation, auditor, hypothetical.replace("INR", "USD"), 422);
        assertThat(check("POST", calculation, auditor, "{}", 200).path("status").asString()).isEqualTo("INCOMPLETE_INPUTS");

        String input = """
                {"experimentId":"REPORT-IT","scenarioId":"single","pairKey":"pair1","evidenceClass":"%s",
                 "workflowVersionId":"%s","requestType":"PURCHASE","approvalLevels":1,
                 "elapsedSeconds":%s,"activeHandlingMinutes":%s,"source":"Disposable software verification fixture"}
                """;
        String manual = input.formatted("CONTROLLED_MANUAL_EXPERIMENT", version, "3600", "30");
        String automated = input.formatted("CONTROLLED_FLOWFORGE_EXPERIMENT", version, "1800", "10");
        check("POST", "/evaluation/measurements", auditor, manual, 403);
        check("POST", "/evaluation/measurements", admin, manual, 201);
        check("POST", "/evaluation/measurements", admin, manual, 409);
        check("POST", "/evaluation/measurements", admin, automated, 201);
        check("POST", "/evaluation/measurements", admin,
                input.formatted("SYNTHETIC_BENCHMARK", version, "9999", "999"), 201);
        var result = check("GET", "/evaluation/comparison?experimentId=REPORT-IT", auditor, null, 200).get(0);
        assertThat(result.path("matchedPairs").asInt()).isEqualTo(1);
        assertThat(result.path("meanActiveDifferenceMinutes").decimalValue()).isEqualByComparingTo("20");
        assertThat(check("GET", "/evaluation/measurements?experimentId=REPORT-IT&evidenceClass=SYNTHETIC_BENCHMARK",
                auditor, null, 200).size()).isEqualTo(1);
    }

    private JsonNode timeline(String requestId, String token) {
        return check("GET", "/requests/" + requestId + "/timeline", token, null, 200);
    }

    private boolean hasEvent(String requestId, String token, String action) {
        return timeline(requestId, token).path("events").valueStream()
                .anyMatch(event -> action.equals(event.path("action").asString()));
    }

    private JsonNode decide(String task, String token, String action) {
        return check("POST", decisionPath(task), token, decision(action), newKey(), 200);
    }

    private static String decisionPath(String task) {
        return "/tasks/" + task + "/decisions";
    }

    private static String decision(String action) {
        return "{\"decision\":\"" + action + "\",\"comment\":\"Synthetic decision\"}";
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    static String draft(int version, int finance, int senior) {
        return """
                {"expectedDraftVersion":%d,"stages":[
                  {"sequence":1,"name":"Manager","assigneeRole":"MANAGER","slaHours":48,"when":{"operator":"ALWAYS"}},
                  {"sequence":2,"name":"Finance","assigneeRole":"FINANCE","slaHours":72,
                   "when":{"field":"amount","operator":"GTE","value":%d}},
                  {"sequence":3,"name":"Senior","assigneeRole":"SENIOR_MANAGEMENT",
                   "when":{"field":"amount","operator":"GT","value":%d}}
                ]}
                """.formatted(version, finance, senior);
    }

    static String expected(int version) {
        return "{\"expectedDraftVersion\":" + version + "}";
    }

    String login(String account) {
        return tokens.computeIfAbsent(account, name -> check("POST", "/auth/login", null, json.writeValueAsString(
                java.util.Map.of("email", account + "@example.invalid", "password", password)), 200)
                .path("accessToken").asString());
    }

    JsonNode check(String method, String path, String token, String body, int status) {
        return check(method, path, token, body, null, status);
    }

    JsonNode check(String method, String path, String token, String body, String key, int status) {
        var response = send(method, path, token, body, key).join();
        assertThat(response.statusCode()).as("%s %s [%s]", method, path,
                path.equals("/auth/login") ? "authentication" : response.body()).isEqualTo(status);
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }

    CompletableFuture<HttpResponse<String>> send(String method, String path, String token, String body, String key) {
        var builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(15));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (key != null) {
            builder.header("Idempotency-Key", key);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        return client.sendAsync(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Override
    public void close() {
        client.close();
    }
}
