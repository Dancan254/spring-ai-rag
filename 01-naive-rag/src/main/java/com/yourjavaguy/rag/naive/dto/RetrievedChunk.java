package com.yourjavaguy.rag.naive.dto;

public record RetrievedChunk(String documentId, String title, String source, double score, String excerpt) {
}
