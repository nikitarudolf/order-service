package com.innowise.order_service.exception;

public class InactiveBuyerException extends RuntimeException {

    public InactiveBuyerException() {
        super("Buyer profile is inactive");
    }
}
