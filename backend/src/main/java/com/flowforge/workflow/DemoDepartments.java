package com.flowforge.workflow;

import com.flowforge.common.web.BusinessJson;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("demo")
class DemoDepartments implements ApplicationRunner {
    private final JdbcTemplate db;
    private final WorkflowService workflows;
    private final BusinessJson json;
    private final PasswordEncoder encoder;
    @Value("${FLOWFORGE_DEMO_PASSWORD:}") private String password;

    DemoDepartments(JdbcTemplate db, WorkflowService workflows, BusinessJson json,PasswordEncoder encoder) {
        this.db=db;
        this.workflows=workflows;
        this.json=json;
        this.encoder=encoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if(!Boolean.TRUE.equals(db.queryForObject("""
                SELECT current_database()='flowforge_demo' AND to_regclass('flowforge.department') IS NOT NULL
                """,Boolean.class))) return;
        db.execute("SELECT pg_advisory_xact_lock(3298426180)");
        String[] names={"Information Technology","Human Resources","Finance","Operations","Procurement",
                "Administration","Research and Development","Marketing","Sales","Customer Support"};
        for(int n=0;n<names.length;n++) {
            String code=String.format(java.util.Locale.ROOT,"DEPT-%03d",n+1);
            db.update("""
                    INSERT INTO flowforge.department(department_code,name,registration_allowed)
                    VALUES(?,?,true) ON CONFLICT DO NOTHING
                    """,code,names[n]);
            if(n<2 && !password.isBlank()) {
                String email=n==0?"z-it-manager@example.invalid":"z-hr-manager@example.invalid";
                if(!db.queryForList("SELECT id FROM flowforge.app_user WHERE email=?",email).isEmpty()) continue;
                UUID id=UUID.randomUUID();
                if(db.update("""
                        INSERT INTO flowforge.app_user(id,email,display_name,password_hash,department_id)
                        SELECT ?,?,?,?,id FROM flowforge.department WHERE department_code=? AND active
                        ON CONFLICT DO NOTHING
                        """,id,email,n==0?"IT manager":"HR manager",encoder.encode(password),code)==1)
                    db.update("""
                            INSERT INTO flowforge.user_role(user_id,role_id)
                            SELECT ?,id FROM flowforge.app_role WHERE code IN ('APPROVER','MANAGER')
                            """,id);
            }
        }
        if(!db.queryForList("SELECT id FROM flowforge.workflow_definition WHERE code='DEPT_PURCHASE'").isEmpty()) return;
        UUID actor=db.queryForObject("SELECT id FROM flowforge.app_user WHERE email='workflow-admin@example.invalid'",UUID.class);
        var def=workflows.create("DEPT_PURCHASE","Department purchase",actor);
        var policy=json.decode("""
                {"stages":[
                {"sequence":1,"name":"Department manager","assigneeRole":"MANAGER","slaHours":24,
                 "scope":"SAME_DEPARTMENT","when":{"operator":"ALWAYS"}},
                {"sequence":2,"name":"Finance review","assigneeRole":"FINANCE","slaHours":24,
                 "scope":"ORGANIZATION_WIDE","when":{"operator":"GTE","field":"amount","value":10000}},
                {"sequence":3,"name":"Senior management review","assigneeRole":"SENIOR_MANAGEMENT","slaHours":24,
                 "scope":"ORGANIZATION_WIDE","when":{"operator":"GT","field":"amount","value":50000}}]}
                """,PurchasePolicy.class);
        var draft=workflows.saveDraft(def.id(),def.draftVersion(),policy,true,actor);
        workflows.publish(def.id(),draft.draftVersion(),actor);
    }
}
