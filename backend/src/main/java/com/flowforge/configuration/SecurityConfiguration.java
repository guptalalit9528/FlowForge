package com.flowforge.configuration;

import java.io.IOException;
import java.net.URI;
import java.util.List;

import com.flowforge.audit.SecurityAudit;
import com.flowforge.auth.AuthProperties;
import com.flowforge.auth.CurrentActor;
import com.flowforge.auth.DatabaseJwtAuthentication;
import com.flowforge.common.web.ApiProblems;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class SecurityConfiguration {

    @Bean
    SecurityFilterChain milestoneSecurity(HttpSecurity http, ObjectMapper mapper,
            DatabaseJwtAuthentication jwtAuthentication, SecurityAudit audit, CorsConfigurationSource authCors,
            @Value("${springdoc.api-docs.enabled:false}") boolean documentationEnabled) throws Exception {
        // Browser cookie endpoints enforce a non-simple header and same-origin fetch metadata. Other routes use bearer auth.
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(authCors))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness",
                            "/actuator/health/readiness").permitAll();
                    if (documentationEnabled) {
                        auth.requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs/**",
                                "/v3/api-docs.yaml", "/swagger-ui.html", "/swagger-ui/**").permitAll();
                    }
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/refresh",
                            "/api/v1/auth/register", "/api/v1/auth/verify-email", "/api/v1/auth/resend-verification",
                            "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password",
                            "/api/v1/auth/browser/login", "/api/v1/auth/browser/refresh", "/api/v1/auth/browser/logout").permitAll();
                    auth.requestMatchers(HttpMethod.GET,"/api/v1/departments/options").hasAnyRole("IDENTITY_ADMIN","WORKFLOW_ADMIN","AUDITOR");
                    auth.requestMatchers("/api/v1/departments","/api/v1/departments/**").hasRole("IDENTITY_ADMIN");
                    auth.requestMatchers(HttpMethod.GET,"/api/v1/auth/policy","/api/v1/auth/registration/departments").permitAll();
                    auth.requestMatchers("/api/v1/auth/sessions","/api/v1/auth/sessions/*","/api/v1/auth/logout-all",
                            "/api/v1/users/me").authenticated();
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated();
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/auth/logout",
                            "/api/v1/auth/change-password").authenticated();
                    auth.requestMatchers("/api/v1/admin/readiness","/api/v1/admin/assignments","/api/v1/admin/assignments/**","/api/v1/admin/users", "/api/v1/admin/users/**").hasRole("IDENTITY_ADMIN");
                    auth.requestMatchers("/api/v1/workflows", "/api/v1/workflows/**").authenticated();
                    auth.requestMatchers("/api/v1/requests", "/api/v1/requests/**").authenticated();
                    auth.requestMatchers("/api/v1/tasks", "/api/v1/tasks/**").hasRole("APPROVER");
                    auth.requestMatchers("/api/v1/notifications", "/api/v1/notifications/**").authenticated();
                    auth.requestMatchers("/api/v1/admin/outbox/**").hasRole("IDENTITY_ADMIN");
                    auth.requestMatchers("/api/v1/reports/**", "/api/v1/evaluation/**").authenticated();
                    auth.anyRequest().denyAll();
                })
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt ->
                                jwt.jwtAuthenticationConverter(jwtAuthentication))
                        .authenticationEntryPoint((request, response, ex) -> unauthorized(mapper, request, response)))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, ex) -> unauthorized(mapper, request, response))
                        .accessDeniedHandler((request, response, ex) -> {
                            var actor = SecurityContextHolder.getContext().getAuthentication();
                            if (actor instanceof JwtAuthenticationToken jwt) {
                                var identified = CurrentActor.from(jwt.getToken());
                                try {
                                    audit.record("ACCESS_DENIED", identified.userId(), "AUTH_SESSION", identified.sessionId());
                                } catch (DataAccessException failure) {
                                    org.slf4j.LoggerFactory.getLogger(SecurityConfiguration.class)
                                            .warn("Unable to persist an access-denied audit event");
                                }
                            }
                            writeProblem(mapper, request, response, HttpStatus.FORBIDDEN,
                                    "ACCESS_DENIED", "Access to this resource is denied.");
                        }));
        return http.build();
    }

    @Bean
    CorsConfigurationSource authCors(AuthProperties properties) {
        List<String> origins = properties.allowedOrigins() == null ? List.of()
                : properties.allowedOrigins().stream().map(String::strip).filter(value -> !value.isEmpty()).toList();
        for (String origin : origins) {
            URI uri = URI.create(origin);
            if (uri.getHost() == null || !List.of("http", "https").contains(uri.getScheme())
                    || uri.getUserInfo() != null || !uri.getPath().isEmpty()
                    || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IllegalStateException("CORS entries must be exact HTTP(S) origins.");
            }
        }
        var configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        configuration.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE,
                "X-Correlation-ID", "Idempotency-Key"));
        configuration.setExposedHeaders(List.of("X-Correlation-ID", HttpHeaders.LOCATION));
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(600L);
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }

    private void unauthorized(ObjectMapper mapper, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        writeProblem(mapper, request, response, HttpStatus.UNAUTHORIZED,
                "AUTHENTICATION_REQUIRED", "Valid authentication is required.");
    }

    private void writeProblem(ObjectMapper mapper, HttpServletRequest request, HttpServletResponse response,
                              HttpStatus status, String code, String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), ApiProblems.create(status, code, detail, request));
    }
}
