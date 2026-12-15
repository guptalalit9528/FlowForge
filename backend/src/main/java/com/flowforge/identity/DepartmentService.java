package com.flowforge.identity;

import java.util.List;
import java.util.UUID;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import com.flowforge.audit.SecurityAudit;
import com.flowforge.auth.AuthSessions;
import com.flowforge.common.web.ApiFailure;
import jakarta.validation.constraints.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@PreAuthorize("hasRole('IDENTITY_ADMIN')")
public class DepartmentService {
    public record Option(UUID id, String code, String name) {}
    public record Department(UUID id, String code, String name, String description, boolean active,
            boolean registrationAllowed, long memberCount, OffsetDateTime createdAt, OffsetDateTime updatedAt, UUID createdBy) {}
    public record Input(@NotBlank @Pattern(regexp="[A-Z][A-Z0-9_-]{1,31}") String code,
            @NotBlank @Size(max=120) String name, @Size(max=500) String description, boolean registrationAllowed) {}
    public record Member(UUID id,String displayName,String email,boolean enabled) {}
    private static final String BASE="""
        SELECT d.*, (SELECT count(*) FROM flowforge.app_user u WHERE u.department_id=d.id) AS members
        FROM flowforge.department d
        """;
    private final JdbcTemplate db;
    private final SecurityAudit audit;
    private final AuthSessions sessions;
    DepartmentService(JdbcTemplate db, SecurityAudit audit, AuthSessions sessions) {
        this.db=db;
        this.audit=audit;
        this.sessions=sessions;
    }

    static Option option(ResultSet rs,String prefix) throws SQLException {
        UUID id=rs.getObject(prefix+"_id",UUID.class);
        return id==null ? null : new Option(id,rs.getString(prefix+"_code"),rs.getString(prefix+"_name"));
    }

    private Department row(ResultSet rs,int n) throws SQLException {
        return new Department(rs.getObject("id",UUID.class),rs.getString("department_code"),rs.getString("name"),
                rs.getString("description"),rs.getBoolean("active"),rs.getBoolean("registration_allowed"),
                rs.getLong("members"),rs.getObject("created_at",OffsetDateTime.class),
                rs.getObject("updated_at",OffsetDateTime.class),rs.getObject("created_by",UUID.class));
    }

    @PreAuthorize("hasAnyRole('IDENTITY_ADMIN','WORKFLOW_ADMIN','AUDITOR')")
    public List<Option> options(boolean activeOnly) {
        return choices(db,activeOnly,false);
    }

    static List<Option> choices(JdbcTemplate db,boolean activeOnly,boolean registration) {
        return db.query("""
                SELECT id,department_code,name FROM flowforge.department
                WHERE (NOT ? OR active) AND (NOT ? OR registration_allowed) ORDER BY department_code
                """,(rs,n)->new Option(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3)),activeOnly,registration);
    }

    public List<Department> list(String q,int page,int size) {
        return db.query(BASE+"""
                WHERE strpos(lower(d.name||' '||d.department_code),lower(?))>0
                ORDER BY department_code LIMIT ? OFFSET ?
                """,this::row,q.strip(),size,(long)page*size);
    }

    public Department get(UUID id) {
        return db.query(BASE+" WHERE d.id=?",this::row,id).stream().findFirst().orElseThrow(DepartmentService::missing);
    }

    public List<Member> members(UUID id,int page,int size) {
        get(id);
        return db.query("""
                SELECT id,display_name,email,enabled FROM flowforge.app_user
                WHERE department_id=? ORDER BY email LIMIT ? OFFSET ?
                """,(rs,n)->new Member(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getBoolean(4)),
                id,size,(long)page*size);
    }

    @Transactional
    public Department save(UUID id,Input in,UUID actor) {
        boolean create=id==null;
        try {
            if(create) {
                id=UUID.randomUUID();
                db.update("""
                        INSERT INTO flowforge.department(id,department_code,name,description,registration_allowed,created_by)
                        VALUES(?,?,?,?,?,?)
                        """,id,in.code(),in.name().strip(),in.description(),in.registrationAllowed(),actor);
            } else {
                if(!get(id).code().equals(in.code())) throw conflict("Department codes are permanent.");
                db.update("""
                        UPDATE flowforge.department SET name=?,description=?,registration_allowed=?,updated_at=clock_timestamp()
                        WHERE id=?
                        """,in.name().strip(),in.description(),in.registrationAllowed(),id);
            }
        } catch(DuplicateKeyException duplicate) { throw conflict("The department name or code is already in use."); }
        audit.record(create?"DEPARTMENT_CREATED":"DEPARTMENT_UPDATED",actor,"DEPARTMENT",id);
        return get(id);
    }

    @Transactional
    public Department status(UUID id,boolean active,UUID actor) {
        if(db.update("UPDATE flowforge.department SET active=?,updated_at=clock_timestamp() WHERE id=?",active,id)!=1)
            throw missing();
        db.update("""
                UPDATE flowforge.auth_session SET revoked_at=clock_timestamp() WHERE revoked_at IS NULL
                AND user_id IN (SELECT id FROM flowforge.app_user WHERE department_id=?)
                """,id);
        audit.record(active?"DEPARTMENT_ACTIVATED":"DEPARTMENT_DEACTIVATED",actor,"DEPARTMENT",id);
        return get(id);
    }

    static void requireActive(JdbcTemplate db,UUID id,boolean registration) {
        if(id==null || db.queryForList("""
                SELECT id FROM flowforge.department WHERE id=? AND active AND (NOT ? OR registration_allowed) FOR SHARE
                """,id,registration).isEmpty())
            throw new ApiFailure(HttpStatus.BAD_REQUEST,"INVALID_DEPARTMENT","Choose an active, eligible department.");
    }

    @Transactional
    public void assign(UUID user,UUID department,UUID actor) {
        var found=db.queryForList("""
                SELECT department_id,registration_state FROM flowforge.app_user WHERE id=? FOR UPDATE
                """,user);
        if(found.isEmpty()) throw new ApiFailure(HttpStatus.NOT_FOUND,"USER_NOT_FOUND","User not found.");
        var account=found.getFirst();
        String state=(String)account.get("registration_state");
        if(state.equals("REJECTED")) throw conflict("This registration was rejected.");
        boolean pending=!state.equals("APPROVED");
        requireActive(db,department,pending);
        if(pending) {
            db.update("UPDATE flowforge.app_user SET requested_department_id=?,version=version+1 WHERE id=?",department,user);
        } else {
            if(department.equals(account.get("department_id"))) return;
            db.update("""
                    UPDATE flowforge.app_user SET department_id=?,requested_department_id=NULL,version=version+1 WHERE id=?
                    """,department,user);
            sessions.revokeAll(user,Instant.now());
        }
        db.update("""
                INSERT INTO flowforge.audit_event(actor_id,entity_type,entity_id,action,correlation_id,payload_json)
                VALUES(?,'USER',?,?,?,jsonb_build_object('from',CAST(? AS uuid),'to',CAST(? AS uuid)))
                """,actor,user,pending?"DEPARTMENT_REQUEST_UPDATED":"DEPARTMENT_ASSIGNED",UUID.randomUUID().toString(),
                account.get("department_id"),department);
    }

    private static ApiFailure conflict(String message) {
        return new ApiFailure(HttpStatus.CONFLICT,"DEPARTMENT_CONFLICT",message);
    }
    private static ApiFailure missing() {
        return new ApiFailure(HttpStatus.NOT_FOUND,"DEPARTMENT_NOT_FOUND","Department not found.");
    }
}
