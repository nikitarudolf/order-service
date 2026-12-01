package com.innowise.order_service.exception;

public class UserServiceAccessDeniedException extends RuntimeException {

    public UserServiceAccessDeniedException(Throwable cause) {
        super("Access denied", cause);
    }
}
