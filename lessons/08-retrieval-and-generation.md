# Lesson 08: Retrieval and Generation

> **Part 2: The Baseline in Spring AI**

---

## What you'll learn

- What `QuestionAnswerAdvisor` does, and how it maps onto the RAG you did by hand in Lesson 01
- How to get the retrieved chunks back out — and why an answer without them is untrustworthy
- Why the evaluation path calls `similaritySearch` directly instead of reusing the advisor
- Where a `ProblemDetail` handler and a `@Valid` record belong in a service that calls an LLM

---

## Why this matters

This is the lesson where three lines of Spring AI replace everything you built by hand in Part 1, and
the risk is that it feels like magic and you stop understanding it.

You should not be impressed by `QuestionAnswerAdvisor`. You should recognise it. It embeds the
question, runs a top-K search, pastes the results above the question in a template, and calls the
model — which is exactly the sequence you performed with `curl`, `psql` and a copy-paste, in that
order. The advisor is convenience, not capability.

What *is* worth attention is the part most tutorials leave out: getting the retrieved documents back.
An answer on its own is unfalsifiable. It is fluent whether retrieval found the right document or the
deprecated one, and Lesson 01 established that the model cannot tell you which. `01-naive-rag` returns
the chunks alongside every answer, and that single design decision is what turns this from a demo into
something you can debug — and what makes the failure visible enough to build a repository around.

---

## Before you start

You need [Lesson 07](07-ingestion-and-chunking.md) finished, with 54 chunks in `vector_store_azure`.

---

## The concept

### The advisor is the pipeline you already built

```mermaid
flowchart LR
    Q["chatClient.prompt()<br/>.user(question)"] --> A["QuestionAnswerAdvisor"]
    A -->|"1 · embed the question"| E["EmbeddingModel"]
    A -->|"2 · top-K search"| V[("VectorStore")]
    V --> A
    A -->|"3 · question + chunks<br/>into a template"| M["ChatModel"]
    M --> R["ChatClientResponse"]
    A -.->|"stashes what it retrieved"| C["context:<br/>RETRIEVED_DOCUMENTS"]
```

An **advisor** in Spring AI is an interceptor around a chat call. It can modify the request before it
goes out, the response on the way back, or both. `QuestionAnswerAdvisor` uses the first: it takes the
user's question, retrieves, rewrites the prompt to include what it found, and passes it on.

Map that against Lesson 01:

| Lesson 01, by hand | Here |
|---|---|
| Read the file yourself | `vectorStore.similaritySearch(...)` |
| Copy-paste into `CONTEXT:` | The advisor's prompt template |
| `curl` the chat endpoint | `chatClient.prompt().call()` |

Same three steps. The advisor's default template is the same shape as the prompt you wrote — an
instruction, the retrieved context, the question — which is why writing it by hand first was worth the
detour.

### Getting the chunks back

`QuestionAnswerAdvisor` stores what it retrieved in the response context under a documented key:

```java
QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS
```

Reaching it requires asking for the full `ChatClientResponse` rather than just the text:

```java
ChatClientResponse response = chatClient.prompt().user(question).call().chatClientResponse();
Object retrieved = response.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS);
```

The shorter `.call().content()` gives you a `String` and throws the context away. That is the
convenient call, and it is the one that makes your application undebuggable.

Think about what you can and cannot do without those documents. A user reports a wrong answer. With the
chunks, you can see in one glance that retrieval returned `oauth2-login-deprecated-adapter` at rank 1
and the fix is a retrieval fix. Without them, you have a wrong answer and a hypothesis, and the usual
next move is to start editing the prompt — which Lesson 01 showed cannot work.

### Why evaluation does not use the advisor

The application has two paths into the vector store, and they are deliberately different:

| Path | Uses | Calls the LLM | Cost per question |
|---|---|---|---|
| `POST /ask` | `ChatClient` + advisor | Yes | Embedding + completion |
| `POST /evaluate` | `vectorStore.similaritySearch` | **No** | Embedding only |

Evaluation skips generation entirely, for three reasons.

**Determinism.** Retrieval with a fixed index is exactly reproducible. Generation is not — the same
prompt can produce different text, so a metric computed from generated answers has noise in it that has
nothing to do with retrieval.

**Cost.** 54 completions per evaluation run, every time you change anything, adds up fast. 54
embeddings is pennies.

**Attribution.** Part 3 measures retrieval. Putting a language model in the measurement path means a
change in the numbers could come from retrieval or from the model, and you could not tell which.

The catch: two paths risk drifting apart, and a metric that measures a pipeline nobody runs is worse
than no metric. That is what the shared `TOP_K` constant is for, and it is why the evaluation path
rebuilds the same `SearchRequest` the advisor was configured with.

### The filter that protects the baseline

The evaluation path adds something the answering path does not:

```java
.filterExpression("origin == 'corpus'")
```

`/ask` retrieves from everything, so an uploaded document can answer a question immediately — which is
what makes a demo work. `/evaluate` filters to the fixed corpus, so uploading cannot move the baseline.
Lesson 09 goes through this in full; for now, note that the two paths differ here on purpose and that
the difference is load-bearing.

---

## Hands-on

### 1. The `ChatClient` bean

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/config/RagConfiguration.java` — extended from Lesson 07

```java
package com.yourjavaguy.rag.naive.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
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

    @Bean
    ChatClient chatClient(ChatClient.Builder builder, VectorStore vectorStore) {
        return builder
                .defaultAdvisors(QuestionAnswerAdvisor.builder(vectorStore)
                        .searchRequest(SearchRequest.builder().topK(TOP_K).build())
                        .build())
                .build();
    }
}
```

Three Spring AI 2.0 details in that bean.

**`QuestionAnswerAdvisor.builder(vectorStore)` is the only way in.** The constructor is package-private
in 2.0, so `new QuestionAnswerAdvisor(vectorStore)` does not compile. Spring AI 1.x code that does this
will not migrate without the change.

**The import is `org.springframework.ai.chat.client.advisor.vectorstore`,** from the separate
`spring-ai-vector-store-advisor` artifact. In 1.x it was in core.

**`defaultAdvisors` applies it to every call** made through this `ChatClient`. Every `prompt()` on this
bean does RAG. If you wanted a non-RAG call you would need a different `ChatClient`, and that is a
reasonable thing to want later — a query-rewriting step, for instance, should not itself be
retrieval-augmented.

Note what is *not* configured: a `similarityThreshold`. The baseline retrieves top-3 unconditionally,
which per Lesson 03 means it always returns three chunks even for a question about baking bread. That is
deliberate — a threshold is a tuning decision, and tuning before measuring is how you end up with a
number you cannot explain. Lesson 04's exercise 2 asked you to check whether a clean cutoff even exists.

### 2. The DTOs

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/dto/AskRequest.java`

```java
package com.yourjavaguy.rag.naive.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AskRequest(@NotBlank @Size(max = 500) String question) {
}
```

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/dto/AskResponse.java`

```java
package com.yourjavaguy.rag.naive.dto;

import java.util.List;

public record AskResponse(String question, String answer, List<RetrievedChunk> chunks) {
}
```

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/dto/RetrievedChunk.java`

```java
package com.yourjavaguy.rag.naive.dto;

public record RetrievedChunk(String documentId, String title, String source, double score, String excerpt) {
}
```

Records, with validation annotations directly on the components. Separate request and response types —
they have genuinely different shapes here, which is the usual case and the reason for the rule.

`@Size(max = 500)` is not arbitrary. The question gets embedded, and an unbounded question is an
unbounded embedding bill from an anonymous HTTP endpoint.

`RetrievedChunk` carries `source`, which is what lets a reader see `spring-security-5.x` in the output
and understand immediately what went wrong.

### 3. The service

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/service/NaiveRagService.java`

```java
package com.yourjavaguy.rag.naive.service;

import com.yourjavaguy.rag.retrieval.metrics.RetrievalReport;
import com.yourjavaguy.rag.retrieval.metrics.RetrievalMetrics;
import com.yourjavaguy.rag.naive.config.RagConfiguration;
import com.yourjavaguy.rag.naive.dto.AskResponse;
import com.yourjavaguy.rag.naive.dto.RetrievedChunk;
import com.yourjavaguy.rag.naive.exception.RetrievalFailedException;
import com.yourjavaguy.rag.naive.ingestion.CorpusIngestionRunner;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class NaiveRagService {

    private static final int EXCERPT_LENGTH = 220;
    private static final String PIPELINE_NAME = "01-naive-rag";

    private final ChatClient chatClient;
    private final VectorStore vectorStore;

    public NaiveRagService(ChatClient chatClient, VectorStore vectorStore) {
        this.chatClient = chatClient;
        this.vectorStore = vectorStore;
    }

    // Retrieval without generation: deterministic, and one embedding call instead of a completion.
    public RetrievalReport evaluate() {
        return RetrievalMetrics.measure(PIPELINE_NAME, this::retrieveDocumentIds);
    }

    // Filtering to the fixed corpus is what stops an upload moving the baseline.
    private List<String> retrieveDocumentIds(String question) {
        List<Document> documents = vectorStore.similaritySearch(SearchRequest.builder()
                .query(question)
                .topK(RagConfiguration.TOP_K)
                .filterExpression("%s == '%s'".formatted(
                        CorpusIngestionRunner.ORIGIN, CorpusIngestionRunner.ORIGIN_CORPUS))
                .build());

        if (documents == null) {
            return List.of();
        }
        return documents.stream()
                .map(document -> asText(document.getMetadata().get(CorpusIngestionRunner.DOCUMENT_ID)))
                .toList();
    }

    public AskResponse ask(String question) {
        ChatClientResponse response = chatClient.prompt()
                .user(question)
                .call()
                .chatClientResponse();

        if (response.chatResponse() == null) {
            throw new RetrievalFailedException("The model returned no response for: " + question);
        }

        String answer = response.chatResponse().getResult().getOutput().getText();
        return new AskResponse(question, answer, toChunks(response));
    }

    // The answer alone never shows which document misled the model, so surface what was retrieved.
    private static List<RetrievedChunk> toChunks(ChatClientResponse response) {
        Object retrieved = response.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS);
        if (!(retrieved instanceof List<?> documents)) {
            return List.of();
        }
        return documents.stream()
                .filter(Document.class::isInstance)
                .map(Document.class::cast)
                .map(NaiveRagService::toChunk)
                .toList();
    }

    private static RetrievedChunk toChunk(Document document) {
        Map<String, Object> metadata = document.getMetadata();
        return new RetrievedChunk(
                asText(metadata.get(CorpusIngestionRunner.DOCUMENT_ID)),
                asText(metadata.get(CorpusIngestionRunner.TITLE)),
                asText(metadata.get(CorpusIngestionRunner.SOURCE)),
                document.getScore() == null ? 0.0 : document.getScore(),
                excerpt(document.getText()));
    }

    private static String asText(Object value) {
        return value == null ? "unknown" : value.toString();
    }

    private static String excerpt(String text) {
        if (text == null) {
            return "";
        }
        String collapsed = text.strip().replaceAll("\\s+", " ");
        return collapsed.length() <= EXCERPT_LENGTH ? collapsed : collapsed.substring(0, EXCERPT_LENGTH) + "…";
    }
}
```

Five things worth understanding.

**`.chatClientResponse()` rather than `.content()`.** The whole design rests on this. `.content()`
returns the answer text and discards the context, taking the retrieved documents with it.

**`instanceof List<?> documents` — pattern matching, and the `<?>` matters.** The context is a
`Map<String, Object>`, so the value is untyped. Pattern matching gives the null check and the type
check in one expression, and the filter-and-cast that follows handles the fact that a `List<?>` gives
no guarantee about its elements.

**`document.getScore()` can be null,** depending on the store and the query. Defaulting to `0.0` is
fine for display; it would not be fine if you were ranking on it.

**No Spring or HTTP types in this class.** It takes a `String` and returns a DTO. The controller owns
the HTTP concerns, which is what keeps this testable without a web context.

**`evaluate()` passes a method reference and nothing else.** `RetrievalMetrics.measure` takes a
`Function<String, List<String>>` — a plain `java.util.function` type. That is how the metrics module
stays free of Spring AI, and Lesson 10 explains why that matters more than it looks.

### 4. The controller

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/controller/AskController.java`

```java
package com.yourjavaguy.rag.naive.controller;

import com.yourjavaguy.rag.naive.dto.AskRequest;
import com.yourjavaguy.rag.naive.dto.AskResponse;
import com.yourjavaguy.rag.naive.service.NaiveRagService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AskController {

    private final NaiveRagService naiveRagService;

    public AskController(NaiveRagService naiveRagService) {
        this.naiveRagService = naiveRagService;
    }

    @PostMapping("/ask")
    ResponseEntity<AskResponse> ask(@Valid @RequestBody AskRequest request) {
        return ResponseEntity.status(HttpStatus.OK).body(naiveRagService.ask(request.question()));
    }
}
```

Constructor injection, `@Valid` on the request, explicit status, no try/catch. Errors go to the
advice.

### 5. Errors

A base exception, two subclasses, and one `@RestControllerAdvice`, all in `01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/exception/`:

`NaiveRagException.java`

```java
public abstract class NaiveRagException extends RuntimeException {
    protected NaiveRagException(String message) { super(message); }
    protected NaiveRagException(String message, Throwable cause) { super(message, cause); }
}
```

`RetrievalFailedException.java` and `DocumentUploadFailedException.java`

```java
public class RetrievalFailedException extends NaiveRagException { /* both constructors */ }
public class DocumentUploadFailedException extends NaiveRagException { /* both constructors */ }
```

`GlobalExceptionHandler.java`

```java
// Extends the framework handler, or a catch-all on Exception turns 400s and 404s into 500s.
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        Map<String, String> errors = exception.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(
                        error -> error.getField(),
                        error -> error.getDefaultMessage() == null ? "invalid" : error.getDefaultMessage(),
                        (first, second) -> first));

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed");
        problem.setTitle("Invalid request");
        problem.setProperty("errors", errors);
        return handleExceptionInternal(exception, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    @ExceptionHandler(RetrievalFailedException.class)
    ProblemDetail handleRetrievalFailure(RetrievalFailedException exception) {
        log.warn("Retrieval failed", exception);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, exception.getMessage());
        problem.setTitle("Retrieval failed");
        return problem;
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpectedFailure(Exception exception) {
        log.error("Unexpected failure", exception);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "The request could not be completed.");
        problem.setTitle("Internal error");
        return problem;
    }
}
```

Three decisions.

**It extends `ResponseEntityExceptionHandler`.** Without that, the catch-all `@ExceptionHandler(Exception.class)`
swallows the framework's own exceptions and turns every 400 and 404 into a 500. That is a subtle,
genuinely common bug: validation failures start reporting as internal errors and nobody notices until a
client complains.

**`RetrievalFailedException` maps to 502, not 500.** A failed call to the model provider is an upstream
failure, and the status code should say so — the client's request was fine.

**`ProblemDetail`, per RFC 9457,** rather than a hand-rolled error record. It is the Spring Framework 7
default and it serialises consistently.

### 6. Ask it something

```bash
mvn -pl 01-naive-rag spring-boot:run
```

```bash
curl -s localhost:8081/ask -H 'content-type: application/json' \
  -d '{"question":"How do I configure OAuth2 login in Spring Security?"}' | jq
```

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

**That second chunk is the whole demo.**

`oauth2-login-deprecated-adapter`, `source: spring-security-5.x`, scoring 0.61 against the correct
document's 0.62. One hundredth of a point apart. It describes `WebSecurityConfigurerAdapter`, a class
removed in Spring Security 6, and the model received it as relevant context with no indication that it
is wrong.

Read the `answer` field and try to determine, from the answer alone, whether it was contaminated. You
generally cannot — which is exactly the argument for returning the `chunks` array.

Then note the third slot: `authentication-overview`, a general document that answers nothing. Three
slots: one correct, one actively harmful, one useless.

### 7. Validation and errors

```bash
curl -s localhost:8081/ask -H 'content-type: application/json' -d '{"question":""}' | jq
```

```json
{
  "type": "about:blank",
  "title": "Invalid request",
  "status": 400,
  "detail": "Request validation failed",
  "errors": { "question": "must not be blank" }
}
```

If you get a 200 with an answer instead, `spring-boot-starter-validation` is missing — Lesson 06's
first trap, silently doing nothing.

---

## Try it yourself

1. Ask something the corpus cannot answer:

   ```bash
   curl -s localhost:8081/ask -H 'content-type: application/json' \
     -d '{"question":"What temperature should I bake sourdough at?"}' | jq
   ```

   Three Spring Security chunks come back regardless, because `LIMIT 3` has no opinion. Read the answer
   and the scores. Would a `similarityThreshold` have caught this without also dropping real questions?
   You measured the overlap in Lesson 04's exercise 2.

2. Replace `.chatClientResponse()` with `.content()` and adapt the service to return just the answer.
   Then use it to debug a wrong answer. Notice what you cannot do, and how quickly you reach for
   prompt-engineering instead — the exact move Lesson 01 showed cannot work.

3. Ask the sharpest question in the corpus:

   ```bash
   curl -s localhost:8081/ask -H 'content-type: application/json' \
     -d '{"question":"How do I turn on annotation based method authorization?"}' | jq '.chunks[] | {documentId, source, score}'
   ```

   Look at the order of `method-security` and `method-security-deprecated`, and the gap between them.
   Lesson 12 reports it as 0.0022.

4. The advisor uses a default prompt template. Find it in the Spring AI source, and compare it to the
   prompt you wrote by hand in Lesson 01. Then find the template's instruction about missing context
   and explain why it does not save you here.

5. `/ask` retrieves from everything; `/evaluate` filters to `origin='corpus'`. Swap it — make `/ask`
   filter too — and describe what breaks about the upload demo in Lesson 09.

---

## Common mistakes

**Using `.content()` and discarding the context.**
You lose the retrieved documents, and with them any ability to explain a wrong answer.

**Calling `new QuestionAnswerAdvisor(store)`.**
The constructor is package-private in Spring AI 2.0. Use `QuestionAnswerAdvisor.builder(store)`.

**Importing the advisor from its 1.x package.**
It is `org.springframework.ai.chat.client.advisor.vectorstore`, in the separate
`spring-ai-vector-store-advisor` artifact.

**Letting the answering and evaluation paths use different `topK`.**
Then your metrics describe a pipeline nobody runs. Share the constant.

**A catch-all `@ExceptionHandler(Exception.class)` without extending `ResponseEntityExceptionHandler`.**
Every framework 400 and 404 becomes a 500, and validation failures start reporting as internal errors.

**Mapping a model-provider failure to 500.**
It is an upstream failure — 502. The client's request was fine.

**Leaving the question length unbounded.**
The question gets embedded. An unbounded question on an anonymous endpoint is an unbounded bill.

**Adding a `similarityThreshold` before measuring.**
It looks like it prevents irrelevant results. Measure whether a clean cutoff exists before you rely on
one.

---

## Check your understanding

**1. What does `QuestionAnswerAdvisor` actually do?**

<details>
<summary>Reveal answer</summary>

Exactly the three steps from Lesson 01: embed the question, run a top-K similarity search against the
vector store, and rewrite the outgoing prompt to include the retrieved chunks above the question in a
template. Then it calls the model.

It is an interceptor around the chat call, and it is convenience rather than capability — you did all
three steps by hand with `curl` and `psql`.

It also stashes what it retrieved in the response context under `RETRIEVED_DOCUMENTS`, which is the
part that makes debugging possible.

</details>

**2. Why return the retrieved chunks with every answer?**

<details>
<summary>Reveal answer</summary>

Because an answer alone is unfalsifiable. It reads fluently whether retrieval found the correct
document or the one describing an API removed two major versions ago, and the model cannot tell you
which — it received both labelled as relevant context.

With the chunks you can see `oauth2-login-deprecated-adapter` at rank 2 with `source:
spring-security-5.x` and know instantly that this is a retrieval problem.

Without them, the natural next move is to start editing the prompt, which Lesson 01 showed cannot fix a
retrieval failure.

</details>

**3. Why does `/evaluate` skip the LLM?**

<details>
<summary>Reveal answer</summary>

Determinism, cost and attribution.

Retrieval against a fixed index is exactly reproducible; generation is not, so a metric computed from
generated text carries noise unrelated to retrieval. 54 completions per run gets expensive when you run
it on every change, while 54 embeddings is pennies. And Part 3 measures *retrieval* — putting a model
in the measurement path means a delta could come from either half with no way to attribute it.

The risk is the two paths drifting. That is what the shared `TOP_K` constant guards against.

</details>

**4. Your `@ExceptionHandler(Exception.class)` turned a validation failure into a 500. Why?**

<details>
<summary>Reveal answer</summary>

Because the advice does not extend `ResponseEntityExceptionHandler`.

Spring's own exceptions — `MethodArgumentNotValidException`, `NoHandlerFoundException` and the rest —
are subclasses of `Exception`, so a catch-all handler intercepts them before the framework's own
handling and maps them all to 500.

Extending `ResponseEntityExceptionHandler` gives the framework's mappings priority and lets you
override the specific ones you care about, like `handleMethodArgumentNotValid`.

It is a quiet bug: everything still returns JSON, just with the wrong status code, and nobody notices
until a client depends on the 400.

</details>

**5. The response shows the correct document at 0.62 and the deprecated one at 0.61. What should you
change?**

<details>
<summary>Reveal answer</summary>

Not the prompt.

Both documents are already in the model's context, labelled as relevant. Nothing you write in an
instruction reliably makes the model distrust one of them, because nothing in the deprecated document's
body says it is deprecated.

The information that separates them is in the metadata — `source: spring-security-5.x` — and in the
title. So the fixes are retrieval-side: filter on `source` (module 03), rerank so the current document
wins (module 03), or chunk so the documents separate better (module 02).

And before any of them: measure, so you can tell whether the change helped. That is Part 3.

</details>

---

## Recap

`QuestionAnswerAdvisor` is the pipeline from Lesson 01 in three lines: embed, retrieve top-K, paste
into a template, call the model. Its constructor is package-private in Spring AI 2.0 and it lives in
its own artifact — two migration gotchas.

The important design decision is asking for `.chatClientResponse()` rather than `.content()`, so the
retrieved documents can be pulled out of the context under `RETRIEVED_DOCUMENTS` and returned with
every answer. Without them a wrong answer is unexplainable and you will reach for the prompt, which
cannot help.

Evaluation deliberately takes a different path — `similaritySearch` directly, no LLM — for
determinism, cost and attribution, with a shared `TOP_K` constant keeping the two honest.

And the baseline works, in the sense that it returns an answer. It also returns
`oauth2-login-deprecated-adapter` one hundredth of a point behind the correct document, which is the
failure the rest of the repository exists to fix.

**Next:** [Lesson 09: Uploads and the Tag That Protects Your Numbers](09-uploads-and-metadata.md)
