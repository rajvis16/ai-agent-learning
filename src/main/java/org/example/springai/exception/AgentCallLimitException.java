package org.example.springai.exception;

public class AgentCallLimitException extends RuntimeException {

    public AgentCallLimitException(String message) {
        super(message);
    }
}
