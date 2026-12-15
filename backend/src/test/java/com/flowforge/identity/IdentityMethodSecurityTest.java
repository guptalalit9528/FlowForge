package com.flowforge.identity;

import java.time.Clock;
import java.util.UUID;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.auth.AuthSessions;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@SpringJUnitConfig(IdentityMethodSecurityTest.Config.class)
class IdentityMethodSecurityTest {

    @Autowired
    private IdentityService service;

    @Test
    @WithMockUser(roles = {"WORKFLOW_ADMIN", "APPROVER"})
    void businessRolesCannotInvokeIdentityAdministrationDirectly() {
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    static class Config {
        @Bean
        IdentityService identityService() {
            return new IdentityService(mock(AppUserRepository.class), mock(AppRoleRepository.class),
                    mock(PasswordEncoder.class), mock(AuthSessions.class), mock(SecurityAudit.class),
                    mock(JdbcTemplate.class), mock(Validator.class), Clock.systemUTC());
        }
    }
}
