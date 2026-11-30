package com.innowise.order_service.exception;

public class UserProfileNotFoundException extends RuntimeException {

    public UserProfileNotFoundException(Throwable cause) {
        super("User profile not found", cause);
    }
}
