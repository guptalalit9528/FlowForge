package com.flowforge.requests;

import java.util.*;
import com.flowforge.identity.RegistrationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/readiness")
@PreAuthorize("hasRole('IDENTITY_ADMIN')")
public class ReadinessController {
    private final JdbcTemplate db;
    private final RegistrationService registration;
    ReadinessController(JdbcTemplate db,RegistrationService registration) {
        this.db=db;
        this.registration=registration;
    }

    record Department(UUID id,String name,boolean active,boolean listed,int members,int pending,int managers,
                      List<String> available,List<String> gaps) {}
    record Workflow(UUID id,String name,String status,List<String> gaps) {}
    record Result(List<Department> departments,List<Workflow> workflows,int unassigned,int blocked,int pending,
                  int incompleteApprovers,boolean intakeOpen) {}
    private record Eligible(UUID id,UUID department,String role) {}
    private record Stage(UUID workflow,String name,String status,String stage,String role,String scope,UUID target,UUID fixed) {
        boolean supported(List<Eligible> pool,UUID department) {
            UUID required="SAME_DEPARTMENT".equals(scope)?department:target;
            return pool.stream().anyMatch(u->u.role.equals(role) && (fixed==null || fixed.equals(u.id))
                    && (required==null || required.equals(u.department)));
        }
    }

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Result read() {
        boolean open=registration.intakeOpen();
        var pool=db.query("""
            SELECT u.id,u.department_id,r.code FROM flowforge.app_user u
            JOIN flowforge.user_role ur ON ur.user_id=u.id
            JOIN flowforge.app_role r ON r.id=ur.role_id
            LEFT JOIN flowforge.department d ON d.id=u.department_id
            WHERE u.enabled AND (d.active OR u.department_id IS NULL) AND EXISTS (
                SELECT 1 FROM flowforge.user_role a JOIN flowforge.app_role ar ON ar.id=a.role_id
                WHERE a.user_id=u.id AND ar.code='APPROVER')
            """,(rs,n)->new Eligible(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3)));
        var groups=new LinkedHashMap<UUID,List<Stage>>();
        var stages=db.query("""
            SELECT w.id,w.name,w.status,s.name,r.code,
                coalesce(v.policy_json->'stages'->(s.sequence_no::int-1)->>'scope','ORGANIZATION_WIDE'),
                (v.policy_json->'stages'->(s.sequence_no::int-1)->>'departmentId')::uuid,s.assignment_user_id
            FROM flowforge.workflow_definition w
            LEFT JOIN LATERAL (SELECT id,policy_json FROM flowforge.workflow_version WHERE workflow_definition_id=w.id
                AND published_at IS NOT NULL ORDER BY version_number DESC LIMIT 1) v ON true
            LEFT JOIN flowforge.workflow_stage s ON s.workflow_version_id=v.id
            LEFT JOIN flowforge.app_role r ON r.id=s.assignment_role_id
            WHERE w.status<>'RETIRED' ORDER BY w.name,s.sequence_no
            """,(rs,n)->new Stage(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getString(6),rs.getObject(7,UUID.class),rs.getObject(8,UUID.class)));
        for(var s:stages) groups.computeIfAbsent(s.workflow,k->new ArrayList<>()).add(s);
        var workflows=new ArrayList<Workflow>();
        for(var group:groups.values()) {
            var w=group.getFirst();
            var gaps=new ArrayList<String>();
            if(w.stage==null) gaps.add("No published version");
            else {
                for(String role:List.of("FINANCE","SENIOR_MANAGEMENT"))
                    if(group.stream().noneMatch(s->role.equals(s.role)))
                        gaps.add("No "+role.toLowerCase(Locale.ROOT).replace('_',' ')+" stage configured");
                for(var s:group) if(!s.scope.equals("SAME_DEPARTMENT") && !s.supported(pool,null))
                    gaps.add(s.stage+" has no eligible approver");
            }
            workflows.add(new Workflow(w.workflow,w.name,w.status,gaps));
        }
        var departments=db.query("""
            SELECT d.id,d.name,d.active,d.registration_allowed,
            (SELECT count(*) FROM flowforge.app_user u WHERE u.enabled AND u.department_id=d.id),
            (SELECT count(*) FROM flowforge.app_user u WHERE u.requested_department_id=d.id AND u.registration_state IN ('VERIFY','PENDING'))
            FROM flowforge.department d ORDER BY d.department_code
            """,(rs,n)->{
                UUID id=rs.getObject(1,UUID.class);
                boolean active=rs.getBoolean(3);
                int managers=(int)pool.stream().filter(u->id.equals(u.department)&&u.role.equals("MANAGER")).count();
                var gaps=new ArrayList<String>();
                var available=new ArrayList<String>();
                if(active) for(var group:groups.values()){
                    var w=group.getFirst();
                    if(w.stage==null || !"ACTIVE".equals(w.status)) continue;
                    var missing=group.stream().filter(s->!s.supported(pool,id)).toList();
                    if(missing.isEmpty()) available.add(w.name);
                    for(var s:missing) gaps.add(w.name+" / "+s.stage);
                }
                return new Department(id,rs.getString(2),active,active && open && rs.getBoolean(4),
                        rs.getInt(5),rs.getInt(6),managers,available,gaps);
            });
        return new Result(departments,workflows,
            count("SELECT count(*) FROM flowforge.app_user WHERE department_id IS NULL"),
            count("SELECT count(*) "+AssignmentRecovery.BLOCKED),
            count("SELECT count(*) FROM flowforge.app_user WHERE registration_state='PENDING'"),
            count("""
                SELECT count(DISTINCT u.id) FROM flowforge.app_user u
                JOIN flowforge.user_role ur ON ur.user_id=u.id JOIN flowforge.app_role r ON r.id=ur.role_id
                LEFT JOIN flowforge.department d ON d.id=u.department_id
                WHERE r.code IN ('MANAGER','FINANCE','SENIOR_MANAGEMENT') AND
                (NOT u.enabled OR NOT d.active OR NOT EXISTS (SELECT 1 FROM flowforge.user_role a
                JOIN flowforge.app_role ar ON ar.id=a.role_id WHERE a.user_id=u.id AND ar.code='APPROVER'))
                """),open);
    }
    private int count(String sql) { return db.queryForObject(sql,Integer.class); }
}
