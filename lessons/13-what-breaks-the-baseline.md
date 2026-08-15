# Lesson 13: What Breaks the Baseline

> **Part 4: What's Next**

---

## What you'll learn

- What each remaining module has to prove, and which number it has to move
- Which Spring AI 2.0 components do the work, and where they moved to
- Why module 04 is supposed to change nothing
- How to extend this lab without producing numbers that lie

---

## A note before you start

**Modules 02 through 05 are not built.** They are listed in the repository's `pom.xml` and have a
`README.md` each, and that is all.

This lesson does not walk you through code that does not exist. It does something more useful: for each
module, it states the problem from the measured baseline, names the Spring AI components involved, and
fixes **in advance** what number the module has to move to justify itself. That is the part that is easy
to skip and expensive to skip, and having it written down before you start is the difference between
building an improvement and building a change.

Everything here is grounded in the measurements you took in Lesson 12. If you build one of these, you
have a target and a noise floor already.

---

## Where the baseline stands

```
hit@k     0.907      MRR  0.861–0.870      recall@k  0.898
p50 623ms / p95 1587ms
48 of 162 retrieval slots wasted
9 of 54 questions retrieve an API removed in Spring Security 6
5 outright misses
```

Three diagnosed problems, in order of how cheaply they can be fixed:

| Problem | Evidence | Fix | Metric |
|---|---|---|---|
| One document occupies several slots | 48 wasted slots | Structure-aware chunking | hit@k |
| Deprecated documents rank alongside current ones | 9 of 54 questions | Metadata filter, reranking | MRR |
| Compound questions match neither half well | `q-two-chains` | Query decomposition | hit@k |

---

## 02 — Ingestion and chunking

**The problem.** `TokenTextSplitter` counts to 300 tokens and cuts at the next sentence end. It has no
concept of a heading, a section or a code block. Lesson 07 found the consequences in your own data: a
chunk beginning `Origin())); ``` ` — cut through the middle of a code block — and a 148-character orphan
fragment that is a plausible match for questions its parent document does not answer.

**The move.** Split on document structure instead of token count. The corpus is Markdown, so headings
are an obvious boundary: one chunk per section, with the heading text prepended so the chunk carries its
own context into the embedding.

That last detail is worth stating, because Lesson 02's exercise 4 pointed at it. The titles separate the
trap pairs more cleanly than the bodies do — `"Configuring OAuth2 Login in Spring Security"` versus
`"Setting Up OAuth2 Login with WebSecurityConfigurerAdapter"`. Prepending the heading to each chunk is
close to free and may move the numbers on its own.

**What to compare.** At least three splitters over the identical corpus:

- `TokenTextSplitter` at 300 tokens — the baseline
- `TokenTextSplitter` at 800 tokens — does bigger simply mean fewer wasted slots, and what does
  embedding dilution cost?
- A structure-aware splitter — one chunk per Markdown section

**The trap to avoid.** Chunking changes the index by definition, so each variant needs **its own
table** (`table-name: vector_store_chunk_800`, and so on) with module 01's index left intact. Evaluate
all of them in one session. Re-ingesting module 01 to "refresh" it destroys the comparison.

**What it has to prove:**

| Metric | Target |
|---|---|
| wasted slots | Well below 48 of 162 |
| hit@k | Above 0.907 |
| MRR | Not required to move — and any move under ±0.01 is noise |

If wasted slots fall and hit@k does not rise, that is a real and interesting result: it means the
duplicate chunks were never displacing anything useful. Report it rather than burying it.

---

## 03 — Retrieval tuning

**The problem.** 9 of 54 questions retrieve a document describing an API removed in Spring Security 6,
and `q-enable-method-security` ranks the deprecated document **first** by 0.0022. Lesson 02 established
that no better embedding model fixes this, because the distinguishing information is not in the body
text.

**Three moves, in increasing order of cost.**

**Metadata filtering.** The information is right there in the `source` field —
`spring-security-5.x` versus `spring-security`. A `filterExpression` excluding the former is nearly
free, since Lesson 03 showed pgvector does the filter and the vector search in one statement.

The honest objection, which the module has to address: this is *cheating on this corpus*. It works
because someone tagged the documents correctly. Real corpora arrive untagged, and the interesting
question is where the tag comes from — a metadata extraction pass at ingestion, a publication date, a
source system. Lesson 12's exercise 3 asked you to compute the upper bound this can achieve; that number
is what makes the case for or against building it.

**Hybrid search.** Combine vector similarity with keyword matching (Postgres full-text search, or BM25)
and fuse the two rankings. Lesson 02 showed each failing on its own — `grep` returned *only* the
deprecated document for the client-secret question, while vector search returned both nearly tied.
Whether their errors are uncorrelated enough to help is an empirical question, and this is the module
that answers it.

**Reranking.** Retrieve 20 cheaply, score those 20 with something more accurate — a cross-encoder, or
the LLM itself — and keep the best 3. This is the standard answer to "the right document is retrieved
but ranks badly", which is exactly the hit@k-versus-MRR gap.

It is also the expensive one. Watch p95: an LLM-based reranker adds a model call to every query, and
Lesson 12's exercise 5 asked at what latency the improvement stops being worth it.

**What it has to prove:**

| Metric | Target |
|---|---|
| MRR | Above 0.870 **by more than 0.01** |
| hit@k | Must not fall — a filter that drops real answers is a regression |
| p95 | Report it. An improvement that triples latency is a trade-off, not a win |

---

## 04 — Modular RAG

**The problem.** None. That is the point, and it makes this the most misunderstood module in the
repository.

Modules 01 through 03 hand-roll their pipelines. Spring AI 2.0 ships the same pipeline as composable
components, and module 04 rebuilds module 03 out of them.

**Where they live.** The modular RAG components are in the `spring-ai-rag` artifact under
`org.springframework.ai.rag.*`:

| Package | Stage |
|---|---|
| `preretrieval.query.transformation` | Rewrite, expand or decompose the question |
| `retrieval.search` | Retrieve documents |
| `postretrieval.document` | Rerank, filter, compress |
| `generation.augmentation` | Assemble the final prompt |

`RetrievalAugmentationAdvisor` composes them, and it is the grown-up sibling of the
`QuestionAnswerAdvisor` you used in Lesson 08 — same position in the call, far more control over each
stage.

**What it has to prove:** **parity.** Same corpus, same questions, same `k`, same models, same logic,
therefore the same numbers as module 03.

If the numbers differ, one of the two implementations is doing something you did not intend, and finding
out which is the entire value of the exercise. That is a rare and genuinely useful kind of test: two
independent implementations of the same specification, checked against each other.

**The bonus.** `preretrieval.query.transformation` is where `q-two-chains` gets fixed. *"How do I use
JWT for /api and a login form for everything else?"* is a compound question whose embedding averages two
topics and matches each single-topic document better than the combined one. Decomposing it into two
queries and merging the results is a framework component away — and it moves hit@k, so it is separable
from the parity check.

---

## 05 — Conversational RAG

**The problem.** Everything so far assumes one question with no history. Real users say *"how do I
configure that?"* after three turns, and *"that"* is unresolvable in isolation.

Lesson 01 established the mechanism: a model has no memory, so history is text somebody concatenated
into the prompt. Naive concatenation breaks retrieval in a specific way — you embed the whole
conversation, and the embedding drifts toward whatever was discussed most rather than what is being
asked now.

**The move.** Two pieces, and they are separable.

**Chat memory** stores turns and replays them into the prompt. Spring AI ships this.

**History-aware query rewriting** turns *"how do I configure that?"* plus context into *"how do I
configure OAuth2 login in Spring Security?"* — a standalone question — and retrieves with **that**. This
is a `preretrieval.query.transformation` component, and it is the piece that actually protects
retrieval.

**What it has to prove.** This is the module that cannot reuse the benchmark, and saying so is the
important part. 54 single-turn questions cannot measure multi-turn retrieval.

It needs **a new question set**: conversations, each with a final turn whose `expectedDocumentIds` are
known. The natural shape is an `EvalConversation` record alongside `EvalQuestion` in `rag-corpus`, and
the metric to compute is hit@k and MRR on the final turn.

Do not report module 05's numbers next to modules 01–04's. Different question set, different
measurement, not comparable — and a table that puts them in adjacent rows is a table that lies.

---

## Beyond the numbered modules

Listed in the repository's roadmap so the shape is clear, not scaffolded so the repo looks busy:

**Secure RAG.** PII handling and authorisation-aware retrieval. Lesson 09 noted that an unauthenticated
upload endpoint means whoever can write to your index controls what your model reads. The retrieval-side
half is a `filterExpression` derived from the caller's permissions.

**Multi-tenant RAG.** Tenant isolation via a per-request `filterExpression` supplier. The `origin` tag
from Lesson 09 is a one-tenant rehearsal for exactly this mechanism.

**Observability.** The OTel wiring is stubbed in every `application.yml` and needs a collector. Note
Lesson 06's warning: `OtlpMeterRegistry` publishes to `localhost:4318` whether or not you configured it.

**Agentic RAG.** Retrieve, evaluate what came back, decide whether to retrieve again. This is where
Spring AI's `Evaluator` (Lesson 10) moves from measurement into the pipeline itself — the judge becomes
a control-flow decision rather than a report.

---

## Rules for extending this lab

If you build any of the above, four rules keep the numbers honest.

**One index per configuration, and never re-ingest the baseline.** Each variant gets its own
`table-name`. Module 01's index stays exactly as it was measured.

**Quote the noise floor with every delta.** MRR moves ±0.01 across re-ingests on this corpus. Any claim
smaller than that is not a claim.

**Say which metric you targeted before you measure.** Chunking targets hit@k and wasted slots; ranking
targets MRR. Deciding afterwards which number to quote is how a change that did nothing gets written up
as a success.

**Report regressions.** A module that improves MRR and costs 400ms of p95 has a trade-off, and the
trade-off is the finding. A module that improves nothing is also a finding — "structure-aware chunking
did not help on this corpus" is genuinely useful, and much rarer in public than it should be.

---

## Try it yourself

1. Build the cheapest thing in this whole list: prepend each Markdown heading to its chunk's text at
   ingestion, into a new table. Evaluate. That is a handful of lines, and Lesson 02 exercise 4 suggests
   it may move the numbers on its own.

2. Compute module 03's upper bound before building it, using Lesson 12 exercise 3: strip every
   deprecated document from the baseline's results and recompute hit@k and MRR. If the ceiling is low,
   the module is not worth building in that form — and knowing that costs you ten minutes instead of a
   weekend.

3. Write five conversations for module 05, each three turns, with the final turn's expected documents.
   Then try answering the last turn with the current single-turn pipeline. How many miss? You have just
   built the case for the module and its benchmark in one go.

4. Take `q-two-chains` and decompose it by hand into two questions. Retrieve for each, merge the
   results, and see whether `multiple-filter-chains` surfaces. That is query decomposition, tested in
   `psql`, before any framework component is involved — the same method Part 1 used throughout.

---

## Recap

The baseline diagnosed three problems and each one has an owner.

Fixed-size chunking wastes 48 of 162 slots — module 02, structure-aware splitting, watch hit@k and the
wasted count. Deprecated documents rank alongside current ones on 9 of 54 questions — module 03,
metadata filtering and reranking, watch MRR and require more than 0.01. Compound questions match neither
half — query decomposition, available as a `preretrieval` component in module 04.

Module 04 is meant to change nothing: it rebuilds module 03 from Spring AI's own components, and any
difference means one of them is wrong. Module 05 needs a new benchmark entirely, because 54 single-turn
questions cannot measure multi-turn retrieval — and its numbers must not be tabled next to the others.

And the four rules that keep it honest: one index per configuration, quote the noise floor, name your
target metric first, report regressions.

---

## You've finished the course

You started by calling an embedding API with `curl` and ranking documents with an `ORDER BY`. You built
a corpus designed to fail, a measurement harness that runs before there is anything to measure, and a
RAG pipeline whose every answer arrives with the chunks that produced it.

Then you measured it honestly — including measuring how much it varies when nothing changes, which is
the step almost every RAG write-up skips.

The most valuable thing here is not the pipeline. It is that you can now say **"this change improved
retrieval"** and defend it: with a metric that matches the kind of change, a delta that exceeds a noise
floor you measured yourself, and a per-question breakdown showing which questions moved.

That sentence is rarer than it should be.

**Back to:** [The course index](README.md) · [The repository](../README.md)
