package com.flowforge.requests;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import com.flowforge.common.web.ApiFailure;
import com.flowforge.common.web.BusinessJson;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class IdempotentCommand {
    private final JdbcTemplate jdbc;
    private final BusinessJson json;

    IdempotentCommand(JdbcTemplate jdbc, BusinessJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // The command, its response and the key reservation share the caller's transaction.
    <T> T run(UUID actor, String operation, String key, Object input, int status, Class<T> responseType,
              Supplier<T> command, Function<T, UUID> reference) {
        if (key == null || !key.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Provide an Idempotency-Key of 1–128 letters, digits or . _ : - characters.");
        }
        String hash = json.hash(input);
        UUID id = UUID.randomUUID();
        int reserved = jdbc.update("""
                INSERT INTO flowforge.idempotency_record
                    (id, actor_id, operation, idempotency_key, request_hash, state, expires_at)
                VALUES (?, ?, ?, ?, ?, 'IN_PROGRESS', now() + interval '30 days')
                ON CONFLICT (actor_id, operation, idempotency_key) DO NOTHING
                """, id, actor, operation, key, hash);
        if (reserved == 0) {
            var row = jdbc.queryForMap("""
                    SELECT request_hash, result_json::text AS result
                    FROM flowforge.idempotency_record WHERE actor_id = ? AND operation = ? AND idempotency_key = ?
                    """, actor, operation, key);
            if (!Objects.equals(row.get("request_hash"), hash) || row.get("result") == null) {
                throw new ApiFailure(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                        "This key is already in use for a different command or has no replayable result.");
            }
            return json.decode((String) row.get("result"), responseType);
        }
        T result = command.get();
        jdbc.update("""
                UPDATE flowforge.idempotency_record SET state = 'COMPLETED', result_reference = ?,
                    result_status = ?, result_json = CAST(? AS jsonb) WHERE id = ?
                """, reference.apply(result), status, json.write(result), id);
        return result;
    }
}
