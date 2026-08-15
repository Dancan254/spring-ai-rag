# Lesson 09: Uploads, and the Tag That Protects Your Numbers

> **Part 2: The Baseline in Spring AI**

---

## What you'll learn

- How to accept a PDF, Word file or HTML page and get text out of it with one reader
- Why an upload endpoint quietly destroys a benchmark, and the one-word fix
- Where the HTTP type should stop, and why the service takes `byte[]`
- What this endpoint deliberately does *not* do, and why saying so is part of the design

---

## Why this matters

An upload endpoint looks like a feature and behaves like a hazard.

The feature is obvious: someone at a workshop drops in their own PDF and asks questions about it, and
suddenly RAG is not an abstraction. That demo is worth building.

The hazard is not obvious at all. This application has a benchmark — 24 documents, 54 questions, and a
baseline every later module is measured against. Uploads land in **the same table** as that benchmark.
So without care, three things break at once:

- Uploaded chunks compete for the top-3 slots, changing what the benchmark retrieves
- Uploaded documents have no `expectedDocumentIds`, so they can be retrieved but never scored
- The re-ingest guard counts rows, and one upload makes a never-ingested table look populated — so the
  application starts with no benchmark data at all

All three are fixed by one metadata field, attached at the right moment. That is the actual subject of
this lesson: uploads are the occasion, and metadata discipline is the content.

---

## Before you start

You need [Lesson 08](08-retrieval-and-generation.md) finished and the application running on 8081.

---

## The concept

### One reader for every format

`TikaDocumentReader` wraps Apache Tika, which sniffs a format from the **bytes** rather than trusting a
file extension, and extracts plain text from PDF, Word, PowerPoint, HTML, Markdown, RTF and plain
text — over a thousand formats, behind one interface.

```java
new TikaDocumentReader(new ByteArrayResource(content)).get();
```

A `ByteArrayResource` rather than a file path, because the bytes arrived over HTTP and never touched
disk. Tika returns a `List<Document>` — some formats produce several — which this service joins into
one string.

What Tika does **not** do is OCR. A scanned PDF is a container of images with no text layer, so
extraction returns an empty string. That is a real case and it needs a real error message, not an empty
document silently added to the index.

### The tag that separates benchmark from user data

Every chunk carries an `origin`:

| `origin` | Where from | Retrieved by `/ask` | Retrieved by `/evaluate` |
|---|---|---|---|
| `corpus` | The 24 benchmark documents | Yes | Yes |
| `upload` | `POST /documents` | Yes | **No** |

```mermaid
flowchart LR
    C["24 corpus documents"] -->|"origin=corpus"| V[("vector_store_azure")]
    U["POST /documents"] -->|"origin=upload"| V
    V -->|"no filter"| ASK["POST /ask<br/>answers from everything"]
    V -->|"origin == 'corpus'"| EV["POST /evaluate<br/>benchmark only"]
```

`/ask` retrieves from everything, so an uploaded document answers questions the moment it lands — the
demo works. `/evaluate` filters to `origin == 'corpus'`, so uploads cannot move the baseline.

This was verified, not assumed: evaluating before and after three uploads produced identical numbers to
every decimal place.

The same tag does a second job. Lesson 07's re-ingest guard counts corpus rows specifically:

```sql
SELECT count(*) FROM vector_store_azure WHERE metadata->>'origin' = 'corpus'
```

Count all rows instead and a single upload convinces the application the corpus is already ingested. It
starts, logs "already ingested — skipping", and serves a benchmark with no benchmark in it. Every
evaluation after that reports confident nonsense.

**One field, three failures prevented.** The general lesson: when two populations share a table, tag
them at write time. Retrofitting the distinction later means re-embedding everything, because you cannot
recover which rows came from where.

### Where the HTTP type stops

`MultipartFile` is a Spring web type. Letting it into the service layer means the service can only be
called from a web request — and it means an HTTP concern has leaked past the boundary it belongs to.

So the controller converts:

```java
documentUploadService.upload(file.getOriginalFilename(), readBytes(file));
```

A `String` and a `byte[]`. The service knows nothing about HTTP, and the same method serves a scheduled
import or a CLI without change.

---

## Hands-on

### 1. The response DTO

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/dto/UploadResponse.java`

```java
package com.yourjavaguy.rag.naive.dto;

public record UploadResponse(String documentId, String filename, int chunkCount, int characterCount) {
}
```

`chunkCount` and `characterCount` are not decoration. They are the fastest way to see that extraction
worked: a 40-page PDF reporting 1 chunk and 60 characters extracted a page number and nothing else,
which is a real and common outcome with scanned documents.

### 2. The controller

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/controller/DocumentController.java`

```java
package com.yourjavaguy.rag.naive.controller;

import com.yourjavaguy.rag.naive.dto.UploadResponse;
import com.yourjavaguy.rag.naive.exception.DocumentUploadFailedException;
import com.yourjavaguy.rag.naive.service.DocumentUploadService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController
public class DocumentController {

    private final DocumentUploadService documentUploadService;

    public DocumentController(DocumentUploadService documentUploadService) {
        this.documentUploadService = documentUploadService;
    }

    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<UploadResponse> upload(@RequestParam("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(documentUploadService.upload(file.getOriginalFilename(), readBytes(file)));
    }

    // Bytes rather than MultipartFile, so the HTTP type stops at this layer.
    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        }
        catch (IOException exception) {
            throw new DocumentUploadFailedException("Could not read the uploaded file.", exception);
        }
    }
}
```

`201 Created`, because a resource was created. The checked `IOException` is converted here rather than
propagated, since a failure to read the multipart stream is an HTTP-layer problem.

### 3. The service

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/service/DocumentUploadService.java`

```java
package com.yourjavaguy.rag.naive.service;

import com.yourjavaguy.rag.naive.dto.UploadResponse;
import com.yourjavaguy.rag.naive.exception.DocumentUploadFailedException;
import com.yourjavaguy.rag.naive.ingestion.CorpusIngestionRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
public class DocumentUploadService {

    private static final Logger log = LoggerFactory.getLogger(DocumentUploadService.class);

    private final VectorStore vectorStore;
    private final TokenTextSplitter splitter;

    public DocumentUploadService(VectorStore vectorStore, TokenTextSplitter splitter) {
        this.vectorStore = vectorStore;
        this.splitter = splitter;
    }

    // Tagged origin=upload so evaluation can exclude it and the baseline stays reproducible.
    public UploadResponse upload(String filename, byte[] content) {
        if (content == null || content.length == 0) {
            throw new DocumentUploadFailedException("The uploaded file is empty.");
        }

        String documentId = toDocumentId(filename);
        String text = extractText(filename, content);

        if (text.isBlank()) {
            throw new DocumentUploadFailedException(
                    "No text could be extracted from " + filename
                            + ". Scanned images need OCR, which this lab has no reader for.");
        }

        List<Document> chunks = splitter.apply(List.of(new Document(text, Map.of(
                CorpusIngestionRunner.DOCUMENT_ID, documentId,
                CorpusIngestionRunner.TITLE, filename,
                CorpusIngestionRunner.SOURCE, "user-upload",
                CorpusIngestionRunner.ORIGIN, CorpusIngestionRunner.ORIGIN_UPLOAD))));

        vectorStore.add(chunks);
        log.info("Uploaded {} as {} — {} characters, {} chunks.",
                filename, documentId, text.length(), chunks.size());

        return new UploadResponse(documentId, filename, chunks.size(), text.length());
    }

    // Tika sniffs the format from the bytes, so PDF, Word, HTML and text all arrive here.
    private static String extractText(String filename, byte[] content) {
        try {
            return new TikaDocumentReader(new ByteArrayResource(content)).get().stream()
                    .map(Document::getText)
                    .filter(Objects::nonNull)
                    .reduce((first, second) -> first + "\n\n" + second)
                    .orElse("");
        }
        catch (RuntimeException exception) {
            throw new DocumentUploadFailedException("Could not read " + filename + ": " + exception.getMessage(),
                    exception);
        }
    }

    private static String toDocumentId(String filename) {
        String stem = filename == null ? "upload" : filename.replaceFirst("\\.[^.]+$", "");
        String sanitised = stem.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return sanitised.isBlank() ? "upload" : sanitised;
    }
}
```

Four things worth noticing.

**The same `TokenTextSplitter` bean the corpus uses.** Injected, not constructed. If uploads were
chunked differently, a workshop demo would show the audience a pipeline that is not the one being
measured — and the whole argument of this repository is that the measured pipeline is the real one.

**The blank-text check is explicit and names the cause.** Scanned PDFs are common enough that "no text
could be extracted" with the OCR explanation saves a genuinely confusing debugging session. Without it,
a blank document is added to the index and simply never matches anything.

**`toDocumentId` sanitises rather than trusts.** The filename becomes an id used in metadata and
reported back in JSON. Lowercase, non-alphanumerics to hyphens, trim the edges, fall back to `upload`
if nothing survives. `My Report (Final).pdf` becomes `my-report-final`.

**`Locale.ROOT` on `toLowerCase`.** Without it, a Turkish locale maps `I` to `ı` rather than `i`, and
your document ids depend on the server's locale. This is a genuine bug that appears only in production
in one country.

### 4. Raise the multipart limits

Spring Boot's defaults are 1MB, which rejects most real PDFs — add this to
`01-naive-rag/src/main/resources/application.yml`:

```yaml
spring:
  servlet:
    multipart:
      max-file-size: 10MB
      max-request-size: 10MB
```

`MaxUploadSizeExceededException` is already handled by `ResponseEntityExceptionHandler` and maps to
413. **Do not redeclare it** in your advice — an `@ExceptionHandler` duplicating an inherited one fails
context startup with an ambiguous-mapping error.

### 5. Upload something

```bash
curl -s -X POST localhost:8081/documents -F "file=@notes.pdf" | jq
```

```json
{ "documentId": "notes", "filename": "notes.pdf", "chunkCount": 4, "characterCount": 5120 }
```

Ask about it immediately:

```bash
curl -s localhost:8081/ask -H 'content-type: application/json' \
  -d '{"question":"<something only your document answers>"}' | jq '.chunks[] | {documentId, source}'
```

```json
{ "documentId": "notes", "source": "user-upload" }
```

`/ask` has no filter, so the upload competes on equal terms and wins when it is genuinely the best
match.

### 6. Prove the baseline did not move

This is the step that justifies the whole design.

```bash
curl -s -X POST localhost:8081/evaluate | jq '{hitRate, meanReciprocalRank, meanRecall}'
```

Upload two or three more documents, then run it again:

```bash
curl -s -X POST localhost:8081/evaluate | jq '{hitRate, meanReciprocalRank, meanRecall}'
```

**Identical, to every decimal place.** The `filterExpression("origin == 'corpus'")` in
`NaiveRagService.retrieveDocumentIds` excluded every uploaded chunk.

Now confirm the rows really are there and really are tagged:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb -c \
  "SELECT metadata->>'origin' AS origin, count(*) FROM vector_store_azure GROUP BY 1;"
```

```
 origin | count
--------+-------
 corpus |    54
 upload |     9
```

63 rows in the table, 54 of them visible to the benchmark.

### 7. Clearing uploads

```bash
docker exec -i rag-postgres psql -U rag -d ragdb -c \
  "DELETE FROM vector_store_azure WHERE metadata->>'origin' = 'upload';"
```

Corpus rows are untouched, so no re-embedding and no re-billing.

### 8. What this endpoint does not do

Saying so plainly is part of the design, not an omission to hide.

**No deduplication.** Upload the same file twice and it is stored twice under the same `documentId`.
Both copies compete for top-3, so a duplicate actively degrades retrieval — precisely the wasted-slots
problem from Lesson 04, self-inflicted. Fixing it means deleting existing chunks with that
`documentId` before inserting, which needs a delete-by-metadata operation.

**No authentication.** Anyone who can reach the port can add documents to the index that answers
everyone's questions. In a lab on `localhost`, fine. As a pattern, this is *retrieval poisoning*: an
attacker who can write to your index controls what your model reads. Authorisation-aware retrieval is
on the roadmap as "Secure RAG" for exactly this reason.

**No per-user isolation.** Every upload is visible to every question. Multi-tenant RAG — a per-request
`filterExpression` supplier scoping retrieval to the caller's tenant — is also on the roadmap, and the
`origin` tag is a one-tenant rehearsal for it.

**No OCR.** Scanned PDFs produce a named error rather than an empty document.

---

## Try it yourself

1. Upload the same file three times and evaluate. The baseline does not move — the filter holds. Now
   ask a question that document answers and look at `chunks`. How many slots did the duplicates take?
   Then sketch the dedupe: what do you need from `VectorStore` that Lesson 07 already noted it lacks?

2. Change `filterExpression` to `origin == 'upload'` and evaluate. Every question misses. Explain what
   this proves about the filter, and why it is a better check than trusting the identical-numbers
   result.

3. Upload a scanned PDF, or make one by exporting an image to PDF. Read the error. Then decide where
   OCR would belong — in `extractText`, in a different reader bean, or not at all — and defend the
   choice.

4. Remove `Locale.ROOT` from `toLowerCase` and run the JVM with `-Duser.language=tr`. Upload a file
   named `INDEX.pdf`. Explain the resulting `documentId`, and why this class of bug is so hard to catch.

5. Add an `@ExceptionHandler(MaxUploadSizeExceededException.class)` to `GlobalExceptionHandler` and
   start the application. Read the failure. Then find where the framework already handles it.

---

## Common mistakes

**Letting uploads into the evaluation set.**
Uploaded chunks compete for top-3 and have no `expectedDocumentIds`, so they can be retrieved but never
scored. Your baseline drifts every time someone demos the endpoint.

**Guarding re-ingest on total row count.**
One upload makes a never-ingested table look populated, and the application starts with no benchmark
data while cheerfully logging "already ingested".

**Adding the distinguishing metadata later.**
You cannot recover which rows came from where. Retrofitting means re-embedding everything. Tag at write
time.

**Chunking uploads differently from the corpus.**
Then the demo shows a pipeline that is not the measured one.

**Passing `MultipartFile` into the service.**
An HTTP type past its boundary. The service takes `String` and `byte[]` and works from a scheduler or a
CLI unchanged.

**Leaving multipart limits at their 1MB default.**
Most real PDFs are rejected, and the error looks like a client problem.

**Redeclaring `MaxUploadSizeExceededException`.**
It is inherited from `ResponseEntityExceptionHandler`. Duplicating it fails context startup.

**`toLowerCase()` without `Locale.ROOT`.**
Document ids that depend on the server's locale, breaking in exactly one country.

**Treating an unauthenticated upload endpoint as harmless.**
Whoever can write to your index controls what your model reads.

---

## Check your understanding

**1. Why tag uploads with `origin=upload` rather than putting them in a separate table?**

<details>
<summary>Reveal answer</summary>

Because `/ask` should retrieve from both, and a separate table would mean two searches and a merge —
including merging two similarity scores, which is not a well-defined operation.

One table with a metadata tag gives you both behaviours from one query: no filter for `/ask`, a
`WHERE`-style filter for `/evaluate`. That is exactly the property Lesson 03 pointed out about
pgvector — metadata lives in a queryable `json` column on the same row, so filtering and vector search
happen in one statement.

</details>

**2. Three things break without the `origin` tag. What are they?**

<details>
<summary>Reveal answer</summary>

Uploaded chunks compete for the benchmark's top-3 slots, so the baseline drifts every time anyone demos
the endpoint.

Uploaded documents have no `expectedDocumentIds`, so they can be retrieved but never scored — they can
only ever lower the metrics.

And the re-ingest guard counts rows: one upload makes a never-ingested table look populated, so the
application skips ingestion and serves a benchmark containing no benchmark documents.

One field, attached at write time, prevents all three.

</details>

**3. Why does the service take `byte[]` instead of `MultipartFile`?**

<details>
<summary>Reveal answer</summary>

`MultipartFile` is a Spring web type. Accepting it in the service means an HTTP concern has crossed
into the business layer, and the service can then only be called from a web request.

The controller converts — `file.getOriginalFilename()` and `file.getBytes()` — and handles the checked
`IOException` there, because a failure to read the multipart stream is an HTTP-layer problem.

The service then works unchanged from a scheduled import, a CLI, or a test with no web context.

</details>

**4. Uploading the same file twice stores it twice. Why is that worse than wasted disk?**

<details>
<summary>Reveal answer</summary>

Because both copies compete for the same top-3 slots.

A duplicated document can occupy two or three of your three slots with identical text, displacing
different documents that might have answered the question. That is exactly the wasted-slots problem
Lesson 04 measured — except self-inflicted, and unbounded in how bad it can get.

Fixing it means deleting chunks with that `documentId` before inserting, which needs a
delete-by-metadata operation on the store. Lesson 07 already noted that `VectorStore` does not offer
metadata counting, and the same abstraction gap applies here.

</details>

**5. Why does a blank extraction throw instead of storing an empty document?**

<details>
<summary>Reveal answer</summary>

Because an empty document in the index is a silent failure. It never matches anything, so the user
concludes RAG "does not work on their file" with no explanation.

Scanned PDFs are the common cause — they are images with no text layer, and Tika does no OCR — so the
error names that specifically. `characterCount` in the successful response serves the same purpose from
the other side: a 40-page PDF reporting 60 characters extracted a page number and nothing else.

</details>

---

## Recap

`TikaDocumentReader` turns PDFs, Word files and HTML into text from bytes alone, with no OCR — so a
scanned document gets a named error rather than a silently empty index entry.

The controller converts `MultipartFile` to `String` and `byte[]` so the HTTP type stops at the web
layer, and uploads go through the *same* splitter bean as the corpus so the demo shows the measured
pipeline.

The real content is one metadata field. `origin=upload` versus `origin=corpus` lets `/ask` answer from
everything while `/evaluate` filters to the benchmark, keeps the re-ingest guard honest, and was
verified by evaluating before and after three uploads and getting identical numbers.

Tag populations at write time. Retrofitting means re-embedding everything.

That completes the baseline: ingest, retrieve, generate, upload. It works, and Part 1 told you it is
not very good. Part 3 finds out exactly how not-very-good, in numbers.

**Next:** [Lesson 10: Why the Harness Comes First](10-why-measure-first.md)
