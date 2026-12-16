package com.flowforge.evaluation;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component
class HistoricalBaseline {
    record Dataset(String dataset, long cases, long events, BigDecimal medianElapsedDays, BigDecimal p90ElapsedDays,
                   BigDecimal p95ElapsedDays, BigDecimal meanElapsedDays, long variants, long repeatActivityCases,
                   int resourceCount) {}

    record Report(EvidenceClass evidenceClass, String sourceFile, String definition, List<String> limitations,
                  List<Dataset> datasets) {}

    private final Resource baseline;

    HistoricalBaseline(@Value("${flowforge.evaluation.baseline:classpath:research/baseline_metrics.csv}") Resource baseline) {
        this.baseline = baseline;
    }

    Report read() {
        List<Dataset> rows = new ArrayList<>();
        boolean synthetic;
        try (var reader = new BufferedReader(new InputStreamReader(baseline.getInputStream(), StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            synthetic = header != null && header.startsWith("synthetic_dataset,");
            reader.lines().filter(line -> !line.isBlank()).forEach(line -> {
                String[] value = line.split(",", -1);
                rows.add(new Dataset(value[0], Long.parseLong(value[1]), Long.parseLong(value[2]),
                        new BigDecimal(value[3]), new BigDecimal(value[4]), new BigDecimal(value[5]),
                        new BigDecimal(value[6]), Long.parseLong(value[7]), Long.parseLong(value[8]),
                        Integer.parseInt(value[9])));
            });
        } catch (IOException ex) {
            throw new UncheckedIOException("Historical baseline unavailable.", ex);
        }
        if (synthetic) {
            return new Report(EvidenceClass.SYNTHETIC_BENCHMARK, "fixtures/synthetic-baseline.csv",
                    "Synthetic test data for checking the reporting interface.",
                    List.of("These invented values provide no historical or performance evidence."), List.copyOf(rows));
        }
        return new Report(EvidenceClass.HISTORICAL_OBSERVATION, "reports/baseline_metrics.csv",
                "Calendar days from the first recorded event to the last recorded event in each case.",
                List.of("BPI Challenge 2020 travel, payment and reimbursement processes.",
                        "These elapsed spans do not measure active labor or establish a FlowForge purchase baseline."),
                List.copyOf(rows));
    }
}
