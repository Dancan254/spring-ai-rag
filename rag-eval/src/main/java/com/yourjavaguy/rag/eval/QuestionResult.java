package com.yourjavaguy.rag.eval;

import java.util.List;

/**
 * One question's outcome. {@code retrievedDocumentIds} is what the pipeline actually returned, in rank
 * order and including repeats; {@code distinctDocumentIds} is the same list deduplicated. They differ
 * whenever chunking returns several chunks of one document, and the gap between them is how many
 * retrieval slots the pipeline spent on documents it had already found.
 */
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
