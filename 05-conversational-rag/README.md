# 05 — Conversational RAG

## What problem does this solve?

Everything so far assumed one self-contained question. Real users don't ask those.

```
User: How do I configure OAuth2 login in Spring Security?
User: And how do I customise the redirect?
```

Embed that second question on its own and you retrieve documents about redirects in general.
The subject of the sentence lives in the previous turn, and vector search has no idea.

## How does it work?

Two separate concerns that are easy to conflate:

1. **Memory** — the model needs the conversation history to *answer*.
2. **Query rewriting** — the retriever needs a standalone question to *search*. `"And how do I
   customise the redirect?"` has to become `"How do I customise the OAuth2 login redirect in
   Spring Security?"` *before* it reaches the vector store.

Memory alone does not fix retrieval. That's the trap this module exists to spring, and it's
worth building it memory-only first so you can watch it fail.

`CompressionQueryTransformer` is the piece that does the rewriting — it takes history plus the
follow-up and emits a standalone query. It costs an extra LLM call per turn.

## What Spring AI APIs are used?

- `ChatMemory` / `MessageWindowChatMemory` — bounded history
- `MessageChatMemoryAdvisor` — injects history into the prompt
- `JdbcChatMemoryRepository` — history that survives a restart
- `CompressionQueryTransformer` — history-aware query rewriting, fed to 04's advisor
- `conversationId` as the memory partition key

## How do I run it?

```bash
docker compose up -d
export OPENAI_API_KEY=sk-...
mvn install                                # once, so the shared modules resolve
mvn -pl 05-conversational-rag spring-boot:run
```

## What should I observe/measure?

The corpus questions are standalone, so **the existing eval barely moves here** — you need
multi-turn cases. Add a small set to `rag-corpus` shaped as (turn 1, follow-up, expected docs
for the follow-up), and score retrieval on the follow-up only.

Then measure:
- hit@k on follow-ups, **with and without** query rewriting — this is the whole module
- tokens per turn as history grows — the reason memory has to be bounded
- latency cost of the extra rewriting call

## To build

- [ ] `config/` — chat memory, repository, advisor order
- [ ] `service/` — memory-only path and rewriting path, switchable so you can A/B them
- [ ] `controller/` — `POST /chat/{conversationId}`
- [ ] multi-turn cases added to `rag-corpus`
