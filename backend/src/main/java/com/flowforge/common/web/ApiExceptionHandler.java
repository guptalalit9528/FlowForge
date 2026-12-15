package com.flowforge.common.web;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = switch (status.value()) {
            case 400 -> problem(status, "INVALID_REQUEST", "Request data is invalid.", request);
            case 404 -> problem(status, "NOT_FOUND", "Resource was not found.", request);
            case 405 -> problem(status, "METHOD_NOT_ALLOWED", "Method is not supported.", request);
            default -> problem(status, "HTTP_" + status.value(),
                    status.is5xxServerError() ? "An unexpected error occurred." : "Request could not be processed.",
                    request);
        };
        if (ex instanceof MethodArgumentNotValidException validation) {
            List<String> fields = validation.getBindingResult().getFieldErrors().stream()
                    .map(FieldError::getField).distinct().sorted().toList();
            problem.setProperty("fields", fields);
        }
        if (status.is5xxServerError()) {
            log.error("Request failed with {}", ex.getClass().getName());
        }
        return createResponseEntity(problem, headers, status, request);
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception ex, WebRequest request) throws Exception {
        if (ex instanceof AuthenticationException || ex instanceof AccessDeniedException) {
            throw ex;
        }
        log.error("Unexpected request failure: {}", ex.getClass().getName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "An unexpected error occurred.", request);
    }

    @ExceptionHandler(ApiFailure.class)
    ProblemDetail applicationFailure(ApiFailure failure, WebRequest request) {
        return problem(failure.status(), failure.code(), failure.getMessage(), request);
    }

    private ProblemDetail problem(HttpStatusCode status, String code, String detail, WebRequest request) {
        return ApiProblems.create(status, code, detail, ((ServletWebRequest) request).getRequest());
    }
}
