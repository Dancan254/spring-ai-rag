package com.yourjavaguy.rag.eval;

import java.util.List;

/**
 * Prints a report to the console, so running an example gives you the number without opening a browser.
 */
public final class ReportPrinter {

    private static final String RULE = "─".repeat(78);

    private ReportPrinter() {
    }

    public static void print(EvaluationReport report) {
        System.out.println(render(report));
    }

    public static String render(EvaluationReport report) {
        StringBuilder out = new StringBuilder();

        out.append('\n').append(RULE).append('\n');
        out.append("  ").append(report.pipelineName())
                .append("   ").append(report.questionCount()).append(" questions\n");
        out.append(RULE).append('\n');

        out.append(String.format("  hit@k     %.3f      did the right document come back at all%n",
                report.hitRate()));
        out.append(String.format("  MRR       %.3f      how high it ranked when it did%n",
                report.meanReciprocalRank()));
        out.append(String.format("  recall@k  %.3f      fraction of expected documents returned%n",
                report.meanRecall()));
        out.append(String.format("  latency   p50 %dms / p95 %dms%n",
                report.p50LatencyMillis(), report.p95LatencyMillis()));

        int wasted = report.results().stream().mapToInt(QuestionResult::wastedSlots).sum();
        out.append(String.format("  wasted    %d retrieval slots spent on already-retrieved documents%n",
                wasted));

        List<QuestionResult> misses = report.misses();
        out.append(RULE).append('\n');
        if (misses.isEmpty()) {
            out.append("  no misses\n");
        }
        else {
            out.append("  misses (").append(misses.size()).append(")\n\n");
            for (QuestionResult miss : misses) {
                out.append("    ").append(miss.questionId()).append('\n');
                out.append("      asked     ").append(miss.question()).append('\n');
                out.append("      expected  ").append(String.join(", ", miss.expectedDocumentIds())).append('\n');
                out.append("      got       ").append(miss.distinctDocumentIds().isEmpty()
                        ? "(nothing)"
                        : String.join(", ", miss.distinctDocumentIds())).append("\n\n");
            }
        }
        out.append(RULE).append('\n');

        return out.toString();
    }
}
