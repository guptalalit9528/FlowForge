package com.flowforge.identity;

import java.time.Duration;
import com.flowforge.common.web.ApiFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RegistrationTest {
    @ParameterizedTest
    @ValueSource(strings={"abc", "                ", "aaaaaaaaaaaaaaaa", "Password1234567",
            "abcdefghijklmnopqrstuvwxyabcdefghijklmnopqrstuvwxyabcdefghijklmnopqrstuvwxy"})
    void rejectsWeakOrOversizePasswords(String value) {
        assertThatThrownBy(() -> RegistrationService.validate(value,value)).isInstanceOf(ApiFailure.class);
    }

    @Test
    void confirmationAndUnicodeLength() {
        String pass = "a long unique phrase " + "漢".repeat(17);
        assertThatCode(() -> RegistrationService.validate(pass,pass)).doesNotThrowAnyException();
        assertThatThrownBy(() -> RegistrationService.validate(pass,pass+" ")).isInstanceOf(ApiFailure.class);
        assertThatThrownBy(() -> RegistrationService.validate(pass+"a",pass+"a")).isInstanceOf(ApiFailure.class);
    }

    @Test
    void defaultClosedRegistrationCannotCreateUsers() {
        var service = new RegistrationService(null,null,null,null,null,mock(AccountMail.class),
                false,true,true,"",Duration.ofHours(24),Duration.ofMinutes(20));
        assertThatThrownBy(() -> service.register(null)).isInstanceOf(ApiFailure.class)
                .hasMessage("Registration is closed.");
    }

    @Test
    void verificationRequiresDelivery() {
        assertThatThrownBy(() -> new RegistrationService(null,null,null,null,null,mock(AccountMail.class),
                true,false,true,"",Duration.ofHours(24),Duration.ofMinutes(20)))
                .isInstanceOf(IllegalStateException.class);
    }
}
