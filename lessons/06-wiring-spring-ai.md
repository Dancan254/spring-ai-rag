# Lesson 06: Wiring Spring AI to Azure OpenAI

> **Part 2: The Baseline in Spring AI**

---

## What you'll learn

- Why there is no Azure starter in Spring AI 2.0, and what replaced it
- How to configure two models and a vector store, and which properties must agree
- How to fail fast on a missing credential, by name, instead of reading a `URISyntaxException`
- Which Spring AI 1.x patterns break on 2.0, and where the moved classes went

---

## Why this matters

This is the lesson that saves you an afternoon.

Everything in Parts 1 was conceptual work you could reason about. Configuration is not like that — it
is a set of facts you either know or discover the hard way, and Spring AI 2.0 changed several of them
from 1.x in ways that make every existing tutorial actively misleading. Follow a 1.x Azure guide
against 2.0 and you get a missing-artifact error for a starter that no longer exists at that version.

There are two traps in particular, and both cost real time:

**Azure OpenAI has no starter of its own in Spring AI 2.0.** The obvious dependency is not in the BOM
and not in Maven Central at 2.0.0.

**The embedding width has a hard ceiling you will not expect.** The default configuration fails, and
one of the two failures happens at insert time rather than startup — so ingestion runs most of the way
through before it dies.

The lesson also builds a small piece of defensive infrastructure — a fail-fast check on missing
credentials — because the default failure mode is genuinely one of the worst error messages in this
whole stack.

---

## Before you start

You need [Lesson 05](05-the-corpus-module.md) finished and `mvn install` run, so `rag-corpus` resolves.
Postgres should be running, and your four environment variables exported.

---

## The concept

### Trap 1: Azure is a mode, not a starter

In Spring AI 1.x, Azure OpenAI had its own starter:

```xml
<!-- Spring AI 1.x. Does NOT exist at 2.0.0. -->
<dependency>
  <groupId>org.springframework.ai</groupId>
  <artifactId>spring-ai-starter-model-azure-openai</artifactId>
</dependency>
```

That artifact **stopped at `1.0.0`**. It is not in the 2.0.0 BOM and not in Maven Central at 2.0.0.
This is the first thing that breaks when you follow a 1.x Azure guide, and the error — an unresolvable
dependency — does not hint at the replacement.

In 2.0, Azure became a *mode* of the ordinary OpenAI starter:

```xml
<dependency>
  <groupId>org.springframework.ai</groupId>
  <artifactId>spring-ai-starter-model-openai</artifactId>
</dependency>
```

The mechanism is in `AbstractOpenAiProperties`, the shared parent of `spring.ai.openai`,
`spring.ai.openai.chat` and `spring.ai.openai.embedding`. It carries three properties that only matter
for Azure: `microsoftFoundry`, `deploymentName` and `microsoftFoundryServiceVersion`.

Four consequences, and the first one surprises everybody:

- The provider selector still says `openai`. There is no `azure` value to choose.
- `microsoft-foundry: true` plus a `base-url` pointing at your Azure resource switches the mode.
- Routing is by **`deployment-name`**, not `model`.
- `resolveCommonProperties(common, specific)` merges the shared `spring.ai.openai` block into each
  per-model block, so connection settings go once at the top and deployments go per model.

That last one is why the YAML below has `api-key` and `base-url` at the top level and nothing
connection-related repeated under `chat` and `embedding`.

### Trap 2: the number that has to be written twice

Lesson 02 established this from the API side. Here is where it lands in configuration.

`text-embedding-3-large` returns **3072** dimensions by default. **pgvector's HNSW index refuses any
column wider than 2000.** The obvious configuration therefore fails at schema creation:

```
ERROR: column cannot have more than 2000 dimensions for hnsw index
```

The fix is to ask the model for a shortened embedding, which the v3 models support:

```yaml
spring.ai.openai.embedding.dimensions: 1536       # what the model returns
spring.ai.vectorstore.pgvector.dimensions: 1536   # how wide the column is
```

**Those two numbers must agree, and a mismatch fails at *insert* time, not at startup.** The
application starts cleanly, the schema is created, ingestion begins, embeddings are computed and paid
for, and then the first `INSERT` fails on a type error. That is the worst possible moment: late enough
to have cost money, early enough that you have not yet learned anything.

Two related facts to carry:

**Embedding width is a property of the column, not the query.** You cannot store 1536- and 3072-wide
vectors in one table, and you could not compare them if you could. Changing embedding model means a new
table, which is why this configuration names its table `vector_store_azure` rather than the default
`vector_store`.

**If you switch to `text-embedding-3-small`, delete the embedding `dimensions` line** — it is 1536
natively. If you switch to a model that cannot shorten, you have to give up the HNSW index and accept
a flat scan.

### Why fail fast on credentials

Leave `AZURE_OPENAI_ENDPOINT` unset and Spring resolves `${AZURE_OPENAI_ENDPOINT}` to the literal
string, hands it to a URI parser, and you get:

```
URISyntaxException: Illegal character in path at index 1
```

wrapped in a bean-creation failure that names neither the property nor the environment variable.
Nothing in that message suggests "you forgot an export".

So `01-naive-rag` ships a listener that checks the credentials before any bean is created and exits
with a message naming exactly what is missing. The *timing* of that check is the interesting part, and
it is covered in the hands-on.

---

## Hands-on

> **Following along by typing.** From here to Lesson 11 you are building `01-naive-rag` file by file.
> Every code block below is preceded by the path it belongs at, relative to the repository root, and
> the files together make a complete application — nothing is elided. If you would rather read than
> type, the finished version of each file is at the same path in this repository, and diffing against
> it is the fastest way to find what you missed.

### 1. Create the module

This is a Maven module inside the aggregator from Lesson 05, not a standalone project. Spring
Initializr is not involved — the parent POM already supplies the Boot parent, the Spring AI BOM, Java
25 and the shared-module versions, so a generated project would only have to be unpicked.

Create the directory tree:

```bash
mkdir -p 01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/{config,controller,dto,exception,ingestion,service}
mkdir -p 01-naive-rag/src/main/resources
```

Those six packages are the layout the next five lessons fill in:

```
01-naive-rag/src/main/
├── java/com/yourjavaguy/rag/naive/
│   ├── NaiveRagApplication.java     ← this lesson
│   ├── config/                      ← this lesson (06) and Lesson 08
│   ├── controller/                  ← Lessons 08, 09, 10
│   ├── dto/                         ← Lessons 08, 09
│   ├── exception/                   ← Lesson 08
│   ├── ingestion/                   ← Lesson 07
│   └── service/                     ← Lessons 08, 09
└── resources/
    └── application.yml              ← this lesson
```

Then register the module in the root `pom.xml`, in the `<modules>` block you wrote in Lesson 05:

```xml
<modules>
  <module>rag-corpus</module>
  <module>rag-retrieval-metrics</module>
  <module>01-naive-rag</module>
</modules>
```

Forget that line and `mvn install` silently ignores everything you are about to write.

### 2. The module POM

`01-naive-rag/pom.xml`

```xml
<project>
  <parent>
    <groupId>com.yourjavaguy</groupId>
    <artifactId>spring-ai-rag</artifactId>
    <version>0.1.0-SNAPSHOT</version>
  </parent>

  <artifactId>01-naive-rag</artifactId>
  <name>01 Naive RAG</name>
  <description>The baseline. Ingest, embed, top-K, generate — and measure how badly it does.</description>

  <dependencies>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <!-- starter-web no longer brings a Jakarta Validation provider; @Valid on the request record needs one -->
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-validation</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-opentelemetry</artifactId>
    </dependency>

    <!-- Azure OpenAI has no starter of its own in Spring AI 2.0 — it is a mode of this one -->
    <dependency>
      <groupId>org.springframework.ai</groupId>
      <artifactId>spring-ai-starter-model-openai</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.ai</groupId>
      <artifactId>spring-ai-starter-vector-store-pgvector</artifactId>
    </dependency>
    <!-- Apache Tika behind one interface: PDF, Word, HTML, plain text. Needed for POST /documents -->
    <dependency>
      <groupId>org.springframework.ai</groupId>
      <artifactId>spring-ai-tika-document-reader</artifactId>
    </dependency>
    <!-- QuestionAnswerAdvisor moved out of core into its own module in Spring AI 2.0 -->
    <dependency>
      <groupId>org.springframework.ai</groupId>
      <artifactId>spring-ai-vector-store-advisor</artifactId>
    </dependency>

    <dependency>
      <groupId>com.yourjavaguy</groupId>
      <artifactId>rag-corpus</artifactId>
    </dependency>
    <dependency>
      <groupId>com.yourjavaguy</groupId>
      <artifactId>rag-retrieval-metrics</artifactId>
    </dependency>
  </dependencies>

  <build>
    <plugins>
      <plugin>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-maven-plugin</artifactId>
      </plugin>
    </plugins>
  </build>
</project>
```

No versions on any Spring AI artifact — the BOM imported in the parent supplies them.

Three of these dependencies exist for reasons that are not obvious:

**`spring-boot-starter-validation`.** In Spring Boot 4, `starter-web` no longer brings a Jakarta
Validation provider transitively. Without this, `@Valid` on a controller parameter silently does
nothing — no error, no validation. The `@NotBlank` on `AskRequest` would simply never fire.

**`spring-ai-vector-store-advisor`.** `QuestionAnswerAdvisor` was in core in Spring AI 1.x. In 2.0 it
lives in its own artifact, in package
`org.springframework.ai.chat.client.advisor.vectorstore`. A 1.x import will not compile, and the fix
is a dependency rather than an import change.

**`spring-boot-starter-opentelemetry`.** Spring Boot 4's own OTel starter. It **exports** signals; it
does not instrument anything — Micrometer does the instrumenting. It is here per house convention, and
the configuration section below has a warning about it that catches people.

### 3. `application.yml`

`01-naive-rag/src/main/resources/application.yml`

```yaml
spring:
  application:
    name: 01-naive-rag
  threads:
    virtual:
      enabled: true

  datasource:
    url: jdbc:postgresql://localhost:5433/ragdb
    username: rag
    password: rag

  # Defaults are 1MB, which rejects most real PDFs on POST /documents.
  servlet:
    multipart:
      max-file-size: 10MB
      max-request-size: 10MB

  ai:
    # Azure OpenAI has no starter of its own in Spring AI 2.0 — `spring-ai-starter-model-azure-openai`
    # stopped at 1.0.0. Azure is a mode of the OpenAI starter, which is why this block says `openai`.
    openai:
      # No defaults on purpose — a credential in this file would be committed and screen-shared.
      api-key: ${AZURE_OPENAI_API_KEY}
      base-url: ${AZURE_OPENAI_ENDPOINT}
      # What makes the OpenAI starter talk to Azure: deployment-name routing instead of model routing.
      microsoft-foundry: true
      chat:
        deployment-name: ${AZURE_OPENAI_CHAT_DEPLOYMENT:gpt-4.1}
        model: ${AZURE_OPENAI_CHAT_DEPLOYMENT:gpt-4.1}
      embedding:
        deployment-name: ${AZURE_OPENAI_EMBEDDING_DEPLOYMENT:text-embedding-3-large}
        model: ${AZURE_OPENAI_EMBEDDING_DEPLOYMENT:text-embedding-3-large}
        # text-embedding-3-large returns 3072 by default, but pgvector's HNSW index refuses
        # anything over 2000. The v3 models can emit shortened embeddings, so ask for 1536.
        dimensions: 1536
    vectorstore:
      pgvector:
        initialize-schema: true
        table-name: vector_store_azure
        # Must equal the embedding width above, or inserts fail.
        dimensions: 1536
        index-type: hnsw
        distance-type: cosine_distance

server:
  port: 8081

management:
  tracing:
    sampling:
      # Defaults to 0.1 — 90% of traces would silently vanish. Set it explicitly.
      probability: 1.0
```

Walk through the parts that are not self-explanatory.

**`api-key` and `base-url` have no defaults.** `${AZURE_OPENAI_API_KEY}` with no `:fallback` means an
unset variable produces an unresolvable placeholder rather than a plausible wrong value. That is
deliberate: this repository is pushed and screen-shared, and a default here would eventually become a
committed credential. The deployment names *do* have defaults, because a deployment name is not a
secret.

**`deployment-name` and `model` are both set to the same value.** Azure routes by deployment name;
`model` is set alongside it so that logs and metrics report something meaningful rather than blank.
Both the flat form (`spring.ai.openai.chat.model`) and the nested one
(`spring.ai.openai.chat.options.model`) bind in 2.0.

**`initialize-schema: true`** creates the `vector` extension, the table and the HNSW index at startup —
exactly the DDL you wrote by hand in Lesson 03. On a locked-down database where your application user
cannot `CREATE EXTENSION`, this is the flag that fails, and now you know precisely what to ask your DBA
to run.

**`table-name: vector_store_azure`** rather than the default `vector_store`, because embedding width is
a property of the column. A different embedding model needs a different table, and naming the table
after the provider keeps two configurations from colliding on one volume.

**`spring.threads.virtual.enabled: true`** — RAG is almost entirely IO-bound waiting on HTTP calls to
a model provider, which is the case virtual threads exist for.

**`management.tracing.sampling.probability: 1.0`** because the default is `0.1`. Leave it and 90% of
your traces silently vanish, which means you debug the wrong request.

### 4. The OTel export warning

This one catches people, so it is worth its own step.

The repository's `application.yml` has the OTLP exporter configuration commented out:

```yaml
  # Two prefixes because there are two export paths: metrics go through Micrometer's
  # registry, traces and logs through the OTel SDK. Uncomment once a collector is running.
  # Note: OtlpMeterRegistry publishes to localhost:4318 by default even while this stays commented.
  # otlp:
  #   metrics:
  #     export:
  #       url: http://localhost:4318/v1/metrics
  # opentelemetry:
  #   tracing:
  #     export:
  #       otlp:
  #         endpoint: http://localhost:4318/v1/traces
```

**Commenting them out does not disable export.** `OtlpMeterRegistry` defaults to
`http://localhost:4318/v1/metrics` and starts publishing every 60 seconds regardless. The startup log
says so plainly if you read it.

If a collector happens to be listening on 4318 it will quietly receive this repository's metrics; if
not, the pushes fail in the background. Either way, silence in your configuration is not silence on the
wire. Set the URL deliberately to disable it rather than assuming absence means off.

Note also the **two prefixes**, because there are two export paths. Metrics go through Micrometer's
registry (`management.otlp.metrics.export.url`); traces and logs go through the OTel SDK
(`management.opentelemetry.tracing.export.otlp.endpoint`). Configuring one does not configure the
other.

### 5. Fail fast, by name

Now the defensive piece. The goal is to turn this:

```
URISyntaxException: Illegal character in path at index 1
```

into this:

```
ERROR --- c.y.r.naive.config.RequiredEnvironment :
Cannot start: Azure OpenAI is not configured.

  missing:  spring.ai.openai.base-url   (set AZURE_OPENAI_ENDPOINT)

Set them and try again:

  export AZURE_OPENAI_API_KEY=<your-key>
  export AZURE_OPENAI_ENDPOINT=https://<your-resource>.cognitiveservices.azure.com/
```

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/config/RequiredEnvironment.java`

```java
package com.yourjavaguy.rag.naive.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.logging.LoggingApplicationListener;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Without this, a missing endpoint surfaces as an unreadable URISyntaxException during bean creation.
public class RequiredEnvironment implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RequiredEnvironment.class);

    private static final Map<String, String> REQUIRED = new LinkedHashMap<>();

    static {
        REQUIRED.put("spring.ai.openai.api-key", "AZURE_OPENAI_API_KEY");
        REQUIRED.put("spring.ai.openai.base-url", "AZURE_OPENAI_ENDPOINT");
    }

    // After LoggingApplicationListener, otherwise logging is not configured and nothing prints.
    @Override
    public int getOrder() {
        return LoggingApplicationListener.DEFAULT_ORDER + 1;
    }

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        ConfigurableEnvironment environment = event.getEnvironment();

        List<String> missing = REQUIRED.entrySet().stream()
                .filter(entry -> !isResolved(environment, entry.getKey()))
                .map(entry -> entry.getKey() + "   (set " + entry.getValue() + ")")
                .toList();

        if (missing.isEmpty()) {
            return;
        }

        log.error("""

                Cannot start: Azure OpenAI is not configured.

                  missing:  {}

                Set them and try again:

                  export AZURE_OPENAI_API_KEY=<your-key>
                  export AZURE_OPENAI_ENDPOINT=https://<your-resource>.cognitiveservices.azure.com/

                Optional — these fall back to the values in application.yml:

                  export AZURE_OPENAI_CHAT_DEPLOYMENT=<your-chat-deployment>
                  export AZURE_OPENAI_EMBEDDING_DEPLOYMENT=<your-embedding-deployment>
                """, String.join("\n  missing:  ", missing));

        System.exit(1);
    }

    // An unresolvable ${...} placeholder throws rather than returning null.
    private static boolean isResolved(ConfigurableEnvironment environment, String property) {
        try {
            String value = environment.getProperty(property);
            return value != null && !value.isBlank();
        }
        catch (IllegalArgumentException unresolvablePlaceholder) {
            return false;
        }
    }
}
```

Register it on the application, not as a bean — it has to run before beans exist:

`01-naive-rag/src/main/java/com/yourjavaguy/rag/naive/NaiveRagApplication.java`

```java
package com.yourjavaguy.rag.naive;

import com.yourjavaguy.rag.naive.config.RequiredEnvironment;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class NaiveRagApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(NaiveRagApplication.class);
        application.addListeners(new RequiredEnvironment());
        application.run(args);
    }
}
```

Four decisions in there, and each one is load-bearing.

**`ApplicationEnvironmentPreparedEvent`, and both halves of that timing matter.** It fires *after*
property sources are loaded and *before* any bean is created. An `ApplicationRunner` would be far too
late — the `URISyntaxException` happens during bean creation. Reading `System.getenv` from `main` would
be too early, because it cannot see values from `application.yml` or from a
`--spring.ai.openai.api-key=` command-line argument.

**It checks the resolved *property*, not the environment variable.** So it does not care where the
value came from. Supply it by `export`, by direnv, by a command-line argument or by a profile-specific
YAML file, and the check passes.

**`Ordered`, returning `LoggingApplicationListener.DEFAULT_ORDER + 1`.** Without it, this listener runs
*before* logging is configured and the carefully written message never appears anywhere. Which is a
memorable way to spend twenty minutes.

**`isResolved` catches `IllegalArgumentException`.** An unresolvable `${...}` placeholder throws rather
than returning `null` — that is the exact case you are trying to catch, so it has to be handled rather
than propagated.

### 6. Start it

```bash
docker compose up -d
mvn install
mvn -pl 01-naive-rag spring-boot:run
```

Watch for two things in the log. The schema initialisation, and — on a fresh database — ingestion
running. That second part is Lesson 07.

Then deliberately break it:

```bash
AZURE_OPENAI_ENDPOINT= mvn -pl 01-naive-rag spring-boot:run
```

You should get the named error and an exit, not a stack trace. That is the whole point of the listener,
and it is worth seeing work once.

### 7. If you are not using Azure

Everything in this course works against the plain OpenAI API. Remove the Azure-specific lines:

```yaml
spring:
  ai:
    openai:
      api-key: ${OPENAI_API_KEY}
      # no base-url, no microsoft-foundry
      chat:
        options:
          model: gpt-4.1
      embedding:
        options:
          model: text-embedding-3-large
          dimensions: 1536
```

Routing goes back to `model` instead of `deployment-name`, and `base-url` defaults to OpenAI's own
endpoint. Everything downstream — the vector store, the advisor, the metrics — is unchanged, because
none of it knows which provider is behind the `EmbeddingModel` interface.

The `dimensions: 1536` still matters. That constraint is pgvector's, not Azure's.

---

## Try it yourself

1. Set the two `dimensions` values to different numbers — 1536 for the model, 1024 for the column — on
   an empty table. Note that startup succeeds and the schema is created. Then trigger ingestion and read
   where it fails. Explain why this is worse than a startup failure, in terms of both money and
   debugging time.

2. Remove `spring-boot-starter-validation` and POST an empty question to `/ask`:

   ```bash
   curl -s localhost:8081/ask -H 'content-type: application/json' -d '{"question":""}'
   ```

   `@NotBlank` does not fire and there is no error about it. Work out how you would ever notice this in
   a real codebase, and what that suggests about testing validation rather than assuming it.

3. Delete `getOrder()` from `RequiredEnvironment`, unset the endpoint, and run. The application still
   exits with status 1, and the message is gone. Explain the ordering, then decide whether exiting
   silently is better or worse than the original `URISyntaxException`.

4. Start the application with no collector on port 4318 and read the startup log for the metrics
   registry line. Find the URL it reports. Then explain, to someone who has just commented out the OTLP
   block, why their metrics are still being published.

---

## Common mistakes

**Reaching for `spring-ai-starter-model-azure-openai`.**
It stopped at 1.0.0 and is not in the 2.0.0 BOM. Azure is a mode of `spring-ai-starter-model-openai`,
switched on with `microsoft-foundry: true`.

**Setting `spring.ai.model.chat: azure-openai`.**
There is no such value. The selector still says `openai` — the Azure-ness comes from
`microsoft-foundry` and `base-url`.

**Routing by `model` on Azure.**
Azure routes by `deployment-name`. Setting only `model` gives a 404 from inside a bean-creation
failure.

**Letting the two `dimensions` values drift apart.**
Fails at insert time, after embeddings have been computed and billed, not at startup.

**Importing `QuestionAnswerAdvisor` from its 1.x package.**
It moved to `org.springframework.ai.chat.client.advisor.vectorstore` in its own artifact,
`spring-ai-vector-store-advisor`. The fix is a dependency, not an import.

**Assuming `starter-web` still brings a validation provider.**
It does not, in Boot 4. `@Valid` then does nothing at all, silently.

**Believing commented-out OTLP config disables export.**
`OtlpMeterRegistry` publishes to `localhost:4318` by default anyway. Set the URL deliberately.

**Leaving `management.tracing.sampling.probability` at its default.**
It is `0.1`. Nine out of ten traces disappear and you debug a request you cannot see.

---

## Check your understanding

**1. Your `pom.xml` names `spring-ai-starter-model-azure-openai` and Maven cannot resolve it. Why?**

<details>
<summary>Reveal answer</summary>

That artifact stopped at version `1.0.0`. It is not in the Spring AI 2.0.0 BOM and not published to
Maven Central at 2.0.0, so the BOM-supplied version does not exist.

Azure OpenAI is now a *mode* of `spring-ai-starter-model-openai`, enabled with `microsoft-foundry: true`
and a `base-url` pointing at the Azure resource. This is the first thing that breaks when following a
Spring AI 1.x Azure tutorial, and the missing-artifact error gives no hint of the replacement.

</details>

**2. `spring.ai.openai.embedding.dimensions` is 1536 and the pgvector `dimensions` is 3072. When does
this fail?**

<details>
<summary>Reveal answer</summary>

At **insert** time, not startup.

The application starts cleanly, the schema is created with a 3072-wide column, ingestion begins, the
embedding model is called and returns 1536-wide vectors — and the first `INSERT` fails on a type
mismatch.

That is the worst possible timing: late enough that you have paid for embeddings, early enough that you
have gained nothing. The two numbers must agree, and there is no startup validation that they do.

</details>

**3. Why does `RequiredEnvironment` listen for `ApplicationEnvironmentPreparedEvent` rather than
implementing `ApplicationRunner`?**

<details>
<summary>Reveal answer</summary>

Because the failure it prevents happens during bean creation, and an `ApplicationRunner` runs after
every bean is built. By then the `URISyntaxException` has already been thrown.

`ApplicationEnvironmentPreparedEvent` fires after property sources are loaded but before any bean
exists, which is precisely the window needed.

Reading `System.getenv` from `main` would be too early in the other direction: it cannot see values
supplied by `application.yml` or by a `--spring.ai.openai.api-key=` argument. Checking the resolved
*property* means the check does not care where the value came from.

</details>

**4. Why does `RequiredEnvironment` implement `Ordered`?**

<details>
<summary>Reveal answer</summary>

To run *after* `LoggingApplicationListener`, hence
`LoggingApplicationListener.DEFAULT_ORDER + 1`.

Listeners on this event fire in order, and logging is itself configured by one of them. Run before it
and `log.error(...)` goes nowhere — the application still exits with status 1, but the message that
explains why never appears.

A silent exit code 1 is arguably worse than the original stack trace, which makes this one line
load-bearing.

</details>

**5. You commented out the whole OTLP block. Are metrics still being exported?**

<details>
<summary>Reveal answer</summary>

Yes. `OtlpMeterRegistry` defaults to `http://localhost:4318/v1/metrics` and publishes every 60 seconds
regardless of whether you configured a URL. The startup log states the URL it is using.

If something is listening on 4318 it quietly receives this application's metrics; if not, the pushes
fail in the background. To actually disable export you have to set the property deliberately.

Note also that there are two prefixes for two export paths: metrics through Micrometer's registry
(`management.otlp.metrics.export.url`), traces and logs through the OTel SDK
(`management.opentelemetry.tracing.export.otlp.endpoint`). Configuring one leaves the other alone.

</details>

---

## Recap

Azure OpenAI has no starter in Spring AI 2.0 — it is a mode of the OpenAI starter, switched on with
`microsoft-foundry: true` and routed by `deployment-name` rather than `model`. The provider selector
still says `openai`, which is the counter-intuitive part.

The embedding width has to be written twice and the two must agree, because pgvector's HNSW index caps
at 2000 dimensions while `text-embedding-3-large` returns 3072 natively. A mismatch fails at insert
time, after you have paid for the embeddings.

`QuestionAnswerAdvisor` moved to its own artifact. `starter-web` no longer brings a validation
provider. Tracing samples at 10% unless you say otherwise, and the OTLP metrics registry exports to
localhost whether or not you configured it.

And a fifteen-line listener on `ApplicationEnvironmentPreparedEvent` turns the worst error message in
the stack into one that names the variable you forgot — provided it runs after logging is configured.

The application starts. Next it has to put something in the database.

**Next:** [Lesson 07: Ingestion](07-ingestion-and-chunking.md)
