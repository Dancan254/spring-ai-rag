package com.yourjavaguy.rag.corpus;

import java.util.List;

public record EvalQuestion(String id, String question, List<String> expectedDocumentIds) {
}
