# Lesson 07: Ingestion — Splitting, Embedding, and Not Paying Twice

> **Part 2: The Baseline in Spring AI**

---

## What you'll learn

- Why documents get split at all, and what you lose in both directions
- What `TokenTextSplitter`'s four settings actually do — and the one it does not have
- How to attach metadata at ingestion, and why the `documentId` is what makes evaluation possible
- Why ingestion must guard against running twice, and where that guard has to look

---

## Why this matters

Ingestion is a loop over 24 files. It is also where you spend money, where you make the single most
consequential retrieval decision in the whole pipeline, and where a careless restart re-bills you.

The consequential decision is **chunking**. Lesson 04 measured what it costs when it goes wrong: 0.59
wasted slots at k=3, rising to 3.37 at k=10, because chunks of one document are each other's nearest
neighbours and crowd out different documents. That waste is created here, at ingestion, by a splitter
choosing where to cut.

This lesson builds the naive version deliberately — fixed-size splitting that ignores document
structure — and then *looks at what it produced*. Not in the abstract: you will query the actual
chunks in your database and find a chunk cut through the middle of a code block, and a 148-character
orphan fragment that is too small to embed meaningfully. Seeing those is what makes module `02`'s
existence obvious rather than theoretical.

---

## Before you start

You need [Lesson 06](06-wiring-spring-ai.md) finished: the application starts, credentials resolve.
Postgres running.

If you want to watch ingestion actually run rather than skip, you need an empty table. Lesson 00 warned
you would want `down -v` exactly twice — this is one of them:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb -c "TRUNCATE vector_store_azure;"
```

Truncating is cheaper than `down -v` because it keeps the extension and the schema. It costs 54
embedding calls to refill.

---

## The concept

### Why split at all?

You could embed each document whole. There are three reasons not to, and they pull in different
directions.

**Embedding dilution.** An embedding is a single point representing an entire text. A 3000-word
document covering client registration, redirect URIs, the principal object and custom user services
gets *one* vector — an average of all four topics, and therefore a good match for none of them. A
question about redirect URIs matches a chunk about redirect URIs far better than it matches a document
that mentions them a quarter of the way through. Precision comes from specificity.

**Token budget.** You retrieve `k` items and send all of them. If each is a whole document, `k=3` is
three whole documents in every prompt — expensive, slow, and (per Lesson 01) actively harmful to
accuracy.

**Model limits.** Embedding models cap their input. A long document has to be split regardless.

But splitting has a cost in the opposite direction, and it is the one this baseline demonstrates:

**Lost context.** A chunk that says "set this to `false` in production" is useless without the
paragraph naming the property. Split badly and you create chunks that are individually retrievable and
individually meaningless.

**Wasted slots.** Every chunk is a separate row competing for the same `k` slots. One document split
into three can occupy your entire top-3.

Chunking is the negotiation between these. There is no setting that wins on both sides — which is why
it deserves its own module.

### What `TokenTextSplitter` does

Spring AI's `TokenTextSplitter` splits on **token count**, using the same CL100K tokeniser the OpenAI
models use. The baseline configures it like this:

```java
TokenTextSplitter.builder()
        .withChunkSize(300)
        .withMinChunkSizeChars(120)
        .withMinChunkLengthToEmbed(20)
        .withKeepSeparator(true)
        .build();
```

| Setting | Meaning |
|---|---|
| `chunkSize(300)` | Target chunk size in **tokens**, not characters |
| `minChunkSizeChars(120)` | Once past this many characters, break at the next sentence end |
| `minChunkLengthToEmbed(20)` | Discard chunks shorter than this; too small to carry meaning |
| `keepSeparator(true)` | Keep newlines rather than collapsing them |

The algorithm: encode the text to tokens, take `chunkSize` of them, decode, then look backwards for a
sensible break — a period or a newline — anywhere past `minChunkSizeChars`. That last step is what
stops chunks ending mid-word.

Note that `chunkSize` is in tokens and `minChunkSizeChars` is in characters. Two different units, in
adjacent settings, and roughly four characters to a token — so 300 tokens is about 1200 characters.
This is a genuine trip hazard.

**And note what is missing: there is no overlap setting.**

Chunk overlap — repeating the last 50 tokens of each chunk at the start of the next, so a sentence
spanning a boundary survives in at least one chunk — is a standard technique that half the RAG
tutorials on the internet emphasise. `TokenTextSplitter` does not offer it. If you want overlap you
need a different splitter or your own `TextSplitter` implementation, which is one of the things
module `02` exists to compare.

### Metadata is attached here or not at all

A chunk in the vector store is text plus a metadata map. Whatever you attach at ingestion is what you
can filter on and report later — there is no second chance without re-embedding.

```java
new Document(document.text(), Map.of(
        DOCUMENT_ID, document.id(),
        TITLE, document.title(),
        SOURCE, document.source(),
        ORIGIN, ORIGIN_CORPUS));
```

Each field earns its place:

**`documentId`** is the one Part 3 cannot work without. Retrieval returns *chunks*; evaluation scores
*documents* against `expectedDocumentIds`. Without this field there is no way to map one to the other,
and no metric can be computed at all.

**`title`** and **`source`** let an answer cite where it came from. `source` is also the field that
separates `spring-security` from `spring-security-5.x` — the only machine-readable signal
distinguishing the correct document from the trap, and precisely what module `03` will filter on.

**`origin`** separates the fixed benchmark corpus from user uploads. Lesson 09 is about why that
matters more than it looks.

Metadata survives splitting: every chunk of a document inherits the parent's map, which is what makes
three chunks of `oauth2-login-setup` all report the same `documentId`.

### Ingestion must not run twice

`ApplicationRunner` runs on every startup. Embedding costs money on every call. Restart the application
forty times while developing and you have embedded the corpus forty times — paying each time, and
accumulating forty duplicate copies of every chunk in the table, which quietly destroys retrieval by
filling every top-3 with duplicates.

So ingestion needs a guard, and *what the guard counts* turns out to be the interesting part.

The obvious guard is "is the table empty?". That is wrong, and Lesson 09 explains why in full: once
users can upload documents, a single upload makes a never-ingested table look populated, and the
application starts with no benchmark data at all.

The guard has to count **corpus rows specifically**:

```sql
SELECT count(*) FROM vector_store_azure WHERE metadata->>'origin' = 'corpus'
```

Which is possible only because the `origin` tag was attached at ingestion, and because pgvector stores
metadata in an ordinary queryable `json` column — the property Lesson 03 pointed at.

---

## Hands-on

### 1. The splitter bean

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/config/RagConfiguration.java`

This class gains a second bean in Lesson 08, so the repository's copy has a `chatClient` method this
version does not. Everything below is final.

```java
package com.yourjavaguy.rag.naive.config;

import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RagConfiguration {

    // Shared so evaluation retrieves exactly what answering retrieves.
    public static final int TOP_K = 3;

    // Fixed-size splitting that ignores document structure — the naive part, and what 02 fixes.
    @Bean
    TokenTextSplitter tokenTextSplitter() {
        return TokenTextSplitter.builder()
                .withChunkSize(300)
                .withMinChunkSizeChars(120)
                .withMinChunkLengthToEmbed(20)
                .withKeepSeparator(true)
                .build();
    }
}
```

`TOP_K` is a constant here, not a magic number in two places, because both the answering path and the
evaluation path must use the same value. If they diverge, your metrics stop describing your
application — you would be measuring a pipeline nobody runs.

One bean, injected in two places: corpus ingestion and upload ingestion. Uploads must be chunked the
same way as the corpus, or a demo shows the audience a pipeline that is not the one being measured.

### 2. The ingestion runner

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/ingestion/CorpusIngestionRunner.java`

```java
package com.yourjavaguy.rag.naive.ingestion;

import com.yourjavaguy.rag.corpus.Corpus;
import com.yourjavaguy.rag.corpus.CorpusDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class CorpusIngestionRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CorpusIngestionRunner.class);

    public static final String DOCUMENT_ID = "documentId";
    public static final String TITLE = "title";
    public static final String SOURCE = "source";

    // Separates the fixed corpus from uploads, so evaluation stays comparable.
    public static final String ORIGIN = "origin";
    public static final String ORIGIN_CORPUS = "corpus";
    public static final String ORIGIN_UPLOAD = "upload";

    private final VectorStore vectorStore;
    private final JdbcTemplate jdbcTemplate;
    private final TokenTextSplitter splitter;
    private final String qualifiedTableName;

    public CorpusIngestionRunner(VectorStore vectorStore,
                                 JdbcTemplate jdbcTemplate,
                                 TokenTextSplitter splitter,
                                 @Value("${spring.ai.vectorstore.pgvector.schema-name:public}") String schemaName,
                                 @Value("${spring.ai.vectorstore.pgvector.table-name:vector_store}") String tableName) {
        this.vectorStore = vectorStore;
        this.jdbcTemplate = jdbcTemplate;
        this.splitter = splitter;
        this.qualifiedTableName = schemaName + "." + tableName;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (isAlreadyIngested()) {
            log.info("Corpus already ingested into {} — skipping. Truncate the table to re-ingest.",
                    qualifiedTableName);
            return;
        }

        List<CorpusDocument> corpus = Corpus.documents();
        List<Document> chunks = splitter.apply(corpus.stream()
                .map(CorpusIngestionRunner::toDocument)
                .toList());

        vectorStore.add(chunks);
        log.info("Ingested {} documents into {} as {} chunks.",
                corpus.size(), qualifiedTableName, chunks.size());
    }

    // Counts corpus rows only, or one upload would make the corpus look already-ingested.
    private boolean isAlreadyIngested() {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from " + qualifiedTableName + " where metadata->>'" + ORIGIN + "' = ?",
                Integer.class, ORIGIN_CORPUS);
        return count != null && count > 0;
    }

    private static Document toDocument(CorpusDocument document) {
        return new Document(document.text(), Map.of(
                DOCUMENT_ID, document.id(),
                TITLE, document.title(),
                SOURCE, document.source(),
                ORIGIN, ORIGIN_CORPUS));
    }
}
```

Four details worth pausing on.

**The whole pipeline is three lines.** Map corpus documents to Spring AI `Document`s, apply the
splitter, call `vectorStore.add(chunks)`. That `add` is where the embedding model gets called and where
the money is spent — Spring AI batches the chunks, embeds them, and inserts rows. Everything you did by
hand in Lesson 03 with `curl` and `INSERT`, in one method call.

**The table name is read from configuration, not hard-coded.** `@Value` with a default matching Spring
AI's own default. Hard-coding `vector_store_azure` would silently break the guard the moment someone
changes the property — the application would query a table that does not exist, or worse, one that does
and is unrelated.

**`JdbcTemplate` alongside `VectorStore`.** The `VectorStore` interface has no "count rows matching
metadata" operation, because it is an abstraction over stores that cannot all do it. pgvector can, so
the guard drops to SQL. This is a reasonable trade: you have given up store-portability in exactly one
method, in exchange for a guard that works.

**The metadata keys are constants.** They are referenced from the upload service and from the retrieval
service, and a typo in a string literal used across three classes fails silently — the filter matches
nothing and retrieval returns an empty list.

### 3. Run it

```bash
mvn -pl 01-naive-rag spring-boot:run
```

On an empty table:

```
Ingested 24 documents into public.vector_store_azure as 54 chunks.
```

Restart it:

```
Corpus already ingested into public.vector_store_azure — skipping. Truncate the table to re-ingest.
```

**24 documents became 54 chunks.** That ratio is the whole subject of Lesson 04, now visible at its
source.

### 4. Look at what the splitter produced

This is the part that matters. Query your own database:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb -c \
  "SELECT min(length(content)) AS min, round(avg(length(content))) AS avg,
          max(length(content)) AS max, count(*) FROM vector_store_azure;"
```

```
 min | avg  | max  | count
-----+------+------+-------
 148 | 1090 | 1578 |    54
```

An average of 1090 characters is about 270 tokens, which is `chunkSize(300)` behaving as documented.

Now look at the minimum. **148 characters.** Find the small chunks:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb <<'SQL'
SELECT metadata->>'documentId' AS doc,
       length(content) AS chars,
       replace(left(content, 200), E'\n', ' ') AS text
FROM   vector_store_azure
WHERE  length(content) < 600
ORDER  BY 2;
SQL
```

```
               doc               | chars |  text
---------------------------------+-------+-------------------------------------------------------------
 form-login-setup                |   148 | A hand-written HTML form must include the hidden `_csrf`
                                 |       | field, and omitting it produces a 403 that looks like a
                                 |       | credentials failure but is not one.
 method-security                 |   178 | In a web request that becomes a 403; anywhere else — a
                                 |       | scheduled task, a listener — it propagates as an ordinary
                                 |       | exception and will terminate the job unless something catches it.
 security-headers                |   545 | Origin())); ```  This is what the H2 console needs.
                                 |       | `frameOptions(disable())` is the version people paste from
                                 |       | forums, and it turns clickjacking protection off everywhere...
```

**These are the failures of fixed-size chunking, in your own data.**

Look at the third one. It begins `Origin())); ```` — the splitter cut **through the middle of a code
block**. The chunk opens with a fragment of Java, followed by a stray closing fence. Whatever that code
was configuring, the chunk no longer says. It will still be embedded, still be retrievable, and still be
handed to a model as context.

Look at the second one. `"In a web request that becomes a 403..."` — *what* becomes a 403? The subject
of that sentence is in the previous chunk. Standing alone it is nearly meaningless, and its embedding
is an embedding of nearly-meaninglessness.

Look at the first one. 148 characters about the `_csrf` field and a misleading 403, orphaned off the end
of `form-login-setup`. It is a coherent sentence, which makes it worse: it is a plausible match for any
question about a 403 after login, while being a fragment of a document about form login fields.

That is worth investigating, because the evaluation set contains:

```json
{ "id": "q-403-after-login",
  "question": "Why do I get a 403 after successfully logging in?",
  "expectedDocumentIds": ["authentication-overview"] }
```

and Lesson 12 will report that this question is one of the five outright misses. A 148-character
fragment that talks about exactly that symptom, belonging to a different document, is at minimum a
strong suspect. Confirming it is exercise 1.

None of this is a bug in `TokenTextSplitter`. It is doing exactly what it says: counting to 300 tokens
and cutting at the next sentence end. It has no concept of a code block, a heading, or a section,
because a fixed-size splitter cannot have one.

### 5. Check the metadata survived

```bash
docker exec -i rag-postgres psql -U rag -d ragdb <<'SQL'
SELECT metadata->>'documentId' AS doc,
       count(*) AS chunks
FROM   vector_store_azure
GROUP  BY 1 ORDER BY 2 DESC, 1 LIMIT 8;
SQL
```

```
               doc               | chunks
---------------------------------+--------
 authentication-overview         |      3
 form-login-setup                |      3
 jwt-resource-server             |      3
 method-security                 |      3
 oauth2-login-deprecated-adapter |      3
 oauth2-login-setup              |      3
 authorities-and-roles           |      2
 cors-configuration              |      2
```

Six documents in three chunks, eighteen in two. Every chunk carries its parent's `documentId`, which is
what lets Part 3 map retrieved chunks back to documents — and what lets `wastedSlots` notice when three
of them are the same document.

### 6. Re-ingesting

Ingestion is skipped when corpus rows exist, so to re-ingest:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb -c \
  "DELETE FROM vector_store_azure WHERE metadata->>'origin' = 'corpus';"
```

That deletes only corpus rows and leaves uploads alone. Restart and ingestion runs again.

**One warning that Lesson 12 makes precise: do not re-ingest casually between measurements.** Rebuilding
the index re-orders near-ties, which moves MRR by a few thousandths. If you re-ingest between measuring
module 01 and module 02, you cannot tell an improvement from a rebuild. Ingest once, measure everything
against that index.

---

## Try it yourself

1. Test the suspicion from step 4. Embed `"Why do I get a 403 after successfully logging in?"` with
   your `embed` function from Lesson 02, run a top-3 against `vector_store_azure`, and see whether the
   148-character `form-login-setup` fragment appears. Then say whether merging it back into its
   neighbouring chunk would fix the miss, or just move it.

2. Change `chunkSize` to 800 and re-ingest into a *different* table (`table-name: vector_store_800`) so
   you keep the baseline intact. Compare chunk counts, the length distribution, and the smallest chunk.
   Fewer wasted slots — but what happened to embedding dilution? You cannot answer that by looking;
   Part 3 gives you the tool.

3. `TokenTextSplitter` has no overlap setting. Write down what you would lose by not having it, then
   find one chunk boundary in the real data where a sentence was genuinely cut. Was the loss real or
   theoretical on this corpus?

4. Remove the `isAlreadyIngested()` guard and restart three times. Count the rows, then run a top-3
   query and look at the results. Explain what duplicates do to retrieval, and connect it to
   `wastedSlots` from Lesson 04.

5. The guard counts `origin='corpus'`. Change it to count all rows, upload a document (Lesson 09), then
   truncate only the corpus rows and restart. Predict what happens before you run it.

---

## Common mistakes

**Ingesting on every startup.**
Embedding costs money per call and duplicates accumulate in the table. Every duplicate competes for the
same `k` slots, so retrieval degrades as well as the bill rising.

**Guarding on "is the table empty" instead of "are there corpus rows".**
One upload makes a never-ingested table look populated, and the application starts with no benchmark
data. Lesson 09 covers this properly.

**Confusing the units of `chunkSize` and `minChunkSizeChars`.**
Tokens and characters, in adjacent settings, about four to one.

**Expecting `TokenTextSplitter` to respect structure.**
It counts tokens. It will cut through code blocks, tables and headings, and your data will show it.

**Assuming chunk overlap is happening.**
`TokenTextSplitter` has no overlap setting. If you need it, you need a different splitter.

**Forgetting metadata at ingestion.**
Whatever you did not attach cannot be filtered or reported later without re-embedding everything.
`documentId` in particular is load-bearing: without it no metric in Part 3 can be computed.

**Chunking uploads differently from the corpus.**
Then a demo shows the audience a pipeline that is not the measured one. Inject the same splitter bean.

**Re-ingesting between measurements.**
Index rebuilds re-order near-ties and move MRR by thousandths. Ingest once; compare everything against
that index.

---

## Check your understanding

**1. Why not embed each document whole?**

<details>
<summary>Reveal answer</summary>

Three reasons pulling the same way, and one pulling back.

Embedding dilution: one vector for a 3000-word document covering four topics is an average of all four
and a good match for none. Token budget: `k=3` whole documents in every prompt is expensive, slow, and
harmful to accuracy. Model limits: embedding inputs are capped anyway.

Pulling back: splitting destroys context — a chunk saying "set this to `false` in production" is
useless without the paragraph naming the property — and every chunk is a separate row competing for the
same `k` slots.

Chunking is the negotiation between those, which is why no single setting wins.

</details>

**2. `chunkSize(300)` and `minChunkSizeChars(120)`. Same units?**

<details>
<summary>Reveal answer</summary>

No. `chunkSize` is **tokens**; `minChunkSizeChars` is **characters**. Roughly four characters to a
token, so 300 tokens is about 1200 characters — which matches the observed average of 1090.

`chunkSize` is the target size. `minChunkSizeChars` is the point past which the splitter will accept a
sentence break, so chunks do not end mid-word.

Two units in adjacent settings is a genuine trip hazard, and the reason the observed chunk lengths look
nothing like either number at first glance.

</details>

**3. The smallest chunk in the corpus is 148 characters. Is that a bug?**

<details>
<summary>Reveal answer</summary>

No — it is `TokenTextSplitter` behaving exactly as documented, and that is the point.

The splitter counts to 300 tokens and cuts at the next sentence end. When a document runs out, whatever
is left becomes a final chunk. 148 characters clears `minChunkLengthToEmbed(20)`, so it is embedded and
stored.

The result is an orphan: a coherent sentence about the `_csrf` field and a misleading 403, detached
from the document it explains. It is retrievable and it is a plausible match for questions its parent
document does not answer.

A fixed-size splitter cannot avoid this, because it has no concept of a section. Fixing it needs a
structure-aware splitter — module `02`.

</details>

**4. Why does the guard use `JdbcTemplate` instead of the `VectorStore`?**

<details>
<summary>Reveal answer</summary>

Because `VectorStore` has no "count rows matching metadata" operation. It is an abstraction over many
stores, not all of which can answer that question.

pgvector can, because its metadata is an ordinary queryable `json` column, so the guard drops to SQL:
`select count(*) ... where metadata->>'origin' = 'corpus'`.

That trades store-portability in exactly one method for a guard that works. A reasonable trade — and if
you swapped vector stores, this is the one method you would have to revisit.

</details>

**5. Why count `origin='corpus'` rather than all rows?**

<details>
<summary>Reveal answer</summary>

Because uploads share the table. Counting every row means one uploaded document convinces the
application the corpus is already ingested, and it starts with no benchmark data at all — after which
every evaluation runs against a nearly empty index and reports meaningless numbers.

The `origin` tag is attached at ingestion precisely so this distinction is possible. It does a second
job in Lesson 09: evaluation filters to `origin='corpus'` so that uploading a document cannot move the
baseline.

</details>

---

## Recap

Ingestion is three lines — map, split, `vectorStore.add()` — around one consequential decision.

`TokenTextSplitter` cuts at 300 tokens and breaks at the next sentence end past 120 characters. It has
no overlap setting and no concept of document structure, and your data shows it: 24 documents became 54
chunks, one of them cut through the middle of a code block, another a 148-character orphan that is a
plausible match for a question its parent document does not answer.

Metadata is attached here or not at all. `documentId` is what lets Part 3 map chunks back to documents;
`source` is what module 03 will filter on; `origin` is what stops an upload from corrupting the
baseline and what the re-ingest guard counts.

The guard counts corpus rows specifically, because counting all rows breaks the moment uploads exist.

There is now data in the database. Next, something retrieves it.

**Next:** [Lesson 08: Retrieval and Generation](08-retrieval-and-generation.md)
