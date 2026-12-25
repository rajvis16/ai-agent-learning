package org.example.springai.exception;

public class OrderLookupTimeoutException extends RuntimeException {

    public OrderLookupTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}