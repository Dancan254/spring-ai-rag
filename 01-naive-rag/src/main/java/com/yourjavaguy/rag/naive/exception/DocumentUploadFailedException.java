package com.yourjavaguy.rag.naive.exception;

public class DocumentUploadFailedException extends NaiveRagException {

    public DocumentUploadFailedException(String message) {
        super(message);
    }

    public DocumentUploadFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
