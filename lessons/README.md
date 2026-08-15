# Retrieval-Augmented Generation with Spring AI — The Course

A 14-lesson path from "I have heard of embeddings" to a RAG pipeline you can *measure* — the same
corpus, the same 54 questions, and a number at the end that either moved or did not.

**You will not write a line of Java until Lesson 05.**

That is deliberate. Most RAG tutorials open with `QuestionAnswerAdvisor` and a working demo, and you
come away able to copy the code and unable to explain why it returned the wrong document. Here, the
first five lessons happen in `psql` and `curl`. You will call an embedding model by hand, look at the
numbers it returns, store them in Postgres yourself, and rank documents with a SQL operator — before
any Spring annotation appears.

Once you have ranked documents by hand, the framework stops being magic and starts being convenience.

---

## The claim this course makes

Every lesson in Part 3 produces a number. That is the whole point.

"Better chunking improves retrieval" is the kind of sentence that sounds true and cannot be checked.
This course refuses to make it. Instead you build the measurement harness *before* you build anything
worth measuring, run it against a deliberately flawed baseline, and get:

```
hit@k 0.907 · MRR 0.861 · recall@k 0.898 · p50 623ms · 48 wasted slots
```

Every improvement after that has to beat those numbers or admit it did nothing.

---

## How to use this course

Each lesson is self-contained and follows the same shape:

- **What you'll learn** — the three or four things you'll walk away with
- **Why this matters** — the problem the concept solves, *before* the mechanism
- **The concept** — explanation and diagrams
- **Hands-on** — commands or code you run yourself
- **Try it yourself** — an exercise with no answer given
- **Common mistakes** — the ones that actually bite people
- **Check your understanding** — a short quiz with reveal-on-click answers

Work through them in order. Lessons build on each other, and the quizzes assume you did the hands-on
parts.

### Typing it, or reading it

Lessons 00–04 are commands you run — there is nothing to type but `curl` and `psql`.

From Lesson 05 the code lessons work in two modes, and you should pick one deliberately:

**Type it yourself.** Every code block from Lesson 05 onward is preceded by the file path it belongs
at, relative to the repository root, and the blocks together make a complete application — no
fragments, nothing elided, no "and so on". Lesson 06 step 1 creates the module and its package layout;
each lesson after that fills in named files. If you follow every code block in order you end up with a
`01-naive-rag` that compiles and runs.

**Read along instead.** Every file is already in this repository at the path each block names. Open it
beside the lesson and use the prose — the "four decisions worth understanding" sections — as the
explanation of code you are reading rather than writing.

Either way, when something does not work, `diff` your file against the repository's copy at the same
path. That is faster than re-reading the lesson.

### Prerequisites

You should be comfortable with Java and basic Spring Boot (`@Service`, `@RestController`, constructor
injection). You do **not** need any prior experience with embeddings, vector databases, or LLM APIs.

You **do** need access to an OpenAI-compatible chat model and embedding model. This course uses Azure
OpenAI, because that is what the repository is wired for. Lesson 00 covers what to get and how to
prove it works.

---

## The path

```mermaid
flowchart LR
    P0["Part 0<br/>Setup"] --> P1["Part 1<br/>RAG without<br/>a framework"]
    P1 --> P2["Part 2<br/>The baseline<br/>in Spring AI"]
    P2 --> P3["Part 3<br/>Measurement"]
    P3 --> P4["Part 4<br/>What's next"]
```

---

## Part 0 — Setup

| # | Lesson | Time |
|---|---|---|
| 00 | [Prerequisites, pgvector & a model you can call](00-prerequisites-and-pgvector.md) | 20 min |

## Part 1 — RAG Without a Framework

*Four lessons, zero Java. `psql` and `curl` only.*

| # | Lesson | Time |
|---|---|---|
| 01 | [What RAG actually is](01-what-rag-actually-is.md) — retrieval, not memory | 20 min |
| 02 | [Embeddings](02-embeddings-by-hand.md) — turning meaning into 1536 numbers | 30 min |
| 03 | [pgvector by hand](03-pgvector-by-hand.md) — store vectors, ask for neighbours | 30 min |
| 04 | [Top-K is a ranking problem](04-top-k-is-a-ranking-problem.md) — build the trap yourself | 30 min |

## Part 2 — The Baseline in Spring AI

| # | Lesson | Time |
|---|---|---|
| 05 | [The corpus](05-the-corpus-module.md) — why the data module has no framework in it | 25 min |
| 06 | [Wiring Spring AI to Azure OpenAI](06-wiring-spring-ai.md) — and the two traps | 30 min |
| 07 | [Ingestion](07-ingestion-and-chunking.md) — splitting, embedding, and not paying twice | 30 min |
| 08 | [Retrieval & generation](08-retrieval-and-generation.md) — `QuestionAnswerAdvisor` | 30 min |
| 09 | [Uploads](09-uploads-and-metadata.md) — Tika, and the tag that protects your numbers | 25 min |

## Part 3 — Measurement

| # | Lesson | Time |
|---|---|---|
| 10 | [Why the harness comes first](10-why-measure-first.md) | 25 min |
| 11 | [hit@k, MRR, recall@k](11-the-four-metrics.md) — four numbers, four questions | 30 min |
| 12 | [Reading the baseline](12-reading-the-baseline.md) — and finding its noise floor | 35 min |

## Part 4 — What's Next

| # | Lesson | Time |
|---|---|---|
| 13 | [What breaks the baseline](13-what-breaks-the-baseline.md) — the road from 02 to 05 | 20 min |

---

## What you'll have built

```mermaid
flowchart LR
    Q["POST /ask"] --> CC["ChatClient<br/>+ QuestionAnswerAdvisor"]
    CC -->|"embed the question"| E["Azure OpenAI<br/>text-embedding-3-large"]
    CC -->|"top-3"| PG[("pgvector<br/>:5433")]
    PG --> CC
    CC -->|"question + 3 chunks"| LLM["Azure OpenAI<br/>gpt-4.1"]
    LLM --> A["answer + the chunks<br/>that produced it"]

    EV["POST /evaluate"] -->|"54 questions,<br/>retrieval only"| PG
    EV --> M["hit@k · MRR · recall@k<br/>p50/p95 · wasted slots"]
```

A working RAG service over 24 Spring Security documents, an upload endpoint that takes PDFs, and — the
part that matters — an evaluation endpoint that tells you, honestly and reproducibly, how bad it is.

---

## Falling behind, or jumping in?

The finished reference implementation is the repository itself: [`rag-corpus/`](../rag-corpus),
[`rag-retrieval-metrics/`](../rag-retrieval-metrics) and [`01-naive-rag/`](../01-naive-rag). The
[main README](../README.md) covers the architecture and the quick start. Use it to run the thing; use
these lessons to understand it.

Every lesson from 05 onward contains the complete code you need, so you can start from an empty Spring
Initializr project and type your way to the finished baseline. If you get stuck, diff your file against
the one in the repository.

---

## A note on what is and is not built

This course covers `rag-corpus`, `rag-retrieval-metrics` and `01-naive-rag`, which exist and run.
Modules `02` through `05` are on the roadmap and are **not** built yet. Lesson 13 is honest about
that: it describes what each one has to prove and what number it has to move, rather than pretending
to walk you through code that is not there.

---

Ready? **[Start with Lesson 00 →](00-prerequisites-and-pgvector.md)**
