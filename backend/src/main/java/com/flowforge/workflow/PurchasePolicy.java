package com.flowforge.workflow;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import com.flowforge.common.web.ApiFailure;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

public record PurchasePolicy(List<Stage> stages) {
    public enum Scope { ORGANIZATION_WIDE, SAME_DEPARTMENT, SPECIFIC_DEPARTMENT }

    public record Stage(int sequence, String name, String assigneeRole, Integer slaHours, Condition when,
                        Scope scope, java.util.UUID departmentId) {
        public Stage {
            if(scope==null) scope=Scope.ORGANIZATION_WIDE;
        }
        public Stage(int sequence,String name,String role,Integer hours,Condition when) {
            this(sequence,name,role,hours,when,Scope.ORGANIZATION_WIDE,null);
        }
    }

    public record Condition(String field, Operator operator, JsonNode value) {
        public boolean matches(BigDecimal amount) {
            if (operator == Operator.ALWAYS) {
                return true;
            }
            int comparison = amount.compareTo(value.decimalValue());
            return switch (operator) {
                case EQ -> comparison == 0;
                case NE -> comparison != 0;
                case GT -> comparison > 0;
                case GTE -> comparison >= 0;
                case LT -> comparison < 0;
                case LTE -> comparison <= 0;
                case ALWAYS -> true;
            };
        }
    }

    public enum Operator { ALWAYS, EQ, NE, GT, GTE, LT, LTE }

    private static final Set<String> APPROVAL_ROLES = Set.of("MANAGER", "FINANCE", "SENIOR_MANAGEMENT");
    private static final BigDecimal AMOUNT_LIMIT = new BigDecimal("100000000000000000");

    public void validate() {
        if (stages == null || stages.isEmpty() || stages.size() > 30) {
            throw invalid("A purchase policy requires between 1 and 30 sequential stages.");
        }
        for (int index = 0; index < stages.size(); index++) {
            Stage stage = stages.get(index);
            if (stage == null || stage.sequence() != index + 1 || stage.name() == null
                    || stage.name().isBlank() || stage.name().length() > 160
                    || stage.assigneeRole() == null || !APPROVAL_ROLES.contains(stage.assigneeRole())
                    || (stage.slaHours() != null && (stage.slaHours() < 1 || stage.slaHours() > 8760))) {
                throw invalid("Stage sequence, name, approval role or SLA is invalid.");
            }
            if ((stage.scope()==Scope.SPECIFIC_DEPARTMENT)!=(stage.departmentId()!=null))
                throw invalid("Choose a department only for a specific department stage.");
            validateCondition(stage.when());
        }
        Stage first = stages.getFirst();
        if (!"MANAGER".equals(first.assigneeRole()) || first.when().operator() != Operator.ALWAYS) {
            throw invalid("The first stage must require Manager approval for every purchase.");
        }
    }

    static BigDecimal readAmount(JsonNode value, String errorCode) {
        if (value == null || !value.isNumber()) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, errorCode, "Amount must be a JSON number.");
        }
        BigDecimal amount = value.decimalValue();
        if (amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(AMOUNT_LIMIT) >= 0) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, errorCode,
                    "Amount must be positive, below 100000000000000000, and have at most two decimal places.");
        }
        return amount;
    }

    private static void validateCondition(Condition condition) {
        if (condition == null || condition.operator() == null) {
            throw invalid("Every stage requires a supported condition.");
        }
        if (condition.operator() == Operator.ALWAYS) {
            if (condition.field() != null || (condition.value() != null && !condition.value().isNull())) {
                throw invalid("ALWAYS does not take a field or a value.");
            }
            return;
        }
        if (!"amount".equals(condition.field())) {
            throw invalid("Only the numeric purchase amount can be compared.");
        }
        readAmount(condition.value(), "INVALID_PURCHASE_POLICY");
    }

    static ApiFailure invalid(String detail) {
        return new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_PURCHASE_POLICY", detail);
    }
}
