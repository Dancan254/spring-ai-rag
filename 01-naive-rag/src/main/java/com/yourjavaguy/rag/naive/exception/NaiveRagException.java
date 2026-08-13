package com.yourjavaguy.rag.naive.exception;

public abstract class NaiveRagException extends RuntimeException {

    protected NaiveRagException(String message) {
        super(message);
    }

    protected NaiveRagException(String message, Throwable cause) {
        super(message, cause);
    }
}
