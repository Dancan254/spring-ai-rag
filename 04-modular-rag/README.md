# 04 — Modular RAG

## What problem does this solve?

Nothing new — and that is the lesson. 01–03 hand-rolled a pipeline. Spring AI already ships one,
and every stage you built by hand maps onto a named component of
`RetrievalAugmentationAdvisor`.

Building it the hard way first is deliberate: you can't judge a framework abstraction until you
know what it's abstracting. Now you do.

```
                    RetrievalAugmentationAdvisor
                                │
        ┌───────────────┬───────┴───────┬───────────────┐
   QueryTransformer  QueryExpander  DocumentRetriever  DocumentJoiner
        │                                                   │
        └──────────────► DocumentPostProcessor ─────────────┘
                                │
                          QueryAugmenter
                                │
                               LLM
```

| You built in… | Spring AI calls it |
|---|---|
| 03 query rewriting | `QueryTransformer` — `RewriteQueryTransformer`, `CompressionQueryTransformer`, `TranslationQueryTransformer` |
| 03 multi-query | `QueryExpander` — `MultiQueryExpander` |
| 01/03 retrieval | `DocumentRetriever` — `VectorStoreDocumentRetriever` |
| 03 hybrid merge | `DocumentJoiner` — `ConcatenationDocumentJoiner` |
| 03 reranking | `DocumentPostProcessor` |
| 01 prompt stuffing | `QueryAugmenter` — `ContextualQueryAugmenter` |

## How does it work?

Rebuild 03's best configuration as one advisor, confirm the numbers match, then start swapping
components — that's the payoff for the abstraction.

Note `ContextualQueryAugmenter.allowEmptyContext(...)`: default `false` means the model is told
to refuse when nothing was retrieved. That is usually what you want in production and is the
single cheapest hallucination guard in the whole repo.

## What Spring AI APIs are used?

- `RetrievalAugmentationAdvisor.builder()` — `org.springframework.ai.rag.advisor`
- The component interfaces above, all under `org.springframework.ai.rag.*`
- `QuestionAnswerAdvisor` kept alongside for an A/B against the simple path
- `Advisor` ordering — advisors compose, and order changes behaviour

## How do I run it?

```bash
docker compose up -d
export OPENAI_API_KEY=sk-...
mvn install                                # once, so the shared modules resolve
mvn -pl 04-modular-rag spring-boot:run
```

## What should I observe/measure?

**The numbers should match 03.** If they don't, you've misunderstood one of the components, and
finding out which is the most valuable thing this module can teach you.

Then measure what the hand-rolled version couldn't do cheaply: swap the retriever for a filtered
one per request, chain two transformers, drop the post-processor. Composition speed is the
metric here, not MRR.

## To build

- [ ] `config/` — the advisor assembled from components, as beans
- [ ] `service/` — 03's best config expressed as an advisor
- [ ] `controller/` — `POST /ask`, `POST /evaluate`, and an A/B against `QuestionAnswerAdvisor`
