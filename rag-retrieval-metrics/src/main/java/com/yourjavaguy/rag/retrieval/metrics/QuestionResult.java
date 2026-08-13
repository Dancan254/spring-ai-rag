package com.yourjavaguy.rag.retrieval.metrics;

import java.util.List;

// retrievedDocumentIds keeps repeats so wastedSlots can show what chunking cost.
public record QuestionResult(
        String questionId,
        String question,
        List<String> expectedDocumentIds,
        List<String> retrievedDocumentIds,
        List<String> distinctDocumentIds,
        boolean isHit,
        double reciprocalRank,
        double recall,
        long latencyMillis) {

    public int wastedSlots() {
        return retrievedDocumentIds.size() - distinctDocumentIds.size();
    }
}
