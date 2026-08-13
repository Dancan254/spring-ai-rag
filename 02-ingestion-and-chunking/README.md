# 02 — Ingestion and Chunking

## What problem does this solve?

Half of 01's bad retrieval is a chunking problem, not a search problem. A chunk that splits
mid-procedure retrieves as garbage no matter how good the embedding model is.

This module is a **comparison harness**, not a demo app: run N splitters over the same corpus
and the same questions, print a table, pick a winner.

## How does it work?

Ingest the corpus once per strategy into separately-named tables (or a `strategy` metadata
field on one table), then run the eval harness against each and compare.

Strategies worth putting in the table:

| Strategy | Why it might win |
|---|---|
| Fixed-size, no overlap | the 01 baseline |
| Fixed-size + overlap | stops mid-sentence truncation |
| Token-aware (`TokenTextSplitter`) | respects the model's actual unit |
| Structure-aware (split on markdown headings) | chunks match how the docs are written |
| Parent-document | embed the small chunk, retrieve the big one |

## What Spring AI APIs are used?

- `DocumentReader` — `TextReader`, `TikaDocumentReader`, `MarkdownDocumentReader`
- `DocumentTransformer` / `TokenTextSplitter`
- `KeywordMetadataEnricher`, `SummaryMetadataEnricher` — metadata written at ingest time is
  what makes 03's filtering possible, so add it here rather than retrofitting later
- `VectorStore.add()`

## How do I run it?

```bash
docker compose up -d
export OPENAI_API_KEY=sk-...
mvn install                                # once, so the shared modules resolve
mvn -pl 02-ingestion-and-chunking spring-boot:run
```

## What should I observe/measure?

**hit@k is the metric that moves here.** If a splitter doesn't change hit@k, it didn't change
anything that matters — don't keep it because the chunks "look nicer."

Also watch chunk count and total embedding cost. A strategy that buys 3 points of hit@k for 4×
the embeddings is a real trade-off, and being able to state it is the point of the module.

## To build

- [ ] `ingestion/` — one ingest path per strategy, tagged with a `strategy` metadata key
- [ ] `service/` — run the harness once per strategy, collect into one report
- [ ] `controller/` — `POST /compare` returning the table
