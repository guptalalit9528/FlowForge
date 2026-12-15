package com.flowforge.workflow;

import java.math.BigDecimal;
import java.util.List;

import com.flowforge.common.web.ApiFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PurchasePolicyTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void publishedLegacyStageRemainsOrganizationWide() {
        var stage=json.readValue("""
                {"sequence":1,"name":"Review","assigneeRole":"MANAGER","when":{"operator":"ALWAYS"}}
                """,PurchasePolicy.Stage.class);
        assertThat(stage.scope()).isEqualTo(PurchasePolicy.Scope.ORGANIZATION_WIDE);
    }

    @Test
    void onlySpecificScopeAcceptsDepartmentId() {
        var when=new PurchasePolicy.Condition(null,PurchasePolicy.Operator.ALWAYS,null);
        for(var scope:PurchasePolicy.Scope.values()) {
            boolean specific=scope==PurchasePolicy.Scope.SPECIFIC_DEPARTMENT;
            var target=java.util.UUID.randomUUID();
            var invalid=new PurchasePolicy.Stage(1,"Manager","MANAGER",12,when,scope,specific?null:target);
            assertThatThrownBy(()->new PurchasePolicy(List.of(invalid)).validate()).isInstanceOf(ApiFailure.class);
            new PurchasePolicy(List.of(new PurchasePolicy.Stage(1,"Manager","MANAGER",12,when,scope,specific?target:null))).validate();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "EQ,10.00,true", "EQ,9.99,false", "NE,10,false", "NE,9.99,true", "GT,10,false",
            "GT,10.01,true", "GTE,10,true", "LT,10,false", "LT,9.99,true", "LTE,10,true"
    })
    void evaluatesExactDecimalConditions(PurchasePolicy.Operator operator, String amount, boolean matches) {
        var condition = new PurchasePolicy.Condition("amount", operator, json.readTree("10"));
        assertThat(condition.matches(new BigDecimal(amount))).isEqualTo(matches);
    }

    @Test
    void rejectsUnknownOperatorAndUnsupportedValue() {
        assertThatThrownBy(() -> json.readValue("""
                {"field":"amount","operator":"EXECUTE","value":10}
                """, PurchasePolicy.Condition.class)).isInstanceOf(tools.jackson.core.JacksonException.class);
        var manager = new PurchasePolicy.Stage(1, "Manager", "MANAGER", null,
                new PurchasePolicy.Condition(null, PurchasePolicy.Operator.ALWAYS, null));
        var invalid = new PurchasePolicy.Stage(2, "Finance", "FINANCE", null,
                new PurchasePolicy.Condition("amount", PurchasePolicy.Operator.GTE, json.readTree("\"10000\"")));
        assertThatThrownBy(() -> new PurchasePolicy(List.of(manager, invalid)).validate())
                .isInstanceOf(ApiFailure.class);
    }
}
