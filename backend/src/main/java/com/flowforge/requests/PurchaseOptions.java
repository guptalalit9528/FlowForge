package com.flowforge.requests;

import java.util.List;
import java.util.UUID;

import com.flowforge.common.web.ApiFailure;
import com.flowforge.workflow.PurchaseInput;
import com.flowforge.workflow.PurchaseRouting;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PurchaseOptions {
    public record Choice(String code, String name, boolean departmentRequired, int version) {}
    public record Step(String name, String role, String scope, Integer slaSeconds, boolean available) {}
    public record Preview(UUID versionId, List<Step> stages) {}

    private final JdbcTemplate db;
    private final PurchaseRouting routing;
    private final ApprovalTaskRepository tasks;

    PurchaseOptions(JdbcTemplate db, PurchaseRouting routing, ApprovalTaskRepository tasks) {
        this.db=db;
        this.routing=routing;
        this.tasks=tasks;
    }

    @Transactional(readOnly=true)
    public List<Choice> list(UUID actor) {
        return db.query("""
            SELECT w.code,w.name,v.version_number,v.needs_department
            FROM flowforge.workflow_definition w
            JOIN LATERAL (
                SELECT version_number,EXISTS (
                    SELECT 1 FROM jsonb_array_elements(policy_json->'stages') st
                    WHERE st->>'scope'='SAME_DEPARTMENT' AND st->'when'->>'operator'='ALWAYS'
                ) needs_department
                FROM flowforge.workflow_version WHERE workflow_definition_id=w.id
                AND published_at IS NOT NULL ORDER BY version_number DESC LIMIT 1
            ) v ON true
            JOIN flowforge.app_user u ON u.id=? AND u.enabled
            LEFT JOIN flowforge.department d ON d.id=u.department_id
            WHERE w.status='ACTIVE' AND (d.active OR (u.department_id IS NULL AND NOT v.needs_department))
            ORDER BY w.name,w.code
            """,(rs,n)->new Choice(rs.getString(1),rs.getString(2),rs.getBoolean(4),rs.getInt(3)),actor);
    }

    UUID resolve(UUID actor,String code,UUID expected) {
        UUID version=routing.activeVersion(code);
        if(expected!=null && !version.equals(expected))
            throw new ApiFailure(HttpStatus.CONFLICT,"PREVIEW_CHANGED","The approval policy changed. Review the refreshed route and confirm again.");
        if(list(actor).stream().noneMatch(c->c.code().equals(code)))
            throw new ApiFailure(HttpStatus.CONFLICT,"TYPE_UNAVAILABLE","This request type is unavailable for your membership.");
        return version;
    }

    @Transactional
    public Preview preview(UUID actor,String code,PurchaseInput input,UUID correction) {
        UUID version;
        UUID department;
        if(correction==null) {
            version=resolve(actor,code,null);
            department=db.queryForObject("SELECT department_id FROM flowforge.app_user WHERE id=?", UUID.class,actor);
        } else {
            var original=db.queryForList("""
                SELECT q.workflow_version_id,p.department_id FROM flowforge.approval_request q
                LEFT JOIN flowforge.purchase_department p ON p.request_id=q.id
                WHERE q.id=? AND q.requester_id=? AND q.status='RETURNED_FOR_CORRECTION'
                """,correction,actor).stream().findFirst().orElseThrow(PurchaseService::notFound);
            version=(UUID)original.get("workflow_version_id");
            department=(UUID)original.get("department_id");
        }
        var stages=routing.evaluate(version,input).stages().stream().map(stage->{
            UUID target=switch(stage.scope()){
                case SAME_DEPARTMENT -> department;
                case SPECIFIC_DEPARTMENT -> stage.departmentId();
                case ORGANIZATION_WIDE -> null;
            };
            boolean available=(target!=null || stage.scope()==com.flowforge.workflow.PurchasePolicy.Scope.ORGANIZATION_WIDE)
                    && tasks.candidate(actor,stage.roleId(),stage.assignmentUserId(),target,false).isPresent();
            return new Step(stage.name(),stage.role(),stage.scope().name(),stage.slaSeconds(),available);
        }).toList();
        return new Preview(version,stages);
    }
}
