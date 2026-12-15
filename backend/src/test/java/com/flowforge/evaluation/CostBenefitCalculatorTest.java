package com.flowforge.evaluation;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CostBenefitCalculatorTest {
    private final CostBenefitCalculator calculator = new CostBenefitCalculator();

    @Test
    void calculatesTheHypotheticalExampleWithoutIntermediateRounding() {
        var result = calculator.calculate(inputs("30", "10", "341", "5000", "0", "50000", "100"));
        assertThat(result.monthlyHoursRecovered()).isEqualByComparingTo("333.33");
        assertThat(result.grossMonthlyProductivityValue()).isEqualByComparingTo("113666.67");
        assertThat(result.netMonthlyProductivityValue()).isEqualByComparingTo("108666.67");
        assertThat(result.firstYearNetProductivityValue()).isEqualByComparingTo("1254000.00");
        assertThat(result.firstYearTotalCost()).isEqualByComparingTo("110000.00");
        assertThat(result.firstYearRoiPercent()).isEqualByComparingTo("1140.00");
        assertThat(result.paybackMonths()).isEqualByComparingTo("0.46");
    }

    @Test
    void reportsMissingInputsAsIncomplete() {
        var result = calculator.calculate(inputs(null, "10", "341", null, "0", "0", "100"));
        assertThat(result.missingInputs()).containsExactly("manualActiveMinutes", "monthlyOperatingCost");
        assertThat(result.firstYearRoiPercent()).isNull();
        assertThat(result.status()).isEqualTo(CostBenefitCalculator.ResultStatus.INCOMPLETE_INPUTS);
    }

    @Test
    void preservesNegativeCapacityAndUndefinedRatios() {
        var result = calculator.calculate(inputs("10", "30", "341", "0", "0", "0", "50"));
        assertThat(result.monthlyHoursRecovered()).isNegative();
        assertThat(result.netMonthlyProductivityValue()).isNegative();
        assertThat(result.roiStatus()).isEqualTo(CostBenefitCalculator.RoiStatus.UNDEFINED_ZERO_TOTAL_COST);
        assertThat(result.paybackStatus()).isEqualTo(CostBenefitCalculator.PaybackStatus.NOT_ACHIEVED);
        assertThat(result.paybackMonths()).isNull();
    }

    @Test
    void recognizesExactBreakEvenWithRepeatingHours() {
        var result = calculator.calculate(inputs("1", "0", "3.00", "50.00", "0", "0", "100"));
        assertThat(result.netMonthlyProductivityValue()).isZero();
        assertThat(result.paybackStatus()).isEqualTo(CostBenefitCalculator.PaybackStatus.NOT_ACHIEVED);
    }

    private static CostBenefitCalculator.Inputs inputs(String manual, String automated, String hourly, String operating,
                                                        String maintenance, String implementation, String utilization) {
        return new CostBenefitCalculator.Inputs("INR", CostBenefitCalculator.Scenario.MODERATE, EvidenceClass.ASSUMPTION,
                1000L, number(manual), number(automated), number(hourly), number(operating), number(maintenance),
                number(implementation), number(utilization));
    }

    private static BigDecimal number(String value) {
        return value == null ? null : new BigDecimal(value);
    }
}
