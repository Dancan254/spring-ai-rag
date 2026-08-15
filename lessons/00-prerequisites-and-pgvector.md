# Lesson 00: Prerequisites, pgvector, and a Model You Can Call

> **Part 0: Setup**

---

## What you'll learn

- What software and model access you need, and how to confirm you have both
- How to start a Postgres with pgvector, and what every line of that Compose file does
- Why the database port is 5433 and not the one you expect
- How to prove your embedding model works *before* any Java exists to blame

---

## Why this matters

RAG has two external dependencies, and both of them fail quietly.

The first is a vector database. Yours will be Postgres with the `pgvector` extension, which is a
deliberate choice: you already know Postgres, you already know SQL, and `pgvector` adds one column
type and three operators. There is no new query language to learn and no separate service to operate.
When something looks wrong in Lesson 12, you can open `psql` and *look at the rows*. That is worth
more than any specialised vector database's feature list while you are learning.

The second is a model provider. You need two models — one that turns text into vectors, and one that
writes answers — and the failure modes there are worse. A wrong API key produces a 401 you can read.
A wrong *deployment name* produces a 404 buried inside a Spring bean-creation stack trace. A model
that returns 3072 numbers when your database column holds 1536 produces nothing at all until the
first row is inserted, several seconds into ingestion, long after startup said everything was fine.

So this lesson does both setups by hand, with `curl` and `psql`, and verifies each one independently.
Every minute spent here is a stack trace you do not have to read in Lesson 06.

---

## Before you start

Nothing. This is the first lesson.

---

## The concept

### One container, two roles

```mermaid
flowchart LR
    subgraph host["Your machine"]
        PSQL["psql / curl<br/>localhost:5433"]
        APP["Spring Boot<br/>(from Lesson 05)"]
    end

    subgraph docker["Docker"]
        PG[("rag-postgres<br/>Postgres 17 + pgvector")]
    end

    subgraph cloud["Azure OpenAI"]
        EMB["text-embedding-3-large<br/>text → 1536 numbers"]
        CHAT["gpt-4.1<br/>prompt → answer"]
    end

    PSQL --> PG
    APP --> PG
    APP --> EMB
    APP --> CHAT
```

Postgres is doing two jobs at once here, and it is worth separating them in your head early.

It is a **store**: rows of text with their vectors, which is nothing more exotic than a table with an
unusual column type. And it is a **search engine**: given a query vector, return the rows whose
vectors are closest. Those are different jobs with different failure modes. Storage fails loudly, at
insert time, with a type error. Search fails *silently*, by returning three rows that are all
plausible and one of which is wrong — which is the entire subject of Part 1.

### Why 5433

The Compose file publishes Postgres on **5433**, not 5432:

```yaml
ports:
  - "5433:5432"
```

The container still listens on 5432 internally; only the host-side port moved. This is not a stylistic
choice. Port 5432 is the default for every Postgres on earth, so on a working developer's machine it is
usually already taken by another project — and the failure when it is taken is genuinely confusing,
because Compose either refuses to bind or, worse, your application connects successfully to *the wrong
database* and reports that the corpus table does not exist.

The cost of moving the port is that you must remember it in every `psql`, every JDBC URL, and every
`docker exec`. It appears throughout this course as `5433`, and `application.yml` hard-codes it:

```yaml
spring.datasource.url: jdbc:postgresql://localhost:5433/ragdb
```

### Two models, two jobs

RAG needs both, and beginners routinely try to use one for both jobs.

| Model | Job | Called | Output |
|---|---|---|---|
| `text-embedding-3-large` | Turn text into a vector | Once per chunk at ingestion, once per question | 1536 (or 3072) numbers |
| `gpt-4.1` | Write an answer from retrieved text | Once per `/ask` | Words |

The embedding model never sees your question and your documents together, and it never writes
anything. It maps text to coordinates. The chat model has no idea a database exists; it receives a
prompt containing your question *and* the retrieved text, already assembled, and completes it.

Everything RAG does happens in between those two calls. Lesson 01 takes that seriously.

---

## Hands-on

### 1. Check your software

| Tool | Minimum | Check with |
|---|---|---|
| Docker | 24 | `docker --version` |
| Docker Compose | v2 | `docker compose version` |
| `curl` | any | `curl --version` |
| `jq` | 1.6 | `jq --version` |

Run all four now. If `docker compose version` works but `docker-compose version` does not, you have
v2, which is what you want. `jq` is not strictly required but every command in this course pipes JSON
through it, and reading an unformatted embedding response is genuinely unpleasant.

Java and Maven are not needed until Lesson 05, where the first code appears. When you get there you
will want:

| Tool | Minimum | Check with |
|---|---|---|
| Java | 25 | `java -version` |
| Maven | 3.9 | `mvn -version` |

This repository targets **Java 25**, the current long-term-support release, and **Spring Boot 4.1.0**.
Spring Boot 4 will run on Java 17, but the code here uses records, text blocks and `Math.clamp`, so do
not fight it — upgrade when you reach Part 2.

### 2. Start Postgres

The Compose file lives at the repository root. If you are building from scratch, create
`docker-compose.yml`:

```yaml
services:
  postgres:
    image: pgvector/pgvector:pg17
    container_name: rag-postgres
    environment:
      POSTGRES_DB: ragdb
      POSTGRES_USER: rag
      POSTGRES_PASSWORD: rag
    ports:
      # 5433 on the host: 5432 is routinely taken by another project's Postgres.
      - "5433:5432"
    volumes:
      - rag-postgres-data:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U rag -d ragdb"]
      interval: 5s
      timeout: 3s
      retries: 10

volumes:
  rag-postgres-data:
```

Four things in there are worth understanding rather than copying.

**`pgvector/pgvector:pg17`** is stock Postgres 17 with the `vector` extension compiled in and
available. It is not a different database. Everything you know about Postgres still applies, and if
you already run Postgres 17 you could install the extension yourself instead — the image just saves
you the step. The tag is pinned, because `latest` would silently move you to a new major version on
some future `docker compose pull` and take your data volume's compatibility with it.

**`POSTGRES_PASSWORD: rag`** is a plaintext credential in a committed file, which is fine *here* and
nowhere else. This database holds public Spring Security documentation on a laptop, it is not exposed
outside Docker's published port, and every real secret in this repository — the Azure key especially —
lives in an environment variable precisely because this one does not. Lesson 06 comes back to that
distinction, because the temptation to put "just the endpoint" in `application.yml` is strong and the
endpoint is the half that identifies your resource.

**The named volume** `rag-postgres-data` is what makes embeddings survive a restart. That matters more
here than in an ordinary project, because embeddings cost money: re-creating this database means
re-embedding 54 chunks, and while that is pennies at this scale, the habit of treating an embedding
index as expensive is the correct one. Lesson 07 builds a guard specifically to avoid paying twice.

**The healthcheck** runs `pg_isready`, which asks Postgres whether it is accepting connections rather
than asking Docker whether the container exists. Those are different claims, and the next step is
about the difference.

Start it:

```bash
docker compose up -d
```

The first run downloads the image, so expect a minute or two.

### 3. Wait for healthy, not started

```bash
docker compose ps
```

Read the `STATUS` column, not the presence of a row:

```
NAME           IMAGE                    COMMAND                  SERVICE    CREATED         STATUS                   PORTS
rag-postgres   pgvector/pgvector:pg17   "docker-entrypoint.s…"   postgres   6 seconds ago   Up 5 seconds (healthy)   0.0.0.0:5433->5432/tcp
```

`Up 5 seconds` describes the container. `(healthy)` describes the Postgres process inside it. A
container reporting `(health: starting)` will refuse your connection, and on first start Postgres does
a full `initdb` before it listens, so there is a real window — usually a few seconds — where the row
exists and the database does not answer.

Nothing in this Compose file depends on the healthcheck, because there is only one service. It is there
because you will read it, and because in a stack with an application service you would gate startup on
it with `depends_on: condition: service_healthy`.

### 4. Confirm pgvector is actually available

A running Postgres is not necessarily a Postgres that can hold vectors. Ask it:

```bash
docker exec rag-postgres psql -U rag -d ragdb \
  -c "select version();" \
  -c "select name, default_version, installed_version from pg_available_extensions where name = 'vector';"
```

```
                                                           version
------------------------------------------------------------------------------------------------------------------------------
 PostgreSQL 17.11 (Debian 17.11-1.pgdg12+2) on x86_64-pc-linux-gnu, compiled by gcc (Debian 12.2.0-14+deb12u1) 12.2.0, 64-bit
(1 row)

  name  | default_version | installed_version |                       comment
--------+-----------------+-------------------+------------------------------------------------------
 vector | 0.8.6           | 0.8.5             | vector data type and ivfflat and hnsw access methods
(1 row)
```

Two columns, two different meanings, and the difference catches people.

`default_version` is what the image ships and what `CREATE EXTENSION` would install right now.
`installed_version` is what is installed **in this database** — and it is `NULL` on a fresh volume,
because an extension is a per-database object, not a per-server one. If yours shows `NULL`, that is
correct and expected; nothing has created it yet.

You do not have to run `CREATE EXTENSION` by hand. In Lesson 06 you will set:

```yaml
spring.ai.vectorstore.pgvector.initialize-schema: true
```

and Spring AI creates the extension, the table and the index on startup. Lesson 03 does it manually
anyway, once, so that you have seen what that flag actually does rather than trusting it.

The version numbers above differ (`0.8.6` available, `0.8.5` installed) simply because that database
had the extension created under an earlier image build. It is harmless, and `ALTER EXTENSION vector
UPDATE` closes the gap if you care.

### 5. Get model access

You need an Azure OpenAI resource with **two deployments**:

| Deployment of | Used for | This course assumes |
|---|---|---|
| A chat model | Writing answers | `gpt-4.1` |
| An embedding model | Text → vectors | `text-embedding-3-large` |

In Azure, a "deployment" is a name *you* choose that points at a model. This is the single biggest
difference from the plain OpenAI API and the source of most configuration pain: OpenAI routes by model
name, Azure routes by deployment name, and they are only the same string if you happened to name your
deployment after the model. Lesson 06 shows exactly where that distinction lands in `application.yml`.

If you are using OpenAI directly rather than Azure, everything in this course works — you will change
a handful of properties in Lesson 06, and the `curl` below becomes the standard OpenAI endpoint. The
concepts do not change at all.

### 6. Put the credentials in your environment

Four variables:

```bash
export AZURE_OPENAI_API_KEY=<your-key>
export AZURE_OPENAI_ENDPOINT=https://<your-resource>.cognitiveservices.azure.com/
export AZURE_OPENAI_CHAT_DEPLOYMENT=<your-chat-deployment>
export AZURE_OPENAI_EMBEDDING_DEPLOYMENT=<your-embedding-deployment>
```

The application reads these from the environment and nowhere else, so use whatever mechanism you
like — a plain `export`, a `.env` file, direnv, your password manager, Vault. The repository includes
`.envrc.example` for [direnv](https://direnv.net) users as *one* option:

```bash
dotenv_if_exists ~/.config/ai/azure-openai.env
```

That keeps the actual key in `~/.config/ai/azure-openai.env` with `chmod 600`, outside the repository
entirely, where rotating it once updates every project that sources it.

The only rule that matters is that the key never lands in a file you commit. This repository gets
screen-shared during workshops, which is why `application.yml` contains `${AZURE_OPENAI_API_KEY}` and
not a default.

### 7. Prove the embedding model works

This is the important step, and the one people skip.

```bash
curl -s "${AZURE_OPENAI_ENDPOINT%/}/openai/deployments/${AZURE_OPENAI_EMBEDDING_DEPLOYMENT}/embeddings?api-version=2024-10-21" \
  -H "api-key: ${AZURE_OPENAI_API_KEY}" \
  -H 'content-type: application/json' \
  -d '{"input": "How do I configure OAuth2 login in Spring Security?", "dimensions": 1536}' \
  | jq '{model, dims: (.data[0].embedding | length), first_five: .data[0].embedding[0:5], usage}'
```

The `${AZURE_OPENAI_ENDPOINT%/}` strips a trailing slash if you have one, so the URL does not end up
with `//openai`. Azure tolerates the double slash; your future self reading the command does not.

A working response looks like this:

```json
{
  "model": "text-embedding-3-large",
  "dims": 1536,
  "first_five": [
    -0.020446476,
    0.0016838837,
    -0.010021476,
    0.019543983,
    -0.0074376026
  ],
  "usage": {
    "prompt_tokens": 11,
    "total_tokens": 11
  }
}
```

Check three things, in this order.

**`dims` is 1536.** Not 3072. You asked for 1536 with the `"dimensions": 1536` field, and Lesson 02
explains at length why that number and not the model's native 3072. If you get 3072 back, your model
does not support shortened embeddings, and you have a decision to make in Lesson 06.

**`model` names the model, not your deployment.** You called a URL containing your *deployment* name
and Azure told you which *model* answered. If those differ, that is normal — but it is also how you
catch the classic mistake of pointing your embedding deployment name at a chat model.

**`usage.prompt_tokens` exists.** You are being billed per token, on ingestion and on every question.
At this corpus size that is trivially cheap, but the number is worth watching once so the cost stops
being abstract.

If you get `401`, the key is wrong. If you get `404 DeploymentNotFound`, the deployment name is wrong —
and note it is the *deployment* name in the URL, not the model name.

### 8. Prove the chat model works

```bash
curl -s "${AZURE_OPENAI_ENDPOINT%/}/openai/deployments/${AZURE_OPENAI_CHAT_DEPLOYMENT}/chat/completions?api-version=2024-10-21" \
  -H "api-key: ${AZURE_OPENAI_API_KEY}" \
  -H 'content-type: application/json' \
  -d '{"messages": [{"role": "user", "content": "Reply with exactly the word: ready"}]}' \
  | jq -r '.choices[0].message.content'
```

```
ready
```

Two deployments, two endpoints, two independent confirmations. When Lesson 06's Spring Boot
application fails to start, you will know the credentials are not the cause, and that eliminates most
of the search space.

### 9. Stopping without losing your data

```bash
docker compose stop      # stop, keep everything
docker compose start     # bring it back
docker compose down      # remove the container, keep the volume
docker compose down -v   # remove the container AND delete every embedding
```

The `-v` deletes the named volume, and with it the extension, the table and every vector you have paid
to compute. Use `stop` and `start` between lessons.

You will genuinely want `down -v` exactly twice in this course — once in Lesson 03 if you want to see
schema creation from nothing, and once in Lesson 07 if you want to watch ingestion run for real
instead of skipping. Both lessons say so explicitly. Any other time, it just costs you money.

---

## Try it yourself

1. Embed two different sentences and compare their token counts:

   ```bash
   "How do I configure OAuth2 login in Spring Security?"
   "OAuth2"
   ```

   The vectors come back the same length both times, even though one input is five times longer. Explain
   why an embedding's length is fixed by the model and not by the input, and what that implies about how
   much a 300-token chunk and a 3-token chunk can each "hold".

2. Embed the same sentence twice and diff the two responses byte for byte. They are identical.
   Now predict: does that mean a search over these embeddings will always return results in the same
   order? Write your answer down — Lesson 12 tells you whether you were right, and the reason is not
   the one most people guess.

3. Ask for `"dimensions": 3072` instead of 1536. It works, and the response is twice the size. Now
   look at the pgvector documentation for the HNSW index and work out why this course does not use it.

4. Run the embedding `curl` with `AZURE_OPENAI_EMBEDDING_DEPLOYMENT` set to your **chat** deployment.
   Read the error carefully. It is a different error from a nonexistent deployment, and telling those
   two apart saves real time later.

---

## Common mistakes

**Connecting to 5432 out of habit.**
Every `psql`, JDBC URL and GUI client in this course needs `5433`. If you get "database ragdb does not
exist", you have almost certainly reached a *different* Postgres that was already running on 5432.

**Assuming `Up` means ready.**
`docker compose ps` shows a running container several seconds before Postgres accepts connections, and
first start is slower because of `initdb`. Read the `(healthy)` marker.

**Confusing the deployment name with the model name.**
Azure routes by deployment. `text-embedding-3-large` is a model; your deployment might be called
`embeddings-prod`. The URL takes the deployment. Lesson 06 shows the property that trips over this.

**Expecting `installed_version` to be populated on a fresh volume.**
Extensions are per-database. A brand-new volume shows `NULL`, and that is correct — nothing has run
`CREATE EXTENSION` yet.

**Putting the key in `application.yml` "just for now".**
It gets committed. It always gets committed. The environment variable indirection exists so that the
repository is safe to push and safe to screen-share, and "just for now" is how that guarantee dies.

**Running `docker compose down -v` between lessons.**
It deletes every embedding, which means re-running ingestion and paying for it again. Use `stop`.

---

## Check your understanding

**1. `docker compose ps` shows `rag-postgres` as `Up 2 seconds (health: starting)` and your `psql`
connection is refused. Is that a bug?**

<details>
<summary>Reveal answer</summary>

No. The container has started but Postgres has not finished initialising, so it is not yet accepting
connections. On a first start it also has to run `initdb`, which takes several seconds.

`Up` is a claim about the container; `(healthy)` is a claim about the process inside it. The
healthcheck runs `pg_isready`, which asks the database directly, and that is the signal to wait for.

</details>

**2. `pg_available_extensions` shows `vector` with `installed_version` as `NULL`. Can you store
vectors?**

<details>
<summary>Reveal answer</summary>

Not yet. The extension is *available* to install but has not been installed **in this database**.
Extensions are per-database objects, so a fresh volume always looks like this.

`CREATE EXTENSION IF NOT EXISTS vector;` fixes it, and from Lesson 06 onward
`spring.ai.vectorstore.pgvector.initialize-schema: true` does it for you at startup — along with
creating the table and the HNSW index.

</details>

**3. You call the embeddings endpoint and get `404 DeploymentNotFound`, but your key is definitely
correct and the model definitely exists. What is wrong?**

<details>
<summary>Reveal answer</summary>

The **deployment** name in the URL does not match a deployment on your resource.

Azure OpenAI does not route by model name the way the OpenAI API does. A deployment is a name you
chose, pointing at a model, and the URL path is `/openai/deployments/<your-deployment-name>/embeddings`.
If you deployed `text-embedding-3-large` under the name `embeddings-prod`, then `embeddings-prod` is
what belongs in the URL — using the model name gets a 404.

A wrong key gives `401`, not `404`, which is how you tell the two apart quickly.

</details>

**4. Why does this course run Postgres on host port 5433 when the container itself still uses 5432?**

<details>
<summary>Reveal answer</summary>

Because 5432 is the default for every Postgres installation, so it is frequently already occupied on a
developer machine — and the failure mode when it is occupied is bad. Either Compose cannot bind the
port, or your application connects successfully to a completely different Postgres and reports that
the table does not exist, which sends you debugging the wrong thing.

Only the host side moved. Inside the Docker network Postgres still listens on 5432, which is why the
healthcheck and any container-to-container traffic use the normal port.

</details>

**5. You verified both models with `curl`. Why bother, when Lesson 06's application would have told
you the same thing?**

<details>
<summary>Reveal answer</summary>

Because it would not have told you the same thing — it would have told you something much worse.

A missing or malformed endpoint surfaces during Spring bean creation as
`URISyntaxException: Illegal character in path at index 1`, wrapped in a bean-creation failure that
names neither the property nor the environment variable. A wrong embedding deployment fails later
still, part-way through ingestion.

Two `curl` commands eliminate the entire category before any framework is involved. That is also why
`01-naive-rag` ships a `RequiredEnvironment` listener that fails fast by name — Lesson 06 builds it.

</details>

---

## Recap

You started a Postgres 17 with pgvector on port 5433, confirmed the extension is available, and
learned that "available" and "installed in this database" are different claims. You put four
environment variables in your shell and proved both models answer — the embedding model returning 1536
numbers for a sentence, the chat model returning a word.

You also met the shape of the thing: a store that fails loudly and a search that fails quietly, an
embedding model that maps text to coordinates and a chat model that has never heard of your database.

No code yet, and none until Lesson 05.

**Next:** [Lesson 01: What RAG Actually Is](01-what-rag-actually-is.md)
