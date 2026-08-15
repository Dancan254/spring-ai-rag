# Lesson 10: Why the Harness Comes First

> **Part 3: Measurement**

---

## What you'll learn

- Why the measurement module is built second, before the first pipeline it measures
- Why the harness's entire public contract is one `java.util.function.Function`
- Why it measures retrieval and not answer quality — and what Spring AI already ships for the other half
- Why the module is called `rag-retrieval-metrics` and not `rag-eval`

---

## Why this matters

You have a working RAG pipeline and a list of ideas for improving it. Better chunking. Metadata
filtering. Reranking. Query rewriting. Every one of them plausible, every one of them a day's work.

Pick one, build it, and then answer this: **did it help?**

You cannot. Not honestly. You can run a few questions and read the answers, and they will read well —
they read well now, with the deprecated document in the context. Lesson 04 showed the sharpest failure
in this corpus turns on a **0.0022** gap between two documents. Nothing you can see by reading output
distinguishes a 0.0022 gap from a 0.02 gap, and nothing you can feel distinguishes a change that helped
three questions and broke two from one that helped five.

This is the trap the whole repository is arranged around. It is very easy to build five RAG
improvements and have no idea whether the fifth is better than the first. The only escape is to have a
number before you have anything to improve — which means building the instrument before the experiment.

Hence the build order: `rag-corpus`, then `rag-retrieval-metrics`, then `01-naive-rag`. The harness is
built **second**, and if it arrives late, modules 01 through 04 have no way to demonstrate they improved
anything.

---

## Before you start

You need [Lesson 09](09-uploads-and-metadata.md) finished. This lesson is mostly architecture; the
arithmetic is Lesson 11 and the results are Lesson 12.

---

## The concept

### The claim, and what it takes to check it

The repository's claim is:

> Each example retrieves better than the last.

That is only checkable if every example reports **the same metrics on the same questions against the
same corpus**. Which means the harness has to exist before the first example, not after the last.

If it came last, you would face a choice between two bad options: retrofit measurement into five
existing modules, hoping each one's retrieval path is reachable in a comparable way, or measure only
the last one and take the rest on faith.

Building it second costs almost nothing and buys the ability to say "module 02 moved hit@k from 0.907 to
X" as a fact rather than an impression.

There is a second effect, harder to quantify and probably larger. **A metric you must report changes
what you build.** When "wasted slots" is printed on every run, chunking stops being a detail and becomes
a number with your name on it. When MRR is on screen, "I improved the prompt" stops being a claim you
can make about retrieval.

### The contract is one function

Here is the entire public API of `rag-retrieval-metrics`:

```java
RetrievalReport report = RetrievalMetrics.measure("01-naive-rag", question -> List.of("doc-id", ...));
```

A name, and a function from question to retrieved document ids in rank order. The harness does the
rest: it runs every question in the corpus, times each call, scores the results and aggregates.

Note what it is **not**. There is no `RagPipeline` interface for examples to implement. No
`AbstractMeasurablePipeline`. No annotation. The parameter type is
`java.util.function.Function<String, List<String>>` — a JDK type.

That is a deliberate refusal, and it buys three things.

**The metrics module never imports Spring AI.** If it declared an interface that examples implemented,
that interface would drift toward the framework's types — a `SearchRequest` here, a `Document` there —
and then a Spring AI upgrade could change your numbers. The instrument must not depend on the
experiment.

**Examples stay independent.** `NaiveRagService` implements nothing and extends nothing. It has a method
that takes a `String` and returns a `List<String>`, and it passes a method reference:

```java
public RetrievalReport evaluate() {
    return RetrievalMetrics.measure(PIPELINE_NAME, this::retrieveDocumentIds);
}
```

Nothing about that class announces it is measurable. Module 03 can restructure its entire retrieval path
and still satisfy this contract, because the contract is about the *shape of the data*, not the shape of
the code.

**A function is trivially fakeable.** Testing the harness needs no vector store, no model and no Spring
context — a lambda returning a fixed list is a complete test double.

This is the "never create a new abstraction without asking" rule paying off. The interface would have
looked more professional and been strictly worse.

### Document ids, in rank order, with repeats

The function returns document ids **in rank order, keeping repeats**. Both parts matter.

Rank order, because MRR needs to know *where* the right document appeared, not just whether it did. A
`Set` would destroy the information the metric is built on.

Repeats kept, because retrieval returns *chunks* and a document with three matching chunks appears three
times. The harness deduplicates internally — a document's rank is its best chunk's rank — but it
measures the difference first and reports it as `wastedSlots`.

If the pipeline deduplicated before returning, that number would be invisible. On the baseline it is 48
across 54 questions, and it is the clearest single argument for module 02.

### Retrieval metrics, not answer quality

The harness measures retrieval only, and the reasoning is a cost-and-noise argument rather than a claim
that generation does not matter.

| | Retrieval metrics | Answer quality |
|---|---|---|
| Measures | Did the right document come back, and where | Is the answer relevant and supported |
| Deterministic | Yes, against a fixed index | No — LLM-as-judge |
| Cost per question | One embedding call | One LLM call |
| Run it | Every commit | Nightly, or per release |

Retrieval metrics are deterministic, cheap and fast, which means you can run them on every change. That
frequency is what makes them useful: a metric you run once a month does not change how you work.

There is also an attribution argument. If a generated answer is graded, a change in the score could come
from retrieval or from the model. Measuring retrieval alone means a delta has exactly one possible
cause.

### Spring AI already ships the other half

This is important, because it would be embarrassing to build a worse version of something in the
framework you are already using.

Spring AI 2.0 ships `org.springframework.ai.evaluation.Evaluator`, with two implementations in
`org.springframework.ai.chat.evaluation`:

- **`RelevancyEvaluator`** — is the answer relevant to the question, given the retrieved context?
- **`FactCheckingEvaluator`** — is the answer actually supported by that context?

Both are built from a `ChatClient.Builder`, because both are LLM-as-judge:

```java
var evaluator = RelevancyEvaluator.builder().chatClientBuilder(builder).build();
var response = evaluator.evaluate(new EvaluationRequest(question, retrievedDocuments, answer));
response.isPass();
response.getScore();
```

They grade the **generated answer**. They know nothing about expected document ids and produce no
hit@k, MRR, recall or latency.

|  | measures | deterministic | cost per question |
|---|---|---|---|
| `rag-retrieval-metrics` | retrieval | yes | one embedding call |
| Spring AI `Evaluator` | generation | no | one LLM call |

**These are different questions and you want both.** Retrieval can be perfect while the model still
hallucinates. An answer can be right while retrieval got lucky — the model knew Spring Security
independently and answered correctly despite receiving the deprecated document.

The division of labour: retrieval metrics per commit, judge metrics per release.

One thing worth knowing when you get there: `FactCheckingEvaluator.forBespokeMinicheck(...)` targets a
small dedicated fact-checking model rather than a general LLM, which makes the judge considerably
cheaper to run often.

### Why the module is not called `rag-eval`

It was, and it was renamed.

"Eval" in the LLM world means answer evaluation — that is what everyone assumes when they see the word,
and it is what Spring AI's `Evaluator` does. A module called `rag-eval` that contains no `Evaluator` and
grades no answers is a name that lies about its contents, and would send anyone looking for
groundedness scoring to exactly the wrong place.

`rag-retrieval-metrics` says what it measures. Naming a module after what it actually does, especially
when a nearby framework has claimed the shorter word for something else, is worth the extra syllables.

---

## Hands-on

### 1. The module POM

`rag-retrieval-metrics/pom.xml`

```xml
<project>
  <parent>
    <groupId>com.yourjavaguy</groupId>
    <artifactId>spring-ai-rag</artifactId>
    <version>0.1.0-SNAPSHOT</version>
  </parent>

  <artifactId>rag-retrieval-metrics</artifactId>
  <name>RAG Retrieval Metrics</name>
  <description>The measurement harness. Every example reports through it.</description>

  <dependencies>
    <dependency>
      <groupId>com.yourjavaguy</groupId>
      <artifactId>rag-corpus</artifactId>
    </dependency>
  </dependencies>
</project>
```

**One dependency: the corpus.** No Spring, no Spring AI, no test framework. Verify it:

```bash
mvn -pl rag-retrieval-metrics dependency:tree
```

If anything from `org.springframework` appears in that tree, the instrument has become entangled with
the experiment and a framework upgrade can move your numbers.

### 2. The report records

`rag-retrieval-metrics/src/main/java/com/yourjavaguy/rag/retrieval/metrics/RetrievalReport.java`

```java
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
```

`rag-retrieval-metrics/src/main/java/com/yourjavaguy/rag/retrieval/metrics/QuestionResult.java`

```java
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
```

Three decisions here.

**The report keeps every per-question result, not just the aggregates.** Aggregates tell you *that*
something changed; the per-question list tells you *which* questions. When hit@k drops by 0.019, you
need to know which single question flipped — and Lesson 12 depends on being able to look.

**`QuestionResult` stores both `retrievedDocumentIds` and `distinctDocumentIds`.** That looks redundant
until you want `wastedSlots`, which is exactly their difference. Storing only the deduplicated list
would discard the measurement.

**`misses()` and `wastedSlots()` are derived, not stored.** They are computed from data already in the
record, so there is no way for them to disagree with it.

`RetrievalReport` is the type returned straight out of `POST /evaluate`, so it serialises to JSON as-is
and both the console table and the HTTP response are views of the same object.

### 3. Wiring it into an example

The entire integration on the example side, in
`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/service/NaiveRagService.java`:

```java
private static final String PIPELINE_NAME = "01-naive-rag";

public RetrievalReport evaluate() {
    return RetrievalMetrics.measure(PIPELINE_NAME, this::retrieveDocumentIds);
}
```

and a controller at `01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/controller/EvaluateController.java`:

```java
@RestController
public class EvaluateController {

    private static final Logger log = LoggerFactory.getLogger(EvaluateController.class);

    private final NaiveRagService naiveRagService;

    public EvaluateController(NaiveRagService naiveRagService) {
        this.naiveRagService = naiveRagService;
    }

    @PostMapping("/evaluate")
    ResponseEntity<RetrievalReport> evaluate() {
        RetrievalReport report = naiveRagService.evaluate();
        log.info("Evaluation complete:\n{}", ReportPrinter.render(report));
        return ResponseEntity.status(HttpStatus.OK).body(report);
    }
}
```

Two output paths, one computation. JSON to the caller for scripting and diffing; a rendered table to the
log for reading. `ReportPrinter.render` returns a `String` rather than printing, which is what lets the
same renderer serve both.

`POST` rather than `GET`, because it is expensive — 54 embedding calls — and not something a browser
prefetch or a crawler should trigger.

### 4. Run it

```bash
curl -s -X POST localhost:8081/evaluate | jq '{pipelineName, questionCount, hitRate, meanReciprocalRank, meanRecall, p50LatencyMillis, p95LatencyMillis}'
```

```json
{
  "pipelineName": "01-naive-rag",
  "questionCount": 54,
  "hitRate": 0.907,
  "meanReciprocalRank": 0.867,
  "meanRecall": 0.898,
  "p50LatencyMillis": 623,
  "p95LatencyMillis": 1587
}
```

**That is the baseline.** Everything after it has to beat these numbers or admit it did nothing.

Lesson 11 explains what each one means, and Lesson 12 reads them properly — including why
`meanReciprocalRank` is quoted as a range in the repository's own documentation and yours may differ in
the third decimal place.

### 5. Prove it is deterministic

```bash
for i in 1 2 3; do
  curl -s -X POST localhost:8081/evaluate | jq -c '{hitRate, meanReciprocalRank, meanRecall}'
done
```

Three identical lines. Against a **fixed index** the harness is exactly reproducible, to every decimal
place — which is what makes a small delta meaningful at all.

The word "fixed" is doing a lot of work in that sentence, and Lesson 12 is where it gets collected.

---

## Try it yourself

1. Fake a perfect pipeline:

   ```java
   RetrievalMetrics.measure("oracle", question ->
           Corpus.questions().stream()
                   .filter(q -> q.question().equals(question))
                   .findFirst().map(EvalQuestion::expectedDocumentIds).orElse(List.of()));
   ```

   Every metric should be 1.0 and `wastedSlots` 0. If any is not, the harness has a bug — this is the
   cheapest possible test of the instrument, and it needs no vector store at all.

2. Now fake a useless one: always return `List.of("password-encoding")`. What is hit@k? It is not zero.
   Explain why, and what that tells you about reading a single metric on its own.

3. Suppose `measure` took a `RagPipeline` interface instead of a `Function`. Write the interface, then
   list what would have to change in `NaiveRagService`, and what the metrics module would now need on
   its classpath. Decide whether you would still call that an improvement.

4. Add `RelevancyEvaluator` to `01-naive-rag` and grade ten answers. Compare its verdicts against the
   retrieval results for the same questions. Find a question where retrieval succeeded and the judge
   failed it — or the reverse. That pair is the argument for running both.

---

## Common mistakes

**Building the metrics last.**
Then you either retrofit measurement into every module or take the earlier ones on faith. Second, right
after the corpus.

**Defining an interface for pipelines to implement.**
It drags framework types into the instrument and couples every example to the harness's shape. A
`Function` says everything needed.

**Letting the metrics module see Spring AI.**
A framework upgrade could then move your numbers, with no way to attribute the change.

**Deduplicating in the pipeline before returning.**
`wastedSlots` becomes uncomputable, and it is the number that makes chunking work visible.

**Returning a `Set`.**
Rank order is destroyed and MRR becomes meaningless.

**Measuring generated answers on every commit.**
Non-deterministic and billed per question. Retrieval metrics per commit, judge metrics per release.

**Calling the module `rag-eval`.**
"Eval" means answer evaluation to everyone who reads it, and Spring AI's `Evaluator` is what they will
be looking for.

**Comparing numbers across a re-ingest.**
The most important caveat in this repository, and Lesson 12's subject.

---

## Check your understanding

**1. Why is the harness built second rather than last?**

<details>
<summary>Reveal answer</summary>

Because the repository's claim — each example retrieves better than the last — is only checkable if
every example reports the same metrics on the same questions against the same corpus.

Build it last and you must either retrofit measurement into five existing modules, or measure only the
final one and take the rest on faith.

There is also a behavioural effect: a metric you have to report changes what you build. With
`wastedSlots` printed on every run, chunking becomes a number rather than a detail.

</details>

**2. Why is the contract a `Function` rather than an interface?**

<details>
<summary>Reveal answer</summary>

Three reasons.

The metrics module never imports Spring AI, so a framework upgrade cannot move the numbers — an
interface would drift toward framework types over time.

Examples stay independent: `NaiveRagService` implements nothing and just passes a method reference, so
module 03 can restructure its retrieval path entirely and still satisfy the contract.

And a function is trivially fakeable — testing the harness needs no vector store, model or Spring
context.

The interface would have looked more professional and been strictly worse.

</details>

**3. Why does the pipeline return document ids *with repeats*?**

<details>
<summary>Reveal answer</summary>

Because retrieval returns chunks, and a document with three matching chunks legitimately occupies three
slots. That waste is a real cost and a real signal.

The harness deduplicates internally — a document's rank is its best chunk's rank — but measures the
difference first and reports it as `wastedSlots`. Deduplicate in the pipeline and the number is gone.

On the baseline it is 48 across 54 questions: nearly a third of the entire retrieval budget, and the
clearest single argument for module 02.

</details>

**4. Spring AI ships `RelevancyEvaluator`. Why build anything?**

<details>
<summary>Reveal answer</summary>

Because it measures a different thing. `RelevancyEvaluator` and `FactCheckingEvaluator` grade the
**generated answer** against the retrieved context, using an LLM as judge. They know nothing about
expected document ids and produce no hit@k, MRR, recall or latency.

They are also non-deterministic and cost an LLM call per question, so they cannot run on every commit.

The two are complementary: retrieval can be perfect while the model hallucinates, and an answer can be
right while retrieval got lucky. Retrieval metrics per commit, judge metrics per release.

</details>

**5. Three consecutive `/evaluate` runs give identical numbers. Does that mean the harness is
reproducible?**

<details>
<summary>Reveal answer</summary>

Against a **fixed index**, yes — exactly, to every decimal place.

Across a re-ingest, no. Rebuilding the index from the identical corpus moves MRR by a few thousandths,
because pgvector's HNSW index is approximate and this corpus is full of near-ties by design.

So "reproducible" needs qualifying every time it is said. Lesson 12 measures the noise floor and derives
the rule: ingest once, compare every module against that index, and treat MRR deltas under ±0.01 as
noise.

</details>

---

## Recap

The harness is built second, immediately after the corpus and before the first pipeline, because a claim
that each example beats the last is only checkable when every example reports the same metrics on the
same questions.

Its entire contract is `RetrievalMetrics.measure(name, Function<String, List<String>>)` — a JDK type,
not a new interface — which keeps Spring AI out of the instrument, keeps the examples independent, and
makes the harness testable with a lambda.

The function returns document ids in rank order **with repeats**, because the repeats are the
`wastedSlots` measurement.

It measures retrieval and not answer quality, because retrieval metrics are deterministic, cheap and
attributable. Spring AI's `Evaluator` covers the other half with an LLM judge, and you want both at
different frequencies — which is also why the module is not called `rag-eval`.

You have a baseline. Next, what its four numbers actually mean.

**Next:** [Lesson 11: hit@k, MRR, recall@k](11-the-four-metrics.md)
