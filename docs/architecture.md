# Architecture

Notes that span examples. Anything specific to one module belongs in that module's README —
this file exists so the two don't compete for source of truth.

## Module graph

```
rag-corpus  ──► rag-retrieval-metrics
     │             │
     └──────┬──────┘
            ▼
   01 · 02 · 03 · 04 · 05
```

`rag-corpus` and `rag-retrieval-metrics` are plain Java. Neither imports Spring or Spring AI, so a
Spring AI version bump can never break the corpus or the metrics — which matters, because the metrics
are the only thing making cross-example comparison meaningful.

The examples do **not** depend on each other. Each is a standalone Boot app.

## Why evaluation comes second

The repo's claim is that each example beats the previous one. That claim is only checkable if
every example reports the same metrics on the same questions, which means the harness has to
exist before the first example, not after the last.

Retrieval metrics only, for now: they're deterministic, free, and fast. Answer-quality metrics
(groundedness, relevance) need an LLM judge — non-deterministic and billed per run.

Spring AI already ships that judge: `RelevancyEvaluator` and `FactCheckingEvaluator`, both
implementing `org.springframework.ai.evaluation.Evaluator`. They grade a generated answer against the
retrieved context and know nothing about expected document ids, so they complement this module rather
than replacing it. Retrieval metrics per commit, judge metrics per release.

That naming distinction is the reason this module is not called `rag-eval`.

## Metrics

| Metric | Question it answers | Moves when |
|---|---|---|
| hit@k | Did the right document come back at all? | chunking or the index changes |
| MRR | How high did it rank? | reranking or query rewriting changes |
| recall@k | How much of the expected context came back? | k or the retriever changes |
| p50 / p95 latency | What did it cost? | anything that adds a model call |

A change that moves none of these didn't improve retrieval, whatever it did to the vibes.

## Version coupling

Spring AI 2.0.0 is compiled against Spring Boot 4.1.0. Bump them together, and check the
Spring AI release notes before bumping Boot alone.

Two moves in Spring AI 2.0 that break 1.x code and cost time to rediscover:

- `QuestionAnswerAdvisor` left core for its own artifact — `spring-ai-vector-store-advisor`,
  package `org.springframework.ai.chat.client.advisor.vectorstore`
- The modular RAG components live in `spring-ai-rag` under `org.springframework.ai.rag.*`
  (`preretrieval.query.transformation`, `retrieval.search`, `postretrieval.document`,
  `generation.augmentation`)
- `QuestionAnswerAdvisor`'s constructor is package-private — `QuestionAnswerAdvisor.builder(store)`
  is the only way in. It stashes what it retrieved under the `RETRIEVED_DOCUMENTS` context key,
  readable via `.call().chatClientResponse().context()`.

## Azure OpenAI has no starter in Spring AI 2.0

`spring-ai-starter-model-azure-openai` stopped at `1.0.0`. It is **not** in the 2.0.0 BOM, and it is
not in Maven Central at 2.0.0 — this is the first thing that breaks when following a 1.x Azure guide.

Azure is now a mode of the ordinary OpenAI starter. `AbstractOpenAiProperties` — the shared parent of
`spring.ai.openai`, `spring.ai.openai.chat`, and `spring.ai.openai.embedding` — carries
`microsoftFoundry`, `deploymentName`, and `microsoftFoundryServiceVersion`. So:

- the provider selector still reads `spring.ai.model.chat: openai`
- `microsoft-foundry: true` plus `base-url` points it at the Azure resource
- routing is by `deployment-name`, not `model`
- `resolveCommonProperties(common, specific)` merges the shared `spring.ai.openai` block with the
  per-model block, so connection settings go once at the top and deployments go per model

Both the flat form (`spring.ai.openai.chat.model`) and the nested one
(`spring.ai.openai.chat.options.model`) bind in 2.0.

Credentials and the endpoint are environment variables, never literals in `application.yml` — the repo
is screen-shared during workshops.

Embedding width is part of the pgvector **column**, not the query. Changing embedding model means
changing `dimensions` and using a different `table-name`; the two cannot share a table, and the
mismatch only shows up at insert time, not at startup.

**pgvector's HNSW index is capped at 2000 dimensions.** `text-embedding-3-large` returns 3072, so the
obvious configuration fails at schema creation with `column cannot have more than 2000 dimensions for
hnsw index`. The v3 models can emit shortened embeddings, so set
`spring.ai.openai.embedding.dimensions: 1536` and keep the index rather than dropping to a flat scan.
Any example that switches embedding model has to re-check this.

## Observability

Per the house rule, `spring-boot-starter-opentelemetry` is in every example. Two things about it
that bite:

- Sampling defaults to `0.1`. It's set to `1.0` explicitly in every `application.yml` — at the
  default, 90% of traces vanish and you debug the wrong thing.
- There are **two** config prefixes because there are two export paths: metrics go through
  Micrometer's registry (`management.otlp.metrics.export.url`), traces and logs through the OTel
  SDK (`management.opentelemetry.tracing.export.otlp.endpoint`). Both are stubbed and commented
  out in each `application.yml`.
- Commenting them out does **not** disable export. `OtlpMeterRegistry` defaults to
  `http://localhost:4318/v1/metrics` and starts publishing every 60s regardless — the startup log
  says so plainly. If a collector happens to be listening on 4318 it will quietly receive this
  repo's metrics; if not, the pushes fail in the background. Set the URL to disable it deliberately
  rather than assuming silence.

The starter exports; it does not instrument. It only sees what Micrometer already instrumented.
