package com.innowise.order_service.exception;

public class UserServiceUnauthorizedException extends RuntimeException {

    public UserServiceUnauthorizedException(Throwable cause) {
        super("Authentication required", cause);
    }
}
