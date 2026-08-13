package com.yourjavaguy.rag.retrieval.metrics;

import java.util.List;

public record RetrievalReport(
        String pipelineName,
        int questionCount,
        double hitRate,
        double meanReciprocalRank,
        double meanRecall,
        long p50LatencyMillis,
        long p95LatencyMillis,
        List<QuestionResult> results) {

    public List<QuestionResult> misses() {
        return results.stream().filter(result -> !result.isHit()).toList();
    }
}
