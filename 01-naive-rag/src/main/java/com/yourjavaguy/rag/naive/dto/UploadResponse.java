package com.yourjavaguy.rag.naive.dto;

public record UploadResponse(String documentId, String filename, int chunkCount, int characterCount) {
}
