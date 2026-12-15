package com.flowforge.reporting;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import static com.flowforge.reporting.OperationalReports.View.*;

@RestController
@RequestMapping("/api/v1/reports")
@PreAuthorize("hasAnyRole('REQUESTER','APPROVER','WORKFLOW_ADMIN','AUDITOR')")
public class ReportingController {
    private final OperationalReports reports;

    ReportingController(OperationalReports reports) {
        this.reports = reports;
    }

    @GetMapping({"/summary", "/operations"})
    public Map<String, Object> summary(@Valid @ModelAttribute ReportFilter filter, Authentication actor) {
        return reports.run(SUMMARY, filter, actor).getFirst();
    }

    @GetMapping("/request-trends")
    public List<Map<String, Object>> trends(@Valid @ModelAttribute ReportFilter filter, Authentication actor) {
        return reports.run(TRENDS, filter, actor);
    }

    @GetMapping("/approval-duration")
    public Map<String, Object> duration(@Valid @ModelAttribute ReportFilter filter, Authentication actor) {
        return reports.run(DURATIONS, filter, actor).getFirst();
    }

    @GetMapping("/stage-performance")
    public List<Map<String, Object>> stages(@Valid @ModelAttribute ReportFilter filter, Authentication actor) {
        return reports.run(STAGES, filter, actor);
    }

    @GetMapping("/sla-compliance")
    public Map<String, Object> sla(@Valid @ModelAttribute ReportFilter filter, Authentication actor) {
        return reports.run(SLA_COMPLIANCE, filter, actor).getFirst();
    }

    @GetMapping("/workflow-versions")
    public List<Map<String, Object>> versions(@Valid @ModelAttribute ReportFilter filter, Authentication actor) {
        return reports.run(VERSIONS, filter, actor);
    }

    @GetMapping("/bottlenecks")
    public List<Map<String, Object>> bottlenecks(@Valid @ModelAttribute ReportFilter filter, Authentication actor) {
        return reports.run(BOTTLENECKS, filter, actor);
    }

    @GetMapping("/notifications")
    public List<Map<String, Object>> notifications(@Valid @ModelAttribute ReportFilter filter, Authentication actor) {
        return reports.run(NOTIFICATIONS, filter, actor);
    }
}
