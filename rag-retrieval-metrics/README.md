# rag-retrieval-metrics

Retrieval metrics, not answer evaluation. Spring AI's `Evaluator` does the latter; see below for why
these are different jobs.

The measurement harness. This is the module that makes the repo a lab instead of a tutorial
series — every example reports through it, so each one produces a number you can compare to
the previous example's number.

Build this **second**, right after `rag-corpus` and before `01-naive-rag`. If it arrives late,
examples 01–04 have no way to demonstrate they improved anything.

## Scope

Retrieval metrics only, and deliberately so: they are deterministic, free, and fast. Answer
quality (groundedness, relevance) needs an LLM judge, which is non-deterministic and costs
money on every run — leave a seam for it, don't build it yet.

## The contract

Keep it a plain `java.util.function.Function` rather than a new interface. An example passes a
function from question to retrieved document ids in rank order; the harness does the rest.

```java
RetrievalReport report = RetrievalMetrics.measure("01-naive-rag", question -> List.of("doc-id", ...));
```

## Built

- [x] `RetrievalMetrics.measure(String pipelineName, Function<String, List<String>> retrieve)`
      — runs every question in the corpus, times each call
- [x] `RetrievalReport` / `QuestionResult` — per-question results plus the aggregates
- [x] Metrics: **hit@k**, **MRR**, **recall@k**, **p50/p95 latency**
- [x] `ReportPrinter` — console table plus the full list of misses
- [ ] Answer quality — see below, Spring AI already ships the judge

## This is not Spring AI's `Evaluator`, and it does not replace it

Spring AI 2.0 ships `org.springframework.ai.evaluation.Evaluator` with two implementations in
`org.springframework.ai.chat.evaluation`:

- `RelevancyEvaluator` — is the answer relevant to the question, given the retrieved context?
- `FactCheckingEvaluator` — is the answer actually supported by that context?

Both are built from a `ChatClient.Builder`, because both are LLM-as-judge. They grade the **generated
answer**:

```java
var evaluator = RelevancyEvaluator.builder().chatClientBuilder(builder).build();
var response = evaluator.evaluate(new EvaluationRequest(question, retrievedDocuments, answer));
response.isPass();
response.getScore();
```

They know nothing about expected document ids, and produce no hit@k, MRR, recall or latency.

| | measures | deterministic | cost per question |
|---|---|---|---|
| `rag-retrieval-metrics` | retrieval | yes | one embedding call |
| Spring AI `Evaluator` | generation | no | one LLM call |

Different questions, and you want both: retrieval can be perfect while the model still hallucinates,
and an answer can be right while retrieval got lucky. Retrieval metrics are cheap enough to run on
every commit; judge metrics are billed and non-deterministic, so they belong on a nightly or
pre-release run.

`FactCheckingEvaluator.forBespokeMinicheck(...)` is worth knowing about — it targets a small dedicated
fact-checking model rather than a general LLM, which makes the judge considerably cheaper to run often.

## Chunks are not documents

A pipeline hands back document ids in rank order, one per retrieved **chunk**, so the same document
appears several times when its chunks all match. The harness deduplicates keeping first occurrence — a
document's rank is its best chunk's rank — and reports the difference as `wastedSlots`.

That number is worth watching on its own. On the `01-naive-rag` baseline it is **48 across 54
questions**: nearly a third of all retrieval slots spent re-finding a document already in the list.
Fixing chunking should move it toward zero.

## Baseline

`01-naive-rag`, 54 questions, top-3, `text-embedding-3-large` shortened to 1536:

| hit@k | MRR | recall@k | p50 | p95 |
|---|---|---|---|---|
| 0.907 | 0.861 – 0.870 | 0.898 | 623ms | 1587ms |

MRR is quoted as a range on purpose — see the noise floor below.

## The noise floor — read this before comparing anything

Against a **fixed index**, the harness is exactly deterministic: repeated runs give identical numbers
to every decimal place.

Across a **re-ingest**, MRR moves. Rebuilding the index from the same 24 documents three times gave:

| ingest | hit@k | MRR | recall@k |
|---|---|---|---|
| 1 | 0.907 | 0.870 | 0.898 |
| 2 | 0.907 | 0.867 | 0.898 |
| 3 | 0.907 | 0.861 | 0.898 |

Identical corpus, identical questions, identical model. **hit@k and recall@k never moved at all**;
MRR ranged over 0.009, because a handful of questions changed rank by one position while staying
inside the top 3.

It is worth knowing exactly why, because the obvious suspect is innocent:

- **Embeddings are deterministic.** Embedding the same sentence twice returns byte-identical vectors.
  Verified, not assumed.
- **pgvector's HNSW index is approximate.** A rebuilt graph can return near-ties in a different order,
  and this corpus is full of near-ties by design. For `q-enable-method-security` the top two chunks
  sit **0.0022** apart:

  ```
  method-security-deprecated   0.5756
  method-security              0.5734
  ```

  Two documents that close can swap on any rebuild, and swapping them moves that question's reciprocal
  rank from 1.0 to 0.5.

**The practical rules:**

1. Ingest once, then evaluate every module against **that** index. Re-ingesting between modules
   compares two things that were never measured the same way.
2. Treat an MRR delta under **±0.01** as noise — that is the observed spread over three rebuilds of
   identical data. A real reranking improvement is worth far more; if yours isn't, it didn't work.
3. `hit@k` and `recall@k` are robust to this, because they only ask whether a document is in the top k,
   not where.

This is not a flaw in the harness. It is what "approximate nearest neighbour" means, and any lab
claiming measured improvements needs to know its own noise floor before quoting a delta.

## Reading the numbers

**hit@k and MRR answer different questions.** Push the right document from rank 3 to rank 1 and hit@k
does not move at all; MRR does. Retrieve a document that was previously absent and hit@k moves. That is
why both are reported.

**recall@k only says something when a question expects more than one document.** With a single expected
document it is arithmetically identical to hit@k. Three questions in the corpus expect two documents
each, which is what keeps the column honest — one of them currently scores 0.5.

**Sample size decides what a delta means.** At 54 questions one question flipping moves hit@k by about
1.9 points, so a two-point improvement is noise and a ten-point improvement is real. At six questions
one flip was worth 17 points and no delta meant anything.

## What to watch

MRR is the one that moves when you add reranking; hit@k is the one that moves when you fix
chunking. If a change improves neither, it didn't improve retrieval.
