# 01 — Naive RAG

## What problem does this solve?

None, yet. This is the baseline — the pipeline everyone builds first, and the one the rest of
the repo exists to beat. Its job is to produce the **first number**, so every later example has
something to be measured against.

```
Question → embed → top-K vector search → stuff into prompt → LLM → answer
```

## How does it work?

Ingest the corpus with no chunking strategy worth the name (fixed-size splits), embed it, write
it to pgvector, then retrieve top-3 and hand whatever comes back to the model.

The interesting part is what that retrieves. Ask *"How do I configure OAuth2 login in Spring
Security?"* and top-3 returns the correct document, the one describing the **deprecated**
approach, and a generic authentication overview. The model has no way to tell them apart, so
the answer is confidently wrong.

## What Spring AI APIs are used?

- `TokenTextSplitter` — naive fixed-size chunking
- `TikaDocumentReader` — PDF/Word/HTML/text extraction for uploads
- `VectorStore` (pgvector) — `add()` and `similaritySearch()`, with a metadata `filterExpression`
  to keep evaluation on the benchmark corpus
- `QuestionAnswerAdvisor` — the one-line RAG advisor
  (`org.springframework.ai.chat.client.advisor.vectorstore`, its own module in Spring AI 2.0)
- `ChatClient`

## How do I run it?

```bash
docker compose up -d                       # pgvector on :5433
mvn install                                # once, so the shared modules resolve
```

**With Azure OpenAI** (the default):

```bash
export AZURE_OPENAI_API_KEY=...
export AZURE_OPENAI_ENDPOINT=https://<your-resource>.cognitiveservices.azure.com/
export AZURE_OPENAI_CHAT_DEPLOYMENT=<your-chat-deployment>        # optional, defaults to gpt-4.1
export AZURE_OPENAI_EMBEDDING_DEPLOYMENT=<your-embedding-deployment>  # optional

mvn -pl 01-naive-rag spring-boot:run
```

**Use whatever secret handling you like** — plain `export`, a `.env` file, your shell profile, a
password manager, Vault. The application only reads environment variables, so any of them work.

`.envrc.example` is there if you happen to use [direnv](https://direnv.net): copy it to `.envrc`, run
`direnv allow`, and it reads `~/.config/ai/azure-openai.env`. That is one option, not a requirement.
The only rule that matters is that the credential never lands in a file you commit.

Nothing secret lives in `application.yml` — every Azure value is an environment variable, so the repo
stays safe to push and to screen-share.

Forget one and the app refuses to start with a message that names it, rather than the
`URISyntaxException: Illegal character in path at index 1` you get otherwise:

```
ERROR --- c.y.r.naive.config.RequiredEnvironment :
Cannot start: Azure OpenAI is not configured.

  missing:  spring.ai.openai.base-url   (set AZURE_OPENAI_ENDPOINT)
```

That check is `config/RequiredEnvironment`. It listens for `ApplicationEnvironmentPreparedEvent` —
after property sources load, before any bean is created. Both halves of that timing matter: the
failure it prevents happens during bean creation, so an `ApplicationRunner` is far too late; and
reading `System.getenv` from `main` is too early, because it cannot see values supplied by
`application.yml` or a `--spring.ai.openai.api-key=` argument. It checks the **resolved property**, so
it does not care where the value came from.

It also implements `Ordered`, returning `LoggingApplicationListener.DEFAULT_ORDER + 1`. Without that it
runs before logging is configured and the message never appears.

Postgres is on **5433**, not the default 5432, because 5432 is so often already taken.

> **Azure has no starter of its own in Spring AI 2.0.** `spring-ai-starter-model-azure-openai` stopped
> at `1.0.0` and is not in the 2.0.0 BOM. Azure is now a *mode* of `spring-ai-starter-model-openai`,
> switched on with `microsoft-foundry: true` and routed by `deployment-name` instead of `model`. Which
> is why `spring.ai.model.chat` still says `openai` — following a 1.x Azure tutorial here gets you a
> missing-artifact error.

Ingestion runs once and then skips — it counts rows in `vector_store_azure` first, so a restart does
not re-embed and re-bill. Truncate the table to re-ingest.

### Embedding width, and the trap in it

Two `dimensions` settings have to agree, and there is a hard ceiling above them:

```yaml
spring.ai.openai.embedding.dimensions: 1536   # what the model returns
spring.ai.vectorstore.pgvector.dimensions: 1536   # how wide the column is
```

`text-embedding-3-large` returns **3072** by default — and **pgvector's HNSW index refuses anything
over 2000 dimensions**. Configure it naively and startup dies with:

```
ERROR: column cannot have more than 2000 dimensions for hnsw index
```

The v3 embedding models can emit shortened vectors, so the fix is to ask the model for 1536 rather
than to drop the index. That is what `application.yml` does. If you switch to
`text-embedding-3-small` (1536 native) you can delete the embedding `dimensions` line; if you switch
to a model that can't shorten, you have to give up HNSW.

Mismatch between the two numbers fails at **insert** time, not startup — so ingestion gets most of the
way through before it blows up.

## Asking it something

```bash
curl -s localhost:8081/ask -H 'content-type: application/json' \
  -d '{"question":"How do I configure OAuth2 login in Spring Security?"}' | jq
```

The response carries the answer **and the chunks that produced it**:

```json
{
  "question": "How do I configure OAuth2 login in Spring Security?",
  "answer": "...",
  "chunks": [
    { "documentId": "oauth2-login-setup",              "source": "spring-security",     "score": 0.62, "excerpt": "..." },
    { "documentId": "oauth2-login-deprecated-adapter", "source": "spring-security-5.x", "score": 0.61, "excerpt": "..." },
    { "documentId": "authentication-overview",         "source": "spring-security",     "score": 0.58, "excerpt": "..." }
  ]
}
```

**That second chunk is the demo.** Nothing in the pipeline can tell the audience that
`oauth2-login-deprecated-adapter` describes an API removed in Spring Security 6 — the scores are
almost identical, because the two documents *are* almost identical in vector space. The model gets all
three and has no basis to prefer one.

## Uploading your own documents

```bash
curl -s -X POST localhost:8081/documents -F "file=@notes.pdf" | jq
```

```json
{ "documentId": "notes", "filename": "notes.pdf", "chunkCount": 4, "characterCount": 5120 }
```

PDF, Word, HTML, Markdown and plain text all work — `spring-ai-tika-document-reader` sniffs the format
from the bytes. Uploaded documents are chunked by the same `TokenTextSplitter` bean the corpus uses, so
attendees see the real pipeline, not a simplified one. Limit is 10MB.

**Uploads are tagged `origin=upload`, and that tag is what protects the numbers.** `/ask` retrieves from
everything, so an uploaded document answers questions immediately. `/evaluate` filters to
`origin == 'corpus'`, so uploading cannot move the baseline — verified by evaluating before and after
three uploads and getting identical numbers to every decimal.

Without that split the lab quietly breaks: uploaded chunks compete for the top-3 slots, and uploaded
documents have no `expectedDocumentIds`, so they can be retrieved but never scored.

The re-ingest guard counts only `origin='corpus'` rows for the same reason. Counting every row would
let a single upload convince the app the corpus was already ingested, and it would start with no
benchmark data at all.

Known limitation: there is no dedupe. Uploading the same file twice stores it twice under the same
`documentId`. Clear uploads with:

```bash
docker exec rag-postgres psql -U rag -d ragdb -c \
  "delete from vector_store_azure where metadata->>'origin' = 'upload';"
```

## Measuring it

```bash
curl -s -X POST localhost:8081/evaluate | jq
```

Retrieval only — no generation. One embedding call per question instead of a completion, which is what
makes it cheap and deterministic enough to run on every change. **This is the baseline every later
module is measured against:**

```
──────────────────────────────────────────────────────────────────
  01-naive-rag   54 questions
──────────────────────────────────────────────────────────────────
  hit@k     0.907      did the right document come back at all
  MRR       0.861      how high it ranked when it did
  recall@k  0.898      fraction of expected documents returned
  latency   p50 623ms / p95 1587ms
  wasted    48 retrieval slots spent on already-retrieved documents
──────────────────────────────────────────────────────────────────
```

Three things in there are worth stopping on.

**`wasted 48`.** Top-3 is three *chunks*, not three documents. Across 54 questions, 48 of the 162
retrieval slots went to a document that was already in the list — nearly a third of the budget spent
re-finding what it had. That is fixed-size chunking splitting one document into pieces that all match
the same query. It is the single clearest argument for module 02.

**9 of 54 questions retrieved a deprecated document.** Not one lucky demo — a sixth of the corpus
questions pull in an API that was removed in Spring Security 6:

```
q-oauth2-login              → oauth2-login-setup, oauth2-login-deprecated-adapter
q-form-login-fields         → form-login-setup,  form-login-deprecated-adapter
q-preauthorize-self-call    → method-security,   method-security-deprecated
```

The scores are close because the documents genuinely are close — same task, same vocabulary. No prompt
engineering fixes this; the wrong document was in the context before the model saw anything.

**hit@k 0.907 with MRR ~0.865.** The gap between them is the interesting part. Retrieval usually finds
the right document, but not always at rank 1. Chunking work moves hit@k; reranking moves MRR. A change
that moves neither did not improve retrieval, whatever it did to the vibes.

The sharpest single example is `q-enable-method-security` — *"How do I turn on annotation based method
authorization?"* — where the **deprecated** document currently ranks first:

```
method-security-deprecated   0.5756     ← @EnableGlobalMethodSecurity, gone in Spring Security 6
method-security              0.5734
```

Two thousandths of a point between a current API and a removed one. Show that slide before you show
any code.

Note also that MRR has a noise floor across re-ingests — see `rag-retrieval-metrics/README.md`.
Compare modules against one index, and ignore MRR deltas under ±0.01.

The five misses are printed in full by the console report — `q-403-after-login` and `q-two-chains` are
the instructive ones, where the question's vocabulary points at the wrong document entirely.

## Built

- [x] `ingestion/` — read the corpus, split, embed, write to pgvector (guards against re-ingest with a
      row count, so a restart doesn't re-bill you for embeddings)
- [x] `service/` — retrieval + generation via `QuestionAnswerAdvisor`, and the retrieved documents
      pulled back out of the advisor's `RETRIEVED_DOCUMENTS` context key
- [x] `controller/` — `POST /ask`
- [x] `controller/` — `POST /evaluate`, reporting through `rag-retrieval-metrics`
- [x] `controller/` — `POST /documents`, Tika upload tagged `origin=upload`
- [x] `config/RequiredEnvironment` — fail fast, by name, on missing credentials

Two Spring AI 2.0 details worth knowing before you write this from scratch:

- `QuestionAnswerAdvisor`'s constructor is package-private. Use
  `QuestionAnswerAdvisor.builder(vectorStore)`.
- The advisor puts what it retrieved into the response context under
  `QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS`. Without reading that key you can show the audience a
  wrong answer but never *why* it was wrong, which is the entire point of this example.
