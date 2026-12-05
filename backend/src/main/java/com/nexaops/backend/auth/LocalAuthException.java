package com.nexaops.backend.auth;

import org.springframework.http.HttpStatus;

public class LocalAuthException extends RuntimeException {

    private final HttpStatus status;

    public LocalAuthException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
