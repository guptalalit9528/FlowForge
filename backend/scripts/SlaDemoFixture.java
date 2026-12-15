import java.sql.DriverManager;
import java.util.UUID;

class SlaDemoFixture {
    public static void main(String[] args) throws Exception {
        String url = System.getenv("FLOWFORGE_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/flowforge_demo")) {
            throw new IllegalArgumentException("Use the dedicated synthetic database on loopback.");
        }
        try (var connection = DriverManager.getConnection(url, System.getenv("FLOWFORGE_FIXTURE_USER"),
                System.getenv("FLOWFORGE_FIXTURE_PASSWORD"));
             var statement = connection.prepareStatement("""
                 UPDATE flowforge.approval_task t
                 SET created_at = clock_timestamp() - interval '50 hours',
                     activated_at = clock_timestamp() - interval '49 hours',
                     due_at = clock_timestamp() - interval '48 hours'
                 FROM flowforge.approval_request q
                 JOIN flowforge.workflow_version v ON v.id = q.workflow_version_id
                 JOIN flowforge.workflow_definition d ON d.id = v.workflow_definition_id
                 WHERE t.request_id = q.id AND t.status = 'OPEN' AND d.code LIKE 'SLA_DEMO_%' AND t.id = ?
                 """)) {
            statement.setObject(1, UUID.fromString(args[0]));
            if (statement.executeUpdate() != 1) {
                throw new IllegalStateException("No active synthetic task was aged.");
            }
        }
    }
}
