# Lesson 05: The Corpus — Why the Data Module Has No Framework In It

> **Part 2: The Baseline in Spring AI**

---

## What you'll learn

- Why the shared data lives in its own module with no Spring and no Spring AI in it
- How to read documents off the classpath, and why a manifest file is unavoidable
- What makes a corpus useful for *learning* RAG rather than demonstrating it
- Why the evaluation questions ship with the documents, and why writing them is the real work

---

## Why this matters

This is the first Java in the course, and it deliberately contains nothing about RAG.

That is the point. The claim this repository makes is that each module retrieves better than the last,
and a claim like that is only checkable if every module is measured on **the same documents with the
same questions**. The moment two examples use slightly different data, every number they produce
becomes incomparable, and the repository degenerates into a series of tutorials that each assert they
improved something.

So the corpus is a module, not a folder inside `01-naive-rag`. And it has a second property that
matters more than it looks: it depends on nothing. No Spring, no Spring AI, no vector store. A Spring
AI version bump — and Lesson 06 will show that Spring AI 2.0 broke plenty of 1.x code — cannot change
what the corpus contains or how it reads. That is what makes a number from module 01 comparable to a
number from module 04 six months later.

There is also a lesson here about corpus *design* that is easy to skip and expensive to skip. A corpus
where naive retrieval works teaches you nothing. This one is built so that naive retrieval visibly,
reproducibly fails — and constructing data that fails in an instructive way is a skill.

---

## Before you start

You need [Lesson 04](04-top-k-is-a-ranking-problem.md) finished, plus Java 25 and Maven 3.9 available:

```bash
java -version
mvn -version
```

---

## The concept

### The module graph, and the direction of the arrows

```
rag-corpus  ──►  rag-retrieval-metrics
     │                    │
     └─────────┬──────────┘
               ▼
      01 · 02 · 03 · 04 · 05
```

Two things to read off that diagram.

**The examples do not depend on each other.** Each is a standalone Spring Boot application. You can run
`01-naive-rag` without ever building `03-retrieval-tuning`, and you can delete one without breaking the
rest. That costs some duplication, which the repository accepts deliberately — each example should be
readable on its own, and the right abstraction is not obvious until five of them exist.

**Both shared modules are upstream of everything and depend on nothing.** `rag-corpus` has exactly one
dependency, Jackson, and `rag-retrieval-metrics` has exactly one, `rag-corpus`. Neither imports Spring
or Spring AI.

That second property is a deliberate architectural constraint, and it is worth stating as a rule:
**shared *data* and shared *measurement* must not depend on the thing being measured.** If the metrics
module imported Spring AI, then upgrading Spring AI could change your numbers — and you would have no
way to tell whether a delta came from your improvement or from the framework. The instrument has to be
independent of the experiment.

### Why not a `common/` module?

The obvious next step, once two examples share code, is a `common/` module for everything shared. This
repository refuses, and the reasoning is worth borrowing.

`rag-corpus` and `rag-retrieval-metrics` are shared **data** and shared **measurement**. Neither is
shared *framework code*. There is no `AbstractRagService`, no `RagPipeline` interface, no
`BaseRetriever`. When module 02 needs a different splitter, it writes one — it does not override a
hook in a base class.

The duplication between examples is real and intentional. Each example is meant to be read on its own,
in one sitting, without chasing an inheritance chain into a shared module. And the right abstraction
for "a RAG pipeline" is genuinely not obvious yet; committing to one at module 01 would force modules
02 through 05 into a shape chosen before anyone knew what they needed.

That is a general principle for teaching repositories, and a defensible one for real ones: extract
data and measurement early, extract framework late.

### The classpath cannot list a directory

Here is a mundane fact that shapes the design.

You have 24 Markdown files in `src/main/resources/corpus/`. You want to read all of them. In a plain
directory you would list the directory and iterate. On the **classpath** you cannot reliably do that.

`ClassLoader.getResource("corpus/")` may return a `file:` URL when you are running from `target/classes`
in your IDE, and a `jar:` URL when you are running the packaged application — and the two require
completely different code to enumerate. Spring's `PathMatchingResourcePatternResolver` papers over this
with `classpath*:corpus/*.md`, which is exactly the kind of convenience this module has forbidden
itself, because it means importing Spring.

So the module ships a **manifest**:

```json
[
  { "id": "oauth2-login-setup",
    "title": "Configuring OAuth2 Login in Spring Security",
    "source": "spring-security",
    "file": "oauth2-login-setup.md" },
  ...
]
```

One JSON file listing every document. `Corpus` reads the manifest, then reads each named file by exact
path — and reading a resource by exact path works identically from a directory and from a jar.

The manifest is not a workaround to apologise for. It carries `id`, `title` and `source`, which are
*metadata you need anyway*: `id` is what evaluation scores against, `title` is what the answer cites,
and `source` is the field that distinguishes `spring-security` from `spring-security-5.x` — which is
precisely the information module 03 will use to filter out the deprecated trap. Discovering files
automatically would have given you none of that.

The cost is one rule: **adding a document means dropping in the `.md` and adding a row to the
manifest.** Forget the second step and the document silently does not exist.

### Corpus design: build data that fails

This is the part most tutorials get wrong, and it is worth being explicit about.

A corpus of 24 unrelated documents — one about OAuth2, one about Kafka, one about Docker — makes naive
RAG look excellent. Every question has exactly one plausible match, cosine similarity finds it, and you
conclude that RAG is easy. You have learned nothing, because you built the easy case.

This corpus is 24 documents that are **all about Spring Security**, and several pairs are deliberately
near-identical:

| id | Role | `source` |
|---|---|---|
| `oauth2-login-setup` | The **correct** answer — `SecurityFilterChain` + `oauth2Login()` | `spring-security` |
| `oauth2-login-deprecated-adapter` | The **trap** — same task, via `WebSecurityConfigurerAdapter` | `spring-security-5.x` |
| `authentication-overview` | The **noise** — heavy vocabulary overlap, answers nothing | `spring-security` |
| `form-login-setup` / `form-login-deprecated-adapter` | The same trap again, for form login | |
| `method-security` / `method-security-deprecated` | And again, for method security | |

Three trap pairs, not one. That matters: a single trap could be luck, and Lesson 12 reports that **9 of
54 questions** retrieve a deprecated document. A sixth of the corpus, reproducibly.

Two design rules made that work:

**The deprecated documents do not announce themselves.** Nothing in `oauth2-login-deprecated-adapter.md`
says "this is outdated". It is confident, well-written, and internally consistent, because stale
documentation always is. If it contained the word "deprecated" the embedding would separate it and the
lesson would evaporate.

**The distinguishing information lives only in metadata.** The `source` field says
`spring-security-5.x`. The title says `WebSecurityConfigurerAdapter`. The body text says nothing
useful. That is what forces the fix to be a metadata filter or a reranker rather than a better
embedding model — which is exactly the lesson modules 02 and 03 need to teach.

The documents are original text written for this lab, not copied from the Spring documentation, so they
carry the same MIT licence as the code.

### The questions are the ground truth

54 questions, each naming the documents that *should* be retrieved:

```json
{
  "id": "q-oauth2-client-registration",
  "question": "Where do I put the client id and client secret for a GitHub login?",
  "expectedDocumentIds": ["oauth2-login-setup"]
}
```

That `expectedDocumentIds` list is the entire basis of Part 3. hit@k, MRR and recall@k are all defined
against it, and they inherit its quality exactly: a question with a wrong expected id produces a metric
that is confidently, unfixably wrong.

Which makes writing these the real work, and there are three rules in how these were written.

**Ask in the user's words, not the document's.** `"After logout the user is signed straight back in,
how do I fix it?"` — the document explains RP-initiated logout and end-session endpoints. It shares one
word with the question. Lesson 02 showed `grep` finding nothing here, which is precisely why the
question is worth having: it tests retrieval rather than string matching.

**Most questions expect one document, a few expect two.** Three of the 54 expect two, and they are what
keeps `recall@k` meaningful — with a single expected document, recall is arithmetically identical to
hit@k and tells you nothing new.

**Include questions you expect to fail.** Five currently miss entirely. That is a feature: a benchmark
everything passes has no room to show improvement, and the misses name exactly what modules 02 and 03
have to fix.

Note that the corpus has 24 documents, 54 chunks, and 54 questions. The two 54s are a coincidence and
have nothing to do with each other — worth flagging, because it is a confusing coincidence when you
first read the output.

---

## Hands-on

### 1. The parent POM

If you are building from scratch, start with the aggregator at the repository root.

`pom.xml`

```xml
<project>
  <modelVersion>4.0.0</modelVersion>

  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>4.1.0</version>
    <relativePath/>
  </parent>

  <groupId>com.yourjavaguy</groupId>
  <artifactId>spring-ai-rag</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <packaging>pom</packaging>

  <properties>
    <java.version>25</java.version>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
    <spring-ai.version>2.0.0</spring-ai.version>
  </properties>

  <modules>
    <module>rag-corpus</module>
    <module>rag-retrieval-metrics</module>
    <module>01-naive-rag</module>
  </modules>

  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-bom</artifactId>
        <version>${spring-ai.version}</version>
        <type>pom</type>
        <scope>import</scope>
      </dependency>

      <dependency>
        <groupId>com.yourjavaguy</groupId>
        <artifactId>rag-corpus</artifactId>
        <version>${project.version}</version>
      </dependency>
      <dependency>
        <groupId>com.yourjavaguy</groupId>
        <artifactId>rag-retrieval-metrics</artifactId>
        <version>${project.version}</version>
      </dependency>
    </dependencies>
  </dependencyManagement>
</project>
```

**Spring AI 2.0.0 is built against Spring Boot 4.1.0.** Those two versions move together — check the
Spring AI release notes before bumping Boot on its own. The BOM is imported here so that no module has
to name a Spring AI version.

Note that `rag-corpus` inherits the Spring Boot parent even though it uses no Spring. It does that
purely for dependency *management* — so `jackson-databind` needs no version — and inheriting a parent
is not the same as depending on a framework. Nothing from Spring ends up on the corpus's compile path.

### 2. The corpus POM

`rag-corpus/pom.xml`

```xml
<project>
  <parent>
    <groupId>com.yourjavaguy</groupId>
    <artifactId>spring-ai-rag</artifactId>
    <version>0.1.0-SNAPSHOT</version>
  </parent>

  <artifactId>rag-corpus</artifactId>
  <name>RAG Corpus</name>
  <description>The knowledge base and evaluation questions every example shares.</description>

  <dependencies>
    <dependency>
      <groupId>com.fasterxml.jackson.core</groupId>
      <artifactId>jackson-databind</artifactId>
    </dependency>
  </dependencies>
</project>
```

**One dependency.** Confirm that yourself once, because it is the property the whole design rests on:

```bash
mvn -pl rag-corpus dependency:list | grep -i jackson
```

```
com.fasterxml.jackson.core:jackson-databind:jar:2.21.4:compile
com.fasterxml.jackson.core:jackson-annotations:jar:2.21:compile
com.fasterxml.jackson.core:jackson-core:jar:2.21.4:compile
```

That is **Jackson 2**, under `com.fasterxml.jackson.core`. Spring Boot 4 defaults to **Jackson 3**,
which lives under `tools.jackson` — a different group id, a different package, a genuinely different
artifact. Boot 4's parent still manages Jackson 2 versions for exactly this kind of use.

This module asks for Jackson 2 by name and gets 2.21.4. Since it never touches Spring's
`ObjectMapper` and constructs its own, it is unaffected by whichever Jackson the applications
downstream use. That independence is the point of the module.

### 3. The records

`rag-corpus/src/main/java/com/yourjavaguy/rag/corpus/CorpusDocument.java`

```java
package com.yourjavaguy.rag.corpus;

public record CorpusDocument(String id, String title, String source, String text) {
}
```

`rag-corpus/src/main/java/com/yourjavaguy/rag/corpus/EvalQuestion.java`

```java
package com.yourjavaguy.rag.corpus;

import java.util.List;

public record EvalQuestion(String id, String question, List<String> expectedDocumentIds) {
}
```

Records, because these are immutable data carriers and nothing more. No Lombok, no getters to write, no
builder. `CorpusDocument.text` holds the full document body; the manifest holds everything else.

### 4. Reading it

`rag-corpus/src/main/java/com/yourjavaguy/rag/corpus/Corpus.java`

```java
package com.yourjavaguy.rag.corpus;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class Corpus {

    private static final String MANIFEST = "corpus/index.json";
    private static final String QUESTIONS = "eval/questions.json";
    private static final String CORPUS_DIRECTORY = "corpus/";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private Corpus() {
    }

    public static List<CorpusDocument> documents() {
        return manifest().stream()
                .map(entry -> new CorpusDocument(entry.id(), entry.title(), entry.source(), readText(entry.file())))
                .toList();
    }

    public static List<EvalQuestion> questions() {
        return read(QUESTIONS, new TypeReference<List<EvalQuestion>>() {
        });
    }

    private static List<ManifestEntry> manifest() {
        return read(MANIFEST, new TypeReference<List<ManifestEntry>>() {
        });
    }

    private static <T> T read(String resource, TypeReference<T> type) {
        try (InputStream stream = open(resource)) {
            return OBJECT_MAPPER.readValue(stream, type);
        }
        catch (IOException exception) {
            throw new UncheckedIOException("Failed to read " + resource, exception);
        }
    }

    private static String readText(String file) {
        try (InputStream stream = open(CORPUS_DIRECTORY + file)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException exception) {
            throw new UncheckedIOException("Failed to read " + file, exception);
        }
    }

    // The classpath cannot list a directory, which is why the manifest exists at all.
    private static InputStream open(String resource) {
        InputStream stream = Corpus.class.getClassLoader().getResourceAsStream(resource);
        if (stream == null) {
            throw new IllegalStateException("Missing classpath resource: " + resource);
        }
        return stream;
    }

    private record ManifestEntry(String id, String title, String source, String file) {
    }
}
```

Five decisions in there worth understanding rather than copying.

**Static methods, private constructor.** There is no state and no configuration, so there is nothing to
inject. `Corpus.documents()` is honest about that. Making it an injectable bean would mean importing
Spring, which is the one thing this module must not do.

**`ManifestEntry` is a private nested record.** The manifest's shape is an implementation detail of how
the corpus is stored. Callers get `CorpusDocument`, with the text already loaded. Nothing outside this
class knows a manifest exists.

**`open()` throws on a missing resource rather than returning null.** A `null` `InputStream` fails later,
inside Jackson, with a message that names neither the file nor the reason. Failing here names the
resource, which is the difference between a five-second fix and a twenty-minute one.

**`UncheckedIOException` rather than a checked `IOException`.** A missing classpath resource is a
packaging bug, not a runtime condition a caller can recover from. Forcing every caller to catch it
would add nothing but noise.

**`TypeReference` for the generics.** `readValue(stream, List.class)` gives you a
`List<LinkedHashMap>`, and the failure appears as a `ClassCastException` somewhere else entirely. The
anonymous `TypeReference` subclass preserves the generic type through erasure.

### 5. Add a document

Two steps, and the second is the one people forget.

Drop the file in `src/main/resources/corpus/`:

```bash
cat > rag-corpus/src/main/resources/corpus/session-fixation.md <<'EOF'
# Protecting Against Session Fixation

Spring Security changes the session id on authentication by default...
EOF
```

Then add its row to `src/main/resources/corpus/index.json`:

```json
{
  "id": "session-fixation",
  "title": "Protecting Against Session Fixation",
  "source": "spring-security",
  "file": "session-fixation.md"
}
```

Miss the manifest row and the document is invisible — no error, no warning, it simply is not part of
the corpus. That is the price of the manifest, and it is worth knowing about before it costs you an
afternoon.

If you add documents, remember that every number in this repository was measured on the 24 shipped ones.
Changing the corpus invalidates the baseline, and you will need to re-ingest and re-measure to get a
new one.

### 6. Prove it loads

Write a throwaway `main` to check the wiring end to end:

`rag-corpus/src/main/java/com/yourjavaguy/rag/corpus/CorpusCheck.java` — delete this when you are done

```java
package com.yourjavaguy.rag.corpus;

public class CorpusCheck {

    public static void main(String[] args) {
        var documents = Corpus.documents();
        var questions = Corpus.questions();

        System.out.printf("%d documents, %d characters total%n",
                documents.size(),
                documents.stream().mapToInt(document -> document.text().length()).sum());

        System.out.printf("%d questions, %d expecting more than one document%n",
                questions.size(),
                questions.stream().filter(question -> question.expectedDocumentIds().size() > 1).count());

        documents.stream()
                .filter(document -> document.source().endsWith("5.x"))
                .forEach(document -> System.out.println("  trap: " + document.id()));
    }
}
```

```bash
mvn -q -pl rag-corpus compile exec:java -Dexec.mainClass=com.yourjavaguy.rag.corpus.CorpusCheck
```

```
24 documents, 58970 characters total
54 questions, 3 expecting more than one document
  trap: oauth2-login-deprecated-adapter
  trap: form-login-deprecated-adapter
  trap: method-security-deprecated
```

Three traps, three questions with multiple expected documents, 24 documents. Delete the class
afterwards — it is a check, not a feature.

### 7. Install it

The downstream modules resolve `rag-corpus` from your local repository, so install it once:

```bash
mvn install
```

You need to re-run this whenever you change the corpus or the metrics module. Forgetting is the most
common "but I fixed that" moment in this repository.

---

## Try it yourself

1. Delete a row from `index.json` without deleting the file, then run `CorpusCheck`. Note that nothing
   fails — the count is just lower. Now say what that means for a metrics report, and design a check
   that would catch it. (Comparing the manifest against a hard-coded expected count is one answer;
   there are better ones.)

2. Every `expectedDocumentIds` entry should name a real document. Write a validation that cross-checks
   `questions.json` against `index.json` and reports any id that does not exist. Then argue about
   where it belongs: a test, a startup check, or a build plugin — remembering the repository's stated
   position that this is a lab and has no tests.

3. Add a fourth trap pair on a topic that currently has none — `csrf-protection` and a plausible
   `csrf-protection-deprecated`, say — plus two questions for it. Then predict, before running
   anything, whether hit@k or MRR moves more when you re-measure. Lesson 11 gives you the vocabulary to
   check your prediction.

4. `Corpus.documents()` re-reads every file from the classpath on every call. Find the places in
   `01-naive-rag` and `rag-retrieval-metrics` that call it, work out how often that happens per
   `/evaluate` request, and decide whether caching is worth it. The answer is not obviously yes —
   justify whichever way you land.

---

## Common mistakes

**Adding a document and forgetting the manifest row.**
The document silently does not exist. No error, no warning, no clue.

**Letting the shared modules depend on Spring AI.**
The instrument must not depend on the experiment. If the metrics module imported Spring AI, a framework
upgrade could move your numbers and you would have no way to attribute the change.

**Using `readValue(stream, List.class)`.**
You get a `List<LinkedHashMap>` and a `ClassCastException` somewhere far away. Use `TypeReference`.

**Building a corpus where naive retrieval works.**
Unrelated documents make RAG look easy and teach nothing. The instructive corpus is the one where
several documents are nearly identical and only one is right.

**Writing evaluation questions in the document's vocabulary.**
Then you are testing string matching, not retrieval. Ask in the words a confused user would use.

**Making `expectedDocumentIds` aspirational.**
It is ground truth, and every metric in Part 3 inherits its accuracy. A wrong expected id produces a
metric that is confidently wrong and very hard to debug.

**Forgetting `mvn install` after changing a shared module.**
The examples resolve it from your local repository, so they keep using the old version. This one costs
everybody at least one confused afternoon.

---

## Check your understanding

**1. Why does `rag-corpus` depend on Jackson but not on Spring?**

<details>
<summary>Reveal answer</summary>

It needs to parse two JSON files, and that is all it needs.

Staying free of Spring and Spring AI means a framework upgrade cannot change what the corpus contains
or how it loads. Since the same module feeds every example, that independence is what makes a number
from module 01 comparable to a number from module 04 after a version bump.

It inherits the Spring Boot parent POM for dependency *management* — so `jackson-databind` needs no
version — but nothing from Spring reaches its compile path. Inheriting a parent is not depending on a
framework.

</details>

**2. Why does a manifest file exist instead of listing the directory?**

<details>
<summary>Reveal answer</summary>

Because the classpath cannot be reliably enumerated. `getResource("corpus/")` behaves differently from
a `target/classes` directory than from inside a jar, and handling both without a framework helper is
awkward. Spring's `PathMatchingResourcePatternResolver` solves it, and using it would mean importing
Spring.

The manifest also earns its place independently: it carries `id`, `title` and `source`, which are
metadata you need anyway. `id` is what evaluation scores against, and `source` is the field that
separates `spring-security` from `spring-security-5.x` — the exact information module 03 needs to
filter out the trap. Auto-discovery would have supplied none of it.

</details>

**3. Why is `oauth2-login-deprecated-adapter` written so that nothing in it says "deprecated"?**

<details>
<summary>Reveal answer</summary>

Because real stale documentation never says so. It is confident, well-written and internally
consistent, and it describes an API that no longer exists.

If the word "deprecated" appeared in the body, the embedding would separate it from the correct
document and the whole problem would disappear — along with the lesson. The distinguishing information
deliberately lives only in the title and the `source` metadata field, which is what forces the fix to
be metadata filtering or reranking rather than a better embedding model.

</details>

**4. Three of the 54 questions expect two documents. Why does that matter?**

<details>
<summary>Reveal answer</summary>

Because `recall@k` is meaningless without them.

With a single expected document, recall is arithmetically identical to hit@k — either the one document
came back or it did not. The metric adds no information. Only questions expecting several documents can
show partial retrieval, and one of these three currently scores 0.5.

Three out of 54 is enough to keep the column honest and few enough that recall tracks hit@k closely.
Lesson 11 goes through this properly.

</details>

**5. Why is there no `common/` module for the shared RAG code?**

<details>
<summary>Reveal answer</summary>

Because there is no shared RAG code, deliberately.

`rag-corpus` and `rag-retrieval-metrics` are shared *data* and shared *measurement*, not shared
framework. There is no base service or pipeline interface: when module 02 needs a different splitter it
writes one rather than overriding a hook.

Two reasons. Each example should be readable on its own in one sitting, without chasing an inheritance
chain. And the right abstraction for "a RAG pipeline" is not obvious yet — committing to one at module
01 would force modules 02 through 05 into a shape chosen before anyone knew what they needed.

Extract data and measurement early; extract framework late.

</details>

---

## Recap

The corpus is a module rather than a folder, because every example must be measured on identical data
for the numbers to mean anything. It has one dependency — Jackson 2, `com.fasterxml.jackson.core`,
distinct from Boot 4's default Jackson 3 — and no Spring, so a framework upgrade can never move the
baseline.

A manifest exists because the classpath cannot be listed, and it turned out to carry the `id`, `title`
and `source` metadata you needed anyway — `source` being the field that later separates the trap from
the correct document.

The corpus is built to fail: 24 documents all about Spring Security, three deliberate trap pairs where
a deprecated document mirrors a current one, and nothing in the body text to tell them apart. The 54
questions are ground truth, written in a user's vocabulary rather than the document's, and include
questions that currently miss.

Next, the framework arrives — along with the two configuration traps that cost the most time to
rediscover.

**Next:** [Lesson 06: Wiring Spring AI to Azure OpenAI](06-wiring-spring-ai.md)
