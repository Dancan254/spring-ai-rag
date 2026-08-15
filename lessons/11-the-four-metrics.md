# Lesson 11: hit@k, MRR, recall@k — Four Numbers, Four Questions

> **Part 3: Measurement**

---

## What you'll learn

- Exactly how each metric is computed, worked through by hand
- Which metric moves when you fix chunking, and which moves when you add reranking
- Why recall@k is meaningless on most of this corpus, and what keeps it honest
- How much one question is worth, and therefore how big a delta has to be to mean anything

---

## Why this matters

A metric you cannot compute by hand is a number you cannot argue with.

That matters here more than usual, because these four are going to be used to make claims — module 02
improved chunking, module 03 improved ranking — and a claim resting on a metric you do not fully
understand is not a claim, it is a hope. There is a specific failure this lesson exists to prevent:
reading a metric that did not move and concluding the change did nothing, when in fact you were reading
the metric that *cannot* move for that kind of change.

The headline case: **fix chunking and hit@k moves while MRR barely does. Add reranking and MRR moves
while hit@k does not move at all.** Watch the wrong one and you will discard a change that worked.

So this lesson works the arithmetic through by hand on small examples. It is not difficult arithmetic.
It is arithmetic you need to be able to reproduce on a whiteboard when someone asks whether the
improvement is real.

---

## Before you start

You need [Lesson 10](10-why-measure-first.md) finished and `POST /evaluate` returning a report.

---

## The concept

### Four questions

| Metric | Question it answers | Moves when |
|---|---|---|
| **hit@k** | Did the right document come back at all? | chunking or the index changes |
| **MRR** | How high did it rank? | reranking or query rewriting changes |
| **recall@k** | How much of the expected context came back? | `k` or the retriever changes |
| **p50 / p95** | What did it cost? | anything that adds a model call |

Plus one diagnostic that is not a metric but earns its place on the report: **wasted slots**, the count
of retrieval slots spent on a document already in the list.

A change that moves none of these did not improve retrieval, whatever it did to the vibes.

### First: the deduplication step

Every metric is computed after one transformation, and understanding it prevents most confusion.

The pipeline returns document ids per **chunk**, in rank order, with repeats:

```
["oauth2-login-setup", "oauth2-login-deprecated-adapter", "oauth2-login-setup"]
```

The harness deduplicates, keeping first occurrence:

```java
List<String> distinct = new ArrayList<>(new LinkedHashSet<>(retrieved));
```

```
["oauth2-login-setup", "oauth2-login-deprecated-adapter"]
```

`LinkedHashSet` because insertion order must survive — a `HashSet` would destroy the ranking every
metric depends on.

The rule this encodes: **a document's rank is its best chunk's rank.** If `oauth2-login-setup` appears
at positions 1 and 3, its rank is 1. Retrieving it again later neither helps nor hurts.

Both lists are kept, and their difference is the wasted-slot count:

```java
public int wastedSlots() {
    return retrievedDocumentIds.size() - distinctDocumentIds.size();
}
```

Three chunks, two distinct documents, one wasted slot.

### hit@k — did it come back at all?

Per question, binary:

```java
long found = expected.stream().filter(distinct::contains).count();
boolean isHit = found > 0;
```

**Any** expected document in the distinct list counts as a hit. Reported as the mean across all
questions, so hit@k 0.907 means 49 of 54 questions retrieved at least one expected document.

It is a blunt instrument on purpose. It does not care about rank, and it does not care whether two
irrelevant documents came along too. It answers exactly one question: was the answer in there at all?

**When it moves:** when a document goes from unretrievable to retrievable. Better chunking does that —
a coherent chunk about redirect URIs can match a question about redirect URIs that a diluted whole-
document embedding could not. Reranking cannot move it, because reranking only reorders what was
already retrieved.

### MRR — how high did it rank?

Mean Reciprocal Rank. Find the position of the **first** expected document in the distinct list, and
score `1 / position`:

```java
private static double reciprocalRank(List<String> expected, List<String> distinct) {
    for (int index = 0; index < distinct.size(); index++) {
        if (expected.contains(distinct.get(index))) {
            return 1.0 / (index + 1);
        }
    }
    return 0.0;
}
```

| First expected document at | Reciprocal rank |
|---|---|
| Position 1 | 1.000 |
| Position 2 | 0.500 |
| Position 3 | 0.333 |
| Not retrieved | 0.000 |

Note how steeply it falls. Slipping from rank 1 to rank 2 costs 0.5 — half the available score for that
question. That aggressive weighting is deliberate: in RAG, rank 1 genuinely matters more than rank 2,
because there is no human skimming the list, and position influences which document the model answers
from.

**When it moves:** when the order changes. Reranking is the obvious case. Chunking moves it only
incidentally.

**The gap between hit@k and MRR is the interesting part.** hit@k 0.907 with MRR 0.867 means retrieval
usually finds the right document but not always at position 1. That gap is precisely the space
reranking has to work in.

### recall@k — how much of it came back?

```java
double recall = expected.isEmpty() ? 0.0 : (double) found / expected.size();
```

Of the expected documents, what fraction was retrieved.

**And here is the thing to internalise: on a question expecting one document, recall is arithmetically
identical to hit@k.** Either the one document came back (1/1 = 1.0, and hit) or it did not (0/1 = 0.0,
and miss). It adds no information whatsoever.

51 of the 54 questions expect one document. Only **three** expect two, and those three are the entire
reason the column is worth printing. One of them currently scores 0.5 — one of its two expected
documents was retrieved.

That is why baseline recall (0.898) sits just below hit@k (0.907): they are the same number on 51
questions and differ on three.

**When it moves:** when `k` changes, or when the retriever finds more of a multi-document answer. It is
the metric that matters most when your questions genuinely need several sources.

### p50 / p95 — what did it cost?

Latency per question, sorted, then:

```java
private static long percentile(List<Long> sorted, int percentile) {
    if (sorted.isEmpty()) {
        return 0L;
    }
    int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
    return sorted.get(Math.clamp(index, 0, sorted.size() - 1));
}
```

For 54 questions: p50 is `ceil(0.5 × 54) - 1 = 26`, the 27th value. p95 is `ceil(0.95 × 54) - 1 = 51`,
the 52nd.

`Math.clamp` — Java 21+ — guards the boundary rather than hand-rolling a `Math.min(Math.max(...))`.

**Both numbers, not an average.** A mean latency hides the tail, and the tail is what users experience.
The baseline's p50 is 623ms and its p95 is 1587ms: the slowest 5% take two and a half times the median,
which is what a remote embedding API's variance looks like.

Almost all of that time is one HTTP call to the embedding model. The pgvector query, as Lesson 03
showed, is under a millisecond.

**When it moves:** when you add a model call. Query rewriting adds one. LLM-based reranking adds one.
Both will show up here, and that is the point of measuring it — an improvement that doubles latency is a
trade-off to state, not a free win.

### wasted slots — what chunking cost

Not a quality metric; a diagnostic. Summed across all questions:

```java
int wasted = report.results().stream().mapToInt(QuestionResult::wastedSlots).sum();
```

On the baseline: **48 across 54 questions**, out of 162 total slots. Nearly a third of the retrieval
budget spent re-finding a document already in the list.

Fixing chunking should move it toward zero, and it is the fastest way to see whether module 02 did
anything at all.

---

## Hands-on

### 1. Work one question by hand

Question `q-oauth2-login`, expecting `["oauth2-login-setup"]`. Retrieval returns, in rank order:

```
1. oauth2-login-deprecated-adapter
2. oauth2-login-setup
3. oauth2-login-setup
```

Step by step:

**Deduplicate**, keeping first occurrence:

```
["oauth2-login-deprecated-adapter", "oauth2-login-setup"]
```

**wastedSlots** = 3 − 2 = **1**

**found** = expected documents present in distinct = 1 (`oauth2-login-setup`)

**hit** = found > 0 = **true**

**reciprocalRank**: first expected document is at index 1, so 1/(1+1) = **0.5**

**recall** = 1/1 = **1.0**

Note what just happened. hit@k says success. recall says perfect. **MRR says 0.5** — you got half the
available credit because the deprecated document ranked first.

That single question is the entire argument for reporting more than one metric. Two of the three
numbers are blind to the failure.

### 2. Work a two-document question

Expecting `["multiple-filter-chains", "jwt-resource-server"]`. Retrieval returns:

```
1. jwt-resource-server
2. authentication-overview
3. jwt-resource-server
```

**distinct** = `["jwt-resource-server", "authentication-overview"]`

**wastedSlots** = 3 − 2 = **1**

**found** = 1 of 2 expected

**hit** = **true** — any expected document counts

**reciprocalRank** = first expected at index 0 → **1.0**

**recall** = 1/2 = **0.5**

Now hit@k and MRR are both perfect and recall is 0.5. The question needed two documents and got one, and
**recall is the only metric that noticed.** This is one of the three questions that keeps the recall
column honest.

### 3. Work a miss

`q-403-after-login`, expecting `["authentication-overview"]`. Retrieval returns:

```
1. form-login-setup
2. csrf-protection
3. form-login-setup
```

**distinct** = `["form-login-setup", "csrf-protection"]`, **wastedSlots** = 1, **found** = 0

**hit** = false · **reciprocalRank** = 0.0 · **recall** = 0.0

All three at zero. Recall this is one of the five real misses in the baseline, and that Lesson 07 found
a 148-character orphan fragment of `form-login-setup` talking about a misleading 403 — which makes the
first result above a plausible reconstruction of what actually happens.

### 4. Aggregate

Aggregation is unweighted means across questions:

```java
mean(results.stream().mapToDouble(result -> result.isHit() ? 1.0 : 0.0).toArray())
mean(results.stream().mapToDouble(QuestionResult::reciprocalRank).toArray())
mean(results.stream().mapToDouble(QuestionResult::recall).toArray())
```

Every question counts equally. A question expecting two documents does not count double.

That is a defensible choice and worth stating, because the alternative — weighting by expected document
count — would make three questions dominate recall.

### 5. Assemble the class

Every fragment above belongs to one file. Here it is whole, so what you have been reading in pieces
compiles:

`rag-retrieval-metrics/src/main/java/com/yourjavaguy/rag/retrieval/metrics/RetrievalMetrics.java`

```java
package com.yourjavaguy.rag.retrieval.metrics;

import com.yourjavaguy.rag.corpus.Corpus;
import com.yourjavaguy.rag.corpus.EvalQuestion;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;

// A plain Function, so this module never imports Spring AI and an upgrade cannot move the numbers.
public final class RetrievalMetrics {

    private RetrievalMetrics() {
    }

    public static RetrievalReport measure(String pipelineName, Function<String, List<String>> retrieve) {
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

    private static double reciprocalRank(List<String> expected, List<String> distinct) {
        for (int index = 0; index < distinct.size(); index++) {
            if (expected.contains(distinct.get(index))) {
                return 1.0 / (index + 1);
            }
        }
        return 0.0;
    }

    private static RetrievalReport aggregate(String pipelineName, List<QuestionResult> results) {
        List<Long> latencies = results.stream().map(QuestionResult::latencyMillis).sorted().toList();

        return new RetrievalReport(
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
```

Note `measure` times **only** the retrieve call, not the scoring around it. Scoring is a few list
operations on three-element lists; including it would add noise to a number that is otherwise almost
entirely one HTTP round-trip.

### 6. The report printer

Lesson 10's `EvaluateController` calls `ReportPrinter.render(report)`, so it needs to exist:

`rag-retrieval-metrics/src/main/java/com/yourjavaguy/rag/retrieval/metrics/ReportPrinter.java`

```java
package com.yourjavaguy.rag.retrieval.metrics;

import java.util.List;

public final class ReportPrinter {

    private static final String RULE = "─".repeat(78);

    private ReportPrinter() {
    }

    public static void print(RetrievalReport report) {
        System.out.println(render(report));
    }

    public static String render(RetrievalReport report) {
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
```

`render` returns a `String` and `print` wraps it. That split is what lets the same renderer serve both
the log line in `EvaluateController` and a console `main`, which is worth the extra method.

Reinstall the shared module so `01-naive-rag` picks it up:

```bash
mvn install
```

### 7. Verify against your own report

```bash
curl -s -X POST localhost:8081/evaluate > /tmp/report.json

jq '[.results[] | select(.isHit == false)] | length' /tmp/report.json
jq '[.results[] | .retrievedDocumentIds | length] | add' /tmp/report.json
jq '[.results[] | (.retrievedDocumentIds | length) - (.distinctDocumentIds | length)] | add' /tmp/report.json
```

```
5
162
48
```

Five misses, 162 total slots (54 × 3), 48 wasted. Now recompute hit@k yourself:

```bash
jq '[.results[] | select(.isHit)] | length' /tmp/report.json
```

```
49
```

49 / 54 = 0.907. That matches `hitRate`, and you have just verified the harness rather than trusting it.

Check the recall claim too:

```bash
jq '[.results[] | select((.expectedDocumentIds | length) > 1)] | map({questionId, recall})' /tmp/report.json
```

Three questions, one of them scoring 0.5.

### 8. How much is one question worth?

This is the number that tells you whether a delta means anything.

**54 questions. One question flipping = 1/54 = 0.0185, about 1.9 points of hit@k.**

So:

| Observed hit@k change | Questions | Verdict |
|---|---|---|
| 0.019 | 1 | Noise. Could be a single near-tie. |
| 0.037 | 2 | Suggestive, not conclusive. |
| 0.093 | 5 | Real. |

**Sample size decides what a delta means.** At six questions, one flip was worth 17 points and no delta
meant anything at all. At 54, a two-point improvement is one question and a ten-point improvement is
five.

Which sets a target for anyone extending this: if you want to detect small improvements, write more
questions. That is the only lever.

### 9. Read the console report

```
──────────────────────────────────────────────────────────────────
  01-naive-rag   54 questions
──────────────────────────────────────────────────────────────────
  hit@k     0.907      did the right document come back at all
  MRR       0.867      how high it ranked when it did
  recall@k  0.898      fraction of expected documents returned
  latency   p50 623ms / p95 1587ms
  wasted    48 retrieval slots spent on already-retrieved documents
──────────────────────────────────────────────────────────────────
  misses (5)

    q-403-after-login
      asked     Why do I get a 403 after successfully logging in?
      expected  authentication-overview
      got       form-login-setup, csrf-protection
    ...
──────────────────────────────────────────────────────────────────
```

Every metric carries its own one-line explanation, and the misses are printed **in full** — asked,
expected, got.

That last part matters more than the aggregates. When hit@k drops by 0.019 you need to know *which*
question flipped and what it retrieved instead, and no summary statistic can tell you. Lesson 12 reads
these misses properly.

---

## Try it yourself

1. Construct retrieval results, on paper, that give hit@k = 1.0 and MRR = 0.333 on every question.
   What does that pipeline look like? Now describe the change that would fix it, and predict which
   metric moves.

2. Do the reverse: hit@k = 0.5 with MRR = 0.5. What kind of failure is that, and is it a chunking
   problem or a ranking problem?

3. Recompute p50 and p95 from the raw latencies with a different definition — nearest-rank rather than
   `ceil`-based — and see whether the reported numbers change. At 54 samples, how much does the
   definition matter, and at what sample size would it stop mattering?

4. Add a question expecting three documents to `questions.json`, re-run, and watch recall@k move while
   hit@k does not. Then explain why adding *one* question changed the recall mean by more than 1/54.

5. Compute a metric the harness does not report: **precision@k**, the fraction of retrieved *distinct*
   documents that were expected. Compute it from `/tmp/report.json` with `jq`. Then argue whether it
   should be added — remembering that on a single-expected-document question the best achievable
   precision@3 is 0.33.

---

## Common mistakes

**Reading hit@k after a reranking change.**
Reranking reorders what was already retrieved, so hit@k cannot move. Read MRR.

**Reading MRR after a chunking change and concluding nothing happened.**
Chunking makes documents retrievable that were not; that is hit@k. And MRR has a noise floor of about
±0.01 on this corpus, so a small MRR move means nothing on its own.

**Treating recall@k as independent of hit@k.**
On single-expected-document questions they are arithmetically identical. Only the three multi-document
questions make recall say anything new.

**Quoting a mean latency.**
It hides the tail. p50 and p95 both, and the gap between them is information.

**Forgetting `k` counts chunks.**
Top-3 is three chunks and on this baseline about 2.1 distinct documents. `wastedSlots` is the number
that makes that visible.

**Using a `HashSet` to deduplicate.**
Insertion order is destroyed and MRR becomes meaningless. `LinkedHashSet`.

**Interpreting a two-point hit@k change.**
That is one question out of 54. It could be a single near-tie reordering.

**Comparing against a baseline measured on a different index.**
Lesson 12.

---

## Check your understanding

**1. Retrieval returns `[deprecated, correct, correct]` for a question expecting `correct`. Give all
four numbers.**

<details>
<summary>Reveal answer</summary>

Deduplicated: `[deprecated, correct]`.

- **wastedSlots** = 3 − 2 = 1
- **hit** = true — an expected document is present
- **reciprocalRank** = 0.5 — the first expected document is at position 2
- **recall** = 1/1 = 1.0

Two of the three quality metrics report success. Only MRR notices that a document describing a removed
API ranked first, which is the whole argument for reporting more than one.

</details>

**2. You add reranking. hit@k does not move at all. Did it fail?**

<details>
<summary>Reveal answer</summary>

Almost certainly not — hit@k *cannot* move.

Reranking reorders documents that were already retrieved. If a document was in the top-k before, it is
still there; if it was absent, reranking cannot conjure it. hit@k only asks whether an expected
document is present.

MRR is the metric for this change, because it is the one that reads position. Check that it moved by
more than ±0.01, the noise floor Lesson 12 measures.

</details>

**3. Why is recall@k 0.898 when hit@k is 0.907?**

<details>
<summary>Reveal answer</summary>

Because they are identical on 51 of the 54 questions and differ on three.

On a question expecting one document, recall is arithmetically the same as hit@k: 1/1 or 0/1. Only the
three questions expecting two documents can produce a partial score, and one of them currently scores
0.5.

That single 0.5 pulls the recall mean slightly below the hit rate. Those three questions are the only
reason the column carries information.

</details>

**4. hit@k improved from 0.907 to 0.926. Is that a real improvement?**

<details>
<summary>Reveal answer</summary>

Probably not, on its own. That is 0.019, which at 54 questions is exactly **one question**.

One question can flip because two documents sat 0.002 apart and the index rebuilt. To believe it, you
would want to know which question changed — the harness keeps every per-question result precisely so you
can look — and to confirm the change is explicable rather than coincidental.

Five questions, about 9.3 points, would be convincing without further argument.

</details>

**5. Why is the reciprocal rank scale so steep — 1.0, 0.5, 0.33?**

<details>
<summary>Reveal answer</summary>

Because in RAG, rank 1 really does matter much more than rank 2.

There is no human skimming the results and discarding the bad ones. Everything retrieved goes into the
model's context labelled as relevant, and position influences which document the model answers from. A
correct document at rank 3, behind a deprecated one, is a materially worse outcome than the same
document at rank 1 — even though hit@k scores both identically.

MRR's steep decay encodes that. Slipping one position costs half the available credit for that question.

</details>

---

## Recap

Four numbers, four questions. hit@k asks whether the right document came back and moves when chunking
changes. MRR asks how high it ranked and moves when ranking changes. recall@k asks how much of a
multi-document answer arrived and is only informative on the three questions that expect more than one.
p50 and p95 ask what it cost, and both are reported because a mean hides the tail.

Everything is computed after deduplicating with a `LinkedHashSet`, so a document's rank is its best
chunk's rank — and the discarded repeats are counted as `wastedSlots`, 48 of 162 on the baseline.

One question is worth 1.9 points of hit@k. A two-point delta is one question and means nothing on its
own; ten points is five questions and means something.

You can now compute every number in the report by hand. Next, read the actual baseline — and find out
why the same code, on the same data, does not always produce the same MRR.

**Next:** [Lesson 12: Reading the Baseline](12-reading-the-baseline.md)
