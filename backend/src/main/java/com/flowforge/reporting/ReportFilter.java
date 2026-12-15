package com.flowforge.reporting;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.flowforge.common.web.ApiFailure;
import com.flowforge.requests.PurchaseViews.Status;
import jakarta.validation.constraints.Pattern;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;

public record ReportFilter(
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
        @Pattern(regexp = "[A-Z][A-Z0-9_]{0,63}") String workflow,
        UUID workflowVersion, Status status, UUID stage, UUID departmentId) {

    ReportFilter resolve(Clock clock) {
        LocalDate end = endDate == null ? LocalDate.now(clock.withZone(ZoneOffset.UTC)).plusDays(1) : endDate;
        LocalDate start = startDate == null ? end.minusDays(30) : startDate;
        long days = ChronoUnit.DAYS.between(start, end);
        if (days < 1 || days > 366 || start.getYear() < 1900 || end.getYear() > 9999) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_REPORT_RANGE",
                    "Choose an inclusive start and exclusive end spanning 1 to 366 UTC days.");
        }
        return new ReportFilter(start, end, workflow, workflowVersion, status, stage, departmentId);
    }
}
