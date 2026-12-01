package com.innowise.order_service.exception;

public class UserServiceUnavailableException extends RuntimeException {

    public UserServiceUnavailableException(Throwable cause) {
        super("User Service is unavailable", cause);
    }
}
