package org.example.springai.exception;

public class CheckpointPauseException extends RuntimeException {

    public CheckpointPauseException(String message) {
        super(message);
    }
}