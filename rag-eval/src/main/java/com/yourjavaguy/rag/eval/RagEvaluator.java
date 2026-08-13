package com.yourjavaguy.rag.eval;

import com.yourjavaguy.rag.corpus.Corpus;
import com.yourjavaguy.rag.corpus.EvalQuestion;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;

/**
 * Runs every corpus question through a retrieval function and scores what comes back.
 *
 * <p>The contract is a plain {@link Function} rather than an interface: a pipeline supplies question →
 * retrieved document ids in rank order, and the harness does the rest. That keeps this module free of
 * Spring and Spring AI, so a framework upgrade can never move the numbers.
 */
public final class RagEvaluator {

    private RagEvaluator() {
    }

    public static EvaluationReport evaluate(String pipelineName, Function<String, List<String>> retrieve) {
        List<QuestionResult> results = new ArrayList<>();

        for (EvalQuestion question : Corpus.questions()) {
            long startedAt = System.nanoTime();
            List<String> retrieved = retrieve.apply(question.question());
            long latencyMillis = (System.nanoTime() - startedAt) / 1_000_000;

            results.add(score(question, retrieved == null ? List.of() : retrieved, latencyMillis));
        }

        return aggregate(pipelineName, results);
    }

    private static QuestionResult score(EvalQuestion question, List<String> retrieved, long latencyMillis) {
        // A document's rank is the rank of its best chunk, so deduplicate keeping first occurrence.
        List<String> distinct = new ArrayList<>(new LinkedHashSet<>(retrieved));
        List<String> expected = question.expectedDocumentIds();

        long found = expected.stream().filter(distinct::contains).count();

        return new QuestionResult(
                question.id(),
                question.question(),
                expected,
                retrieved,
                distinct,
                found > 0,
                reciprocalRank(expected, distinct),
                expected.isEmpty() ? 0.0 : (double) found / expected.size(),
                latencyMillis);
    }

    // 1/rank of the first expected document. Rank 1 scores 1.0, rank 3 scores 0.33, absent scores 0.
    private static double reciprocalRank(List<String> expected, List<String> distinct) {
        for (int index = 0; index < distinct.size(); index++) {
            if (expected.contains(distinct.get(index))) {
                return 1.0 / (index + 1);
            }
        }
        return 0.0;
    }

    private static EvaluationReport aggregate(String pipelineName, List<QuestionResult> results) {
        List<Long> latencies = results.stream().map(QuestionResult::latencyMillis).sorted().toList();

        return new EvaluationReport(
                pipelineName,
                results.size(),
                mean(results.stream().mapToDouble(result -> result.isHit() ? 1.0 : 0.0).toArray()),
                mean(results.stream().mapToDouble(QuestionResult::reciprocalRank).toArray()),
                mean(results.stream().mapToDouble(QuestionResult::recall).toArray()),
                percentile(latencies, 50),
                percentile(latencies, 95),
                results);
    }

    private static double mean(double[] values) {
        if (values.length == 0) {
            return 0.0;
        }
        double total = 0.0;
        for (double value : values) {
            total += value;
        }
        return total / values.length;
    }

    private static long percentile(List<Long> sorted, int percentile) {
        if (sorted.isEmpty()) {
            return 0L;
        }
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.clamp(index, 0, sorted.size() - 1));
    }
}
