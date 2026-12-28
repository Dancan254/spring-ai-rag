[![Spring AI RAG. Better answers, proved with numbers. A measured lab.](docs/images/banner.png)](lessons/README.md)

<div align="center">

**Learn RAG with Spring AI, and measure every improvement.**<br>
Same documents, same 54 questions, same scoring for every version, so you can see what really helps.

### [Start the lessons →](lessons/README.md)

[The path](#the-path) · [The score to beat](#the-baseline) · [Run it](#running) · [Design notes](#design-notes)

</div>

**RAG** (retrieval-augmented generation) means finding the right documents first, then letting the model answer from them. If the wrong documents come back, the answer is wrong too. That's the part this lab measures.

## The path

![Five modules: naive RAG, which is built, then ingestion and chunking, retrieval tuning, modular RAG and conversational RAG, which are planned.](docs/images/roadmap.png)

**The first module is built and measured. The other four are planned.** There are also [14 lessons](lessons/README.md) that take you from "what is RAG?" to reading the results.

| Module | What it covers | Status |
|---|---|---|
| `rag-corpus` | The shared knowledge base and evaluation questions | built — 24 docs, 54 questions |
| `rag-retrieval-metrics` | The measurement harness — hit@k, MRR, recall, latency | built |
| `01-naive-rag` | The baseline pipeline, and why it fails | built — **the baseline below** |
| `02-ingestion-and-chunking` | Splitter comparison on the same corpus | not built |
| `03-retrieval-tuning` | Metadata filtering, hybrid search, reranking | not built |
| `04-modular-rag` | `RetrievalAugmentationAdvisor` — the framework's own pipeline | not built |
| `05-conversational-rag` | Chat memory and history-aware query rewriting | not built |

## The baseline

Everything after this has to beat it. `01-naive-rag`, 54 questions, top-3:

| hit@k | MRR | recall@k | p50 | p95 | wasted slots |
|---|---|---|---|---|---|
| 0.907 | 0.861 – 0.870 | 0.898 | 623ms | 1587ms | 48 / 162 |

```bash
curl -s -X POST localhost:8081/evaluate | jq
```

Two numbers to aim at. **48 of 162 retrieval slots** go to a document already in the list — fixed-size
chunking finding the same document three times. And **9 of 54 questions** retrieve a Spring Security
5.x document describing an API that no longer exists, because the deprecated document and the correct
one use the same words.

Both are chunking and ranking problems, which is precisely what 02 and 03 are for.

**Before quoting a delta, read the noise floor section in `rag-retrieval-metrics/README.md`.** Against
a fixed index the harness is exactly reproducible, but re-ingesting moves MRR by a few thousandths —
pgvector's HNSW index is approximate and this corpus is deliberately full of near-ties. Ingest once,
compare every module against that index, and treat MRR changes under ±0.01 as noise.

## Running

```bash
docker compose up -d                       # pgvector on :5433
mvn install                                # once, so the shared modules resolve

export AZURE_OPENAI_API_KEY=...
export AZURE_OPENAI_ENDPOINT=https://<your-resource>.cognitiveservices.azure.com/
export AZURE_OPENAI_CHAT_DEPLOYMENT=<your-chat-deployment>
export AZURE_OPENAI_EMBEDDING_DEPLOYMENT=<your-embedding-deployment>

mvn -pl 01-naive-rag spring-boot:run

curl -s localhost:8081/ask -H 'content-type: application/json' \
  -d '{"question":"How do I configure OAuth2 login in Spring Security?"}' | jq
```

Ports run 8081–8085 in module order, so you can have several up at once and compare.

Secrets are read from the environment and nowhere else, so use whichever mechanism you prefer —
`export`, a `.env` file, direnv, Vault. `.envrc.example` is included as one option, not a requirement.

## Roadmap

Not built. Listed so the shape of the thing is clear, not scaffolded so the repo doesn't look
abandoned:

- **Secure RAG** — PII handling, authorization-aware retrieval
- **Multi-tenant RAG** — tenant isolation via a per-request `filterExpression` supplier
- **Observability** — the OTel wiring is stubbed in each `application.yml`; needs a collector
- **Agentic RAG** — retrieve, evaluate, decide whether to retrieve again

## Design notes

**No `common/` module.** Duplication between examples is deliberate — each one should be
readable on its own, and the right abstraction isn't obvious until five of them exist.
`rag-corpus` and `rag-retrieval-metrics` are shared *data* and *measurement*, not shared framework
code, and neither one imports Spring AI.

**No tests.** This is a lab, not a product.

## Built with

| | |
|---|---|
| Java | 25 |
| Spring Boot | 4.1.0 |
| Spring AI | 2.0.0 |
| Vector store | pgvector (Postgres 17) |
| Models | Azure OpenAI — `gpt-4.1`, `text-embedding-3-large` (shortened to 1536) |

Spring AI 2.0.0 is built against Boot 4.1.0, so those two move together.

## License

[MIT](LICENSE). The Spring Security documents under `rag-corpus` are original text written for this
lab, not copied from the Spring documentation, so they carry the same licence as the code.

## Who made this

**Ian Dancan** ([@your_javaguy](https://www.youtube.com/@your_javaguy)), a backend engineer in Nairobi who teaches Java and Spring Boot.
