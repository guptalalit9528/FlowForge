package com.flowforge.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WebFoundationTest {

    @Test
    void validationErrorsCarryTheCorrelationIdAndFieldNames() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new ValidationEndpoint())
                .setControllerAdvice(new ApiExceptionHandler())
                .addFilters(new CorrelationIdFilter())
                .build();

        mvc.perform(post("/validation-test").header(CorrelationIdFilter.HEADER, "test-id_42")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(CorrelationIdFilter.HEADER, "test-id_42"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.correlationId").value("test-id_42"))
                .andExpect(jsonPath("$.fields[0]").value("name"));
    }

    @Test
    void malformedCorrelationIdIsReplacedAndMdcIsCleanedOnFailure() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, "invalid value");
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        doAnswer(invocation -> {
            assertThat(MDC.get("correlationId")).isEqualTo(response.getHeader(CorrelationIdFilter.HEADER));
            throw new ServletException("test");
        }).when(chain).doFilter(any(), any());

        assertThatThrownBy(() -> new CorrelationIdFilter().doFilter(request, response, chain))
                .isInstanceOf(ServletException.class);
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).matches("[a-f0-9-]{36}");
        assertThat(MDC.get("correlationId")).isNull();
    }

    @RestController
    static class ValidationEndpoint {

        @PostMapping("/validation-test")
        void validate(@RequestBody @Valid Input input) {
        }
    }

    record Input(@NotBlank String name) {
    }
}
