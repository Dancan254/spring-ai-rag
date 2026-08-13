package com.yourjavaguy.rag.naive.dto;

import java.util.List;

public record AskResponse(String question, String answer, List<RetrievedChunk> chunks) {
}
