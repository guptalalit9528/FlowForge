package com.flowforge.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
class IdentityInitialization {

    @Bean
    ApplicationRunner initialIdentityAdministrator(IdentityService identity,
            @Value("${FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL:}") String email,
            @Value("${FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD:}") String password) {
        return args -> identity.bootstrapAdministrator(email, password);
    }

    @Bean
    @Profile("demo")
    ApplicationRunner syntheticCredentials(IdentityService identity,
            @Value("${FLOWFORGE_DEMO_PASSWORD:}") String password) {
        return args -> identity.initializeDemoPasswords(password);
    }
}
