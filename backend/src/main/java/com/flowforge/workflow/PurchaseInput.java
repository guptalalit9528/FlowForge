package com.flowforge.workflow;

import java.math.BigDecimal;

import com.flowforge.common.web.ApiFailure;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

public record PurchaseInput(BigDecimal amount, String currency, String purpose) {
    public record Payload(JsonNode amount, String currency, String purpose) {}

    public static PurchaseInput from(Payload payload) {
        if (payload == null || !validCurrencyAndPurpose(payload.currency(), payload.purpose())) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_PURCHASE_PAYLOAD",
                    "A purchase requires INR currency and a purpose of 1–500 characters.");
        }
        BigDecimal amount = PurchasePolicy.readAmount(payload.amount(), "INVALID_PURCHASE_PAYLOAD");
        return new PurchaseInput(amount.stripTrailingZeros(), payload.currency(), payload.purpose().strip());
    }

    private static boolean validCurrencyAndPurpose(String currency, String purpose) {
        return "INR".equals(currency) && purpose != null && !purpose.isBlank() && purpose.length() <= 500
                && purpose.indexOf('\0') < 0;
    }
}
