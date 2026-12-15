package com.flowforge.evaluation;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.flowforge.auth.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/evaluation")
@PreAuthorize("hasAnyRole('WORKFLOW_ADMIN','AUDITOR')")
public class EvaluationController {
    private final CostBenefitCalculator calculator;
    private final HistoricalBaseline baseline;
    private final ExperimentMeasurements experiments;

    EvaluationController(CostBenefitCalculator calculator, HistoricalBaseline baseline,
                         ExperimentMeasurements experiments) {
        this.calculator = calculator;
        this.baseline = baseline;
        this.experiments = experiments;
    }

    @PostMapping("/cost-benefit/calculate")
    public CostBenefitCalculator.Result calculate(@Valid @RequestBody CostBenefitCalculator.Inputs input) {
        return calculator.calculate(input);
    }

    @GetMapping("/historical-baselines")
    public HistoricalBaseline.Report historical() {
        return baseline.read();
    }

    @PostMapping("/measurements")
    @PreAuthorize("hasRole('WORKFLOW_ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, UUID> record(@Valid @RequestBody ExperimentMeasurements.Input input,
                                    JwtAuthenticationToken actor) {
        return Map.of("measurementId", experiments.record(input, CurrentActor.from(actor.getToken()).userId()));
    }

    @GetMapping("/measurements")
    public List<Map<String, Object>> list(@RequestParam @Pattern(regexp = "[A-Za-z0-9._-]{1,80}") String experimentId,
            @RequestParam(required = false) EvidenceClass evidenceClass,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return experiments.list(experimentId, evidenceClass, size, (long) page * size);
    }

    @GetMapping("/comparison")
    public List<Map<String, Object>> comparison(
            @RequestParam @Pattern(regexp = "[A-Za-z0-9._-]{1,80}") String experimentId) {
        return experiments.compare(experimentId);
    }
}
