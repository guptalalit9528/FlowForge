package com.flowforge.evaluation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import com.flowforge.common.web.ApiFailure;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class CostBenefitCalculator {
    public enum Scenario { CONSERVATIVE, MODERATE, OPTIMISTIC }
    public enum ResultStatus { CALCULATED, INCOMPLETE_INPUTS }
    public enum RoiStatus { CALCULATED, UNDEFINED_ZERO_TOTAL_COST, NOT_CALCULATED }
    public enum PaybackStatus { ESTIMATED, NOT_ACHIEVED, NOT_CALCULATED }

    public record Inputs(
            String currency, Scenario scenario, EvidenceClass evidenceClass,
            @Min(0) @Max(1_000_000_000L) Long monthlyRequests,
            @DecimalMin("0") @Digits(integer = 8, fraction = 6) BigDecimal manualActiveMinutes,
            @DecimalMin("0") @Digits(integer = 8, fraction = 6) BigDecimal automatedActiveMinutes,
            @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal hourlyEmployeeCost,
            @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal monthlyOperatingCost,
            @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal monthlyMaintenanceCost,
            @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal implementationCost,
            @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal utilizationPercent) {}

    public record Result(ResultStatus status, Inputs inputs, EvidenceClass evidenceClass, List<String> missingInputs,
                         List<String> limitations, BigDecimal monthlyHoursRecovered,
                         BigDecimal grossMonthlyProductivityValue, BigDecimal netMonthlyProductivityValue,
                         BigDecimal firstYearNetProductivityValue, BigDecimal firstYearTotalCost,
                         BigDecimal firstYearRoiPercent, RoiStatus roiStatus, BigDecimal paybackMonths,
                         PaybackStatus paybackStatus) {}

    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal SCALE = SIXTY.multiply(HUNDRED);
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final List<String> LIMITATIONS = List.of(
            "Results estimate productivity value from the inputs supplied by the caller.",
            "Actual cash savings require separately verified reductions in expenditure.",
            "Active handling time requires direct measurement. Calendar elapsed time does not establish labor effort.");

    public Result calculate(Inputs input) {
        EvidenceClass classification = input.evidenceClass() == null ? EvidenceClass.ASSUMPTION : input.evidenceClass();
        if (input.currency() != null && !"INR".equals(input.currency())) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, "UNSUPPORTED_CURRENCY", "Choose INR.");
        }
        if (classification == EvidenceClass.HISTORICAL_OBSERVATION) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_FINANCIAL_EVIDENCE",
                    "Supply active handling observations or explicit assumptions for this model.");
        }
        List<String> missing = new ArrayList<>();
        required(missing, "currency", input.currency());
        required(missing, "monthlyRequests", input.monthlyRequests());
        required(missing, "manualActiveMinutes", input.manualActiveMinutes());
        required(missing, "automatedActiveMinutes", input.automatedActiveMinutes());
        required(missing, "hourlyEmployeeCost", input.hourlyEmployeeCost());
        required(missing, "monthlyOperatingCost", input.monthlyOperatingCost());
        required(missing, "monthlyMaintenanceCost", input.monthlyMaintenanceCost());
        required(missing, "implementationCost", input.implementationCost());
        required(missing, "utilizationPercent", input.utilizationPercent());
        if (!missing.isEmpty()) {
            return new Result(ResultStatus.INCOMPLETE_INPUTS, input, classification, List.copyOf(missing), LIMITATIONS,
                    null, null, null, null, null, null, RoiStatus.NOT_CALCULATED, null, PaybackStatus.NOT_CALCULATED);
        }
        BigDecimal minutes = input.manualActiveMinutes().subtract(input.automatedActiveMinutes())
                .multiply(BigDecimal.valueOf(input.monthlyRequests()));
        // Keep the exact rational numerator through all downstream computations.
        BigDecimal gross = minutes.multiply(input.hourlyEmployeeCost()).multiply(input.utilizationPercent());
        BigDecimal monthlyCost = input.monthlyOperatingCost().add(input.monthlyMaintenanceCost());
        BigDecimal net = gross.subtract(monthlyCost.multiply(SCALE));
        BigDecimal yearNet = net.multiply(TWELVE).subtract(input.implementationCost().multiply(SCALE));
        BigDecimal yearCost = monthlyCost.multiply(TWELVE).add(input.implementationCost());
        boolean definedRoi = yearCost.signum() != 0;
        boolean positiveNet = net.signum() > 0;
        return new Result(ResultStatus.CALCULATED, input, classification, List.of(), LIMITATIONS,
                display(minutes, SIXTY), display(gross, SCALE), display(net, SCALE), display(yearNet, SCALE),
                yearCost.setScale(2, RoundingMode.HALF_UP),
                definedRoi ? display(yearNet.multiply(HUNDRED), yearCost.multiply(SCALE)) : null,
                definedRoi ? RoiStatus.CALCULATED : RoiStatus.UNDEFINED_ZERO_TOTAL_COST,
                positiveNet ? display(input.implementationCost().multiply(SCALE), net) : null,
                positiveNet ? PaybackStatus.ESTIMATED : PaybackStatus.NOT_ACHIEVED);
    }

    private static BigDecimal display(BigDecimal numerator, BigDecimal denominator) {
        return numerator.divide(denominator, 2, RoundingMode.HALF_UP);
    }

    private static void required(List<String> missing, String name, Object value) {
        if (value == null) {
            missing.add(name);
        }
    }
}
