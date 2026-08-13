package com.yourjavaguy.rag.naive.exception;

public class RetrievalFailedException extends NaiveRagException {

    public RetrievalFailedException(String message) {
        super(message);
    }

    public RetrievalFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
