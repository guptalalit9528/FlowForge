package com.flowforge.auth;

import com.flowforge.common.web.ApiFailure;
import org.springframework.http.HttpStatus;

class AuthRejected extends ApiFailure {

    AuthRejected() {
        super(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_FAILED", "Authentication failed.");
    }
}
