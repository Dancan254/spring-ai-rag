# 03 — Retrieval Tuning

## What problem does this solve?

02 fixed *what* is in the index. This fixes *what comes back out of it*. This is the technical
heart of the repo — the section the "why naive RAG fails" argument is really about.

Three knobs, added one at a time so you can attribute each gain:

```
top-K            → + metadata filter  → + hybrid search  → + reranking
(the 01 baseline)  (drop wrong scope)   (catch exact terms) (fix the ordering)
```

## How does it work?

**Metadata filtering.** The deprecated-config document that poisoned 01 has
`deprecated: true` in its metadata. Filter it out and the failure disappears — no clever
retrieval required. Most "advanced RAG" problems are metadata problems.

**Hybrid search.** Vector search is bad at exact tokens — error codes, class names,
`SecurityFilterChain`. Run keyword search alongside it and merge.

**Reranking.** Retrieve 20, rerank with a cross-encoder, keep 3. Bi-encoders are optimised for
recall at scale; rerankers are optimised for precision on a shortlist. Different jobs.

## What Spring AI APIs are used?

- `SearchRequest.builder().filterExpression(...)` and `FilterExpressionBuilder`
- `VectorStoreDocumentRetriever` with a `filterExpression` supplier — the supplier form is what
  you want once the filter depends on the request (see 04's multi-tenancy note)
- `DocumentPostProcessor` — the reranker seam
  (`BiFunction<Query, List<Document>, List<Document>>`, so a lambda works)
- `DocumentJoiner` / `ConcatenationDocumentJoiner` for merging hybrid results

## How do I run it?

```bash
docker compose up -d
export OPENAI_API_KEY=sk-...
mvn install                                # once, so the shared modules resolve
mvn -pl 03-retrieval-tuning spring-boot:run
```

## What should I observe/measure?

**MRR is the metric that moves here**, especially for reranking — the right document was often
already in the top 20, just sitting at rank 11 where it never reached the prompt.

Measure each knob independently, then together. They are not additive, and finding out that
reranking makes your metadata filter redundant is a genuinely useful result.

Watch latency too. Reranking adds a model call to every query; if it buys 2 points of MRR for
400ms, that is a product decision, not a technical one.

## To build

- [ ] `service/` — one retriever per configuration, switchable
- [ ] `service/` — the reranker as a `DocumentPostProcessor`
- [ ] `controller/` — `POST /compare` across the knob combinations
