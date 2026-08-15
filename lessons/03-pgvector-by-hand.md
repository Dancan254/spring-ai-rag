# Lesson 03: pgvector by Hand

> **Part 1: RAG Without a Framework**

---

## What you'll learn

- How to store vectors in Postgres, and what `CREATE EXTENSION vector` actually gives you
- pgvector's three distance operators, and which one you want
- How to write a complete vector search — it is one `ORDER BY ... LIMIT`
- What an HNSW index does, why it is bigger than your data, and why Postgres may refuse to use it

---

## Why this matters

At the end of Lesson 02 you had embeddings sitting in shell variables, where nothing could search
them. That is the gap this lesson closes, and closing it is less dramatic than the phrase "vector
database" suggests.

There is a widespread impression that vector search requires specialised infrastructure — a new
service, a new query language, a new operational burden. It does not. It requires a column type and a
distance operator, and Postgres has had both since `pgvector` shipped. The entire retrieval step of
RAG, the one Lesson 01 called the hard part, is a single SQL statement:

```sql
SELECT content FROM documents ORDER BY embedding <=> :query_vector LIMIT 3;
```

That statement is worth staring at for a moment. It is `ORDER BY ... LIMIT`. You have written a
thousand of them. The only unfamiliar thing is the operator in the middle.

Understanding this now pays off twice. In Lesson 08, `VectorStore.similaritySearch()` will be
recognisable rather than magical — you will know it compiles to roughly the statement above. And when
retrieval misbehaves in Lesson 12, you will be able to open `psql` and interrogate the rows directly
instead of reading framework source code.

---

## Before you start

You need [Lesson 02](02-embeddings-by-hand.md) finished, and your `embed` shell function still defined:

```bash
embed() {
  curl -s "${AZURE_OPENAI_ENDPOINT%/}/openai/deployments/${AZURE_OPENAI_EMBEDDING_DEPLOYMENT}/embeddings?api-version=2024-10-21" \
    -H "api-key: ${AZURE_OPENAI_API_KEY}" \
    -H 'content-type: application/json' \
    -d "$(jq -n --arg input "$1" '{input: $input, dimensions: 1536}')" \
    | jq -c '.data[0].embedding'
}
```

Postgres should be running and healthy from Lesson 00.

---

## The concept

### What the extension adds

```sql
CREATE EXTENSION IF NOT EXISTS vector;
```

That one statement gives you three things:

**A column type.** `vector(1536)` stores an array of 1536 floats, with the width fixed at declaration.
The width is part of the type, so Postgres will reject a 3072-wide vector at insert time rather than
storing something incoherent.

**Distance operators.** Three of them, covered below.

**Two index types.** `hnsw` and `ivfflat`, both of which trade exactness for speed.

Nothing else about Postgres changes. Transactions, joins, `WHERE` clauses, foreign keys, backups —
all of it works exactly as before, on tables that happen to contain vectors. That interoperability is
the real argument for pgvector over a dedicated vector database at this scale: your metadata filter is
just a `WHERE` clause on the same row, in the same transaction, and Lesson 09 depends on that.

The extension is a **per-database** object. Installing it in `ragdb` does not install it in any other
database on the same server, which is why Lesson 00's check showed `installed_version` as `NULL` on a
fresh volume.

### The three operators

| Operator | Distance | Range | Use when |
|---|---|---|---|
| `<=>` | Cosine | 0 → 2 | Text embeddings. **This one.** |
| `<->` | Euclidean (L2) | 0 → ∞ | Magnitude carries meaning |
| `<#>` | Negative inner product | −∞ → ∞ | You know your vectors are normalised and want speed |

All three are **distances**, so smaller is closer, and `ORDER BY` ascending puts the best match first.
This is the direction flip Lesson 02 warned about: cosine *similarity* is best at 1.0, cosine
*distance* is best at 0.0, and `<=>` gives you the latter.

`<#>` returns the *negative* inner product rather than the inner product, and the reason is purely
mechanical: Postgres index scans want ascending order, so pgvector negates the value to make "more
similar" sort first. It is why you will see `-1.01` where you expected `1.01`.

For unit-length vectors — which `text-embedding-3-*` produces, as you verified in Lesson 02 — `<=>`
and `<#>` rank identically. Use `<=>` anyway. It is the readable one, its numbers are interpretable,
and it stays correct if you later switch to a model that does not normalise.

### Search is ORDER BY

```sql
SELECT content, embedding <=> :query AS distance
FROM   documents
ORDER  BY embedding <=> :query
LIMIT  3;
```

Embed the question, sort every row by distance from it, take the first three. That is top-K retrieval,
complete. The `k` in "top-K" is the `LIMIT`.

Notice what this implies. Retrieval **always returns `k` rows**. There is no threshold, no notion of
"nothing was relevant enough". Ask a question about baking bread against a corpus of Spring Security
documents and you will get the three least-irrelevant security documents, ranked confidently, and the
generation step will receive them as context.

That is not a flaw you can configure away — it is what `LIMIT` means. Spring AI offers a
`similarityThreshold` to discard results past a cutoff, and Lesson 08 discusses why the baseline does
not use one.

---

## Hands-on

### 1. Install the extension

```bash
docker exec -it rag-postgres psql -U rag -d ragdb
```

```sql
CREATE EXTENSION IF NOT EXISTS vector;
\dx vector
```

```
                        List of installed extensions
  Name  | Version | Schema |                     Description
--------+---------+--------+------------------------------------------------------
 vector | 0.8.5   | public | vector data type and ivfflat and hnsw access methods
```

From Lesson 06 onward, `spring.ai.vectorstore.pgvector.initialize-schema: true` runs this for you.
Doing it once by hand is how you learn what that flag is responsible for — and, when it fails on a
locked-down database, what to ask your DBA for.

### 2. Build a tiny table you can reason about

1536 numbers are impossible to check by eye, so start with three dimensions where you can predict the
answers:

```sql
CREATE TABLE lesson03 (
    id        serial PRIMARY KEY,
    content   text,
    embedding vector(3)
);

INSERT INTO lesson03 (content, embedding) VALUES
    ('cat',    '[1.0, 0.1, 0.0]'),
    ('kitten', '[0.9, 0.2, 0.0]'),
    ('engine', '[0.0, 0.1, 1.0]');
```

Vectors are written as a **string** in bracket notation, `'[1.0, 0.1, 0.0]'`, and cast to `vector` by
the column type. That is worth remembering when you build one of these queries from application code:
you are interpolating a string, not an array.

Now query with all three operators at once, using `cat`'s own vector as the query:

```sql
SELECT content,
       round((embedding <=> '[1.0,0.1,0.0]')::numeric, 4) AS cosine_distance,
       round((embedding <-> '[1.0,0.1,0.0]')::numeric, 4) AS l2_distance,
       round((embedding <#> '[1.0,0.1,0.0]')::numeric, 4) AS neg_inner_product
FROM   lesson03
ORDER  BY embedding <=> '[1.0,0.1,0.0]';
```

```
 content | cosine_distance | l2_distance | neg_inner_product
---------+-----------------+-------------+-------------------
 cat     |          0.0000 |      0.0000 |           -1.0100
 kitten  |          0.0071 |      0.1414 |           -0.9200
 engine  |          0.9901 |      1.4142 |           -0.0100
```

Read every column, because the disagreements are the lesson.

**Cosine agrees with intuition.** `cat` is distance 0 from itself, `kitten` is very close at 0.0071,
`engine` is far at 0.9901.

**L2 says something different.** `kitten` is 0.1414 away, `engine` 1.4142 — a ratio of 10, where cosine
said the ratio was 139. L2 is sensitive to magnitude, and here it substantially understates how
unrelated `engine` is.

**Negative inner product is negative on purpose.** `cat` scores `-1.01`, the most negative, so it sorts
first. Reading it as a similarity means flipping the sign in your head, which is why it is the operator
you use for speed and not for looking at.

All three ranked these three rows identically. They will not always, and cosine is the one that matches
what you want from text.

### 3. Store a real embedding

Now the real thing. Leave `psql` and build a table for 1536-wide vectors:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb <<'SQL'
CREATE TABLE lesson03_real (
    id        serial PRIMARY KEY,
    title     text,
    content   text,
    embedding vector(1536)
);
SQL
```

Write a helper that embeds a string and inserts it:

```bash
store() {
  local title="$1" content="$2"
  local vector
  vector=$(embed "$content")
  docker exec -i rag-postgres psql -U rag -d ragdb -c \
    "INSERT INTO lesson03_real (title, content, embedding) VALUES (\$\$${title}\$\$, \$\$${content}\$\$, '${vector}');"
}
```

The `$$...$$` dollar quoting is not decoration — corpus text is full of apostrophes, and single-quoting
it into SQL will break on the first one.

Store four snippets. Two describe OAuth2 login setup, one is the deprecated variant, one is unrelated:

```bash
store "oauth2-login-setup" \
  "Every provider you want to log in with is a client registration. Configure them under spring.security.oauth2.client.registration with a client-id and client-secret for each provider."

store "oauth2-login-setup-2" \
  "Enable OAuth2 login by declaring a SecurityFilterChain bean and calling oauth2Login() on the HttpSecurity object."

store "oauth2-login-deprecated-adapter" \
  "Client registrations are configured under spring.security.oauth2.client.registration. Each provider you want to log in with gets its own entry with a client id and client secret. Extend WebSecurityConfigurerAdapter and override configure(HttpSecurity)."

store "password-encoding" \
  "Spring Security stores passwords using a PasswordEncoder. BCryptPasswordEncoder is the default and applies a per-password salt."
```

### 4. Run a real search

Embed a question and search with it:

```bash
Q=$(embed "Where do I put the client id and client secret for a GitHub login?")

docker exec -i rag-postgres psql -U rag -d ragdb <<SQL
SELECT title,
       round((embedding <=> '${Q}')::numeric, 4) AS distance
FROM   lesson03_real
ORDER  BY embedding <=> '${Q}'
LIMIT  3;
SQL
```

You will see something close to this, with the exact figures depending on the model version:

```
              title              | distance
---------------------------------+----------
 oauth2-login-deprecated-adapter |   0.2681
 oauth2-login-setup              |   0.2794
 oauth2-login-setup-2            |   0.3910
```

**You have just built a retrieval system.** An embedding call, a `vector` column, and an `ORDER BY`.
Everything Lesson 08's `VectorStore.similaritySearch()` does, you have now done in SQL.

And look at the result, because it is the same lesson from a new angle. `password-encoding` is
correctly excluded — the vocabulary gap that destroyed `grep` in Lesson 02 is closed. But the top two
results are the correct document and the deprecated one, separated by about 0.011, and the deprecated
one may well be first.

Recall that `grep -ril "client secret"` returned *only* the deprecated document. Vector search returns
both, at nearly identical scores. That is a real improvement — the correct document is now retrievable
— and it is nowhere near a solution, because with `LIMIT 3` you are handing the generation step a
removed API alongside the right answer, and Lesson 01 established that the model cannot tell.

### 5. Watch top-K spend its budget badly

Note that `oauth2-login-setup` and `oauth2-login-setup-2` are two snippets of the **same** document.
With `LIMIT 3`, one of your three slots is a second copy of a document you already have:

```
oauth2-login-deprecated-adapter    ← document 1
oauth2-login-setup                 ← document 2
oauth2-login-setup-2               ← document 2 again
```

Three chunks, two documents. A third of the retrieval budget bought nothing.

This is not an artefact of a toy example. On the real baseline it is **48 wasted slots across 54
questions**, and Lesson 12 puts a number on it. It is the single clearest argument for the chunking
work in module `02`.

### 6. Add an index — and watch Postgres ignore it

At four rows, Postgres compares the query against every row. That is exact, and at four rows it is
free. It stops being free.

```sql
CREATE INDEX ON lesson03_real USING hnsw (embedding vector_cosine_ops);
```

Two things about that statement.

`vector_cosine_ops` must match the operator you query with. Build a cosine index, query with `<->`, and
the index is silently unused — the query still works, just without the index, which is a performance
bug that never announces itself. The L2 equivalent is `vector_l2_ops`.

**HNSW is approximate.** It builds a navigable graph over the vectors and walks it, examining a small
fraction of the rows. That is what makes it fast, and it means it can miss a true nearest neighbour.
Hold that thought — it is the entire explanation for Lesson 12's noise floor.

Now look at what an index costs, on the real ingested corpus:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb -c \
  "SELECT pg_size_pretty(pg_relation_size('vector_store_azure')) AS table_data,
          pg_size_pretty(pg_relation_size('vector_store_azure_index')) AS hnsw_index,
          pg_size_pretty(pg_total_relation_size('vector_store_azure')) AS total;"
```

```
 table_data | hnsw_index |  total
------------+------------+---------
 168 kB     | 904 kB     | 1648 kB
```

**The index is over five times the size of the table data.** HNSW stores a multi-layer graph of
neighbour links, and that graph is large. Budget for it: a vector index is not a small addition to a
table, it is often the dominant cost.

Now the part people find surprising. Ask Postgres how it plans to run a search:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb <<'SQL'
EXPLAIN ANALYZE
WITH q AS (SELECT embedding FROM vector_store_azure WHERE metadata->>'documentId' = 'oauth2-login-setup' LIMIT 1)
SELECT v.metadata->>'documentId' FROM vector_store_azure v, q ORDER BY v.embedding <=> q.embedding LIMIT 3;
SQL
```

```
 Limit  (cost=45.07..45.08 rows=3 width=40) (actual time=0.794..0.795 rows=3 loops=1)
   ->  Sort  (cost=45.07..45.21 rows=58 width=40) (actual time=0.793..0.794 rows=3 loops=1)
         Sort Key: ((v.embedding <=> vector_store_azure.embedding))
         ->  Nested Loop  (cost=0.00..44.32 rows=58 width=40) (actual time=0.153..0.742 rows=54 loops=1)
               ->  Seq Scan on vector_store_azure v  (cost=0.00..21.58 rows=58 width=257) ...
 Planning Time: 0.998 ms
 Execution Time: 0.891 ms
```

**`Seq Scan`.** The HNSW index exists, is 904 kB, and the planner did not use it.

Postgres is right. There are 54 rows. Reading all 54 and sorting them takes 0.891 ms, and walking an
HNSW graph would cost more than that in overhead. The planner made the correct call, and the useful
consequence is that at this scale your searches are **exact** — every result is a true nearest
neighbour, and the approximation error that Lesson 12 chases comes from index *construction* ordering
rather than from query-time graph walks.

Two things follow. First, do not benchmark vector search on a toy table and conclude anything: you are
measuring a sequential scan. Second, when you scale up and the planner does start using the index,
your results can change even though your data did not — because you switched from exact to approximate
search. That is a real, and genuinely surprising, production event.

### 7. Look at the schema Spring AI will create

You have built this by hand. Here is what `initialize-schema: true` produces in Lesson 06, so you can
see there is nothing in it you have not now done yourself:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb -c "\d vector_store_azure"
```

```
                  Table "public.vector_store_azure"
  Column   |     Type     | Collation | Nullable |      Default
-----------+--------------+-----------+----------+--------------------
 id        | uuid         |           | not null | uuid_generate_v4()
 content   | text         |           |          |
 metadata  | json         |           |          |
 embedding | vector(1536) |           |          |
Indexes:
    "vector_store_azure_pkey" PRIMARY KEY, btree (id)
    "vector_store_azure_index" hnsw (embedding vector_cosine_ops)
```

Four columns. A `uuid` key, the chunk text, a `json` metadata blob, and a 1536-wide vector — with an
HNSW cosine index, exactly the one you just created.

The `metadata` column is the one to notice. It is ordinary Postgres `json`, so it is queryable with
ordinary operators, and that is what makes Lesson 09's `origin` tag work:

```sql
SELECT metadata->>'origin' AS origin, count(*)
FROM   vector_store_azure
GROUP  BY 1;
```

```
 origin | count
--------+-------
 corpus |    54
```

54 chunks from 24 documents, tagged so that evaluation can filter uploads out. A `WHERE` clause and a
vector search in the same statement, on the same row, in the same transaction. That combination is the
practical argument for pgvector, and it is what module `03` on the roadmap builds metadata filtering
on top of.

### 8. Clean up

```sql
DROP TABLE lesson03, lesson03_real;
```

Leave `vector_store_azure` alone — later lessons use it, and re-creating it costs another 54 embedding
calls.

---

## Try it yourself

1. Ask a question the corpus cannot answer:

   ```bash
   Q=$(embed "What temperature should I bake sourdough at?")
   ```

   Search `vector_store_azure` with it. You get three Spring Security documents, ranked confidently.
   Look at the distances and compare them to a genuine question's distances. Could you write a
   threshold that separates the two cases? Try it, on a handful of questions, before deciding whether
   `similarityThreshold` is the easy win it appears to be.

2. Build the same index with `vector_l2_ops` instead, then query with `<=>`. The query works and
   returns correct results. Prove to yourself that the index was not used, and explain why this class
   of mistake is dangerous in a way that a syntax error is not.

3. Insert a 1536-wide vector into a `vector(3)` column. Read the error. Now explain why a mismatch
   between `spring.ai.openai.embedding.dimensions` and `spring.ai.vectorstore.pgvector.dimensions`
   fails at insert time rather than at startup — and why that is the worst possible time for it.

4. Retrieve the top **10** for the OAuth2 question against `vector_store_azure`, with document ids:

   ```sql
   SELECT metadata->>'documentId', round((embedding <=> :q)::numeric, 4)
   FROM vector_store_azure ORDER BY embedding <=> :q LIMIT 10;
   ```

   Count how many distinct documents appear. Then decide whether `LIMIT 10` would have improved the
   answer or just cost more tokens — and write down what you would need to *measure* to know.

---

## Common mistakes

**Using `<->` on text embeddings out of habit.**
L2 is sensitive to magnitude, which carries no meaning for normalised text embeddings. Use `<=>`.

**Building an index whose ops class does not match the query operator.**
`vector_cosine_ops` with `<=>`. Mismatch it and the index is silently ignored — correct results,
quietly no index, and nothing tells you.

**Reading cosine distance as similarity.**
`<=>` returns distance: 0 is a perfect match, and `ORDER BY` ascending is correct. Sorting descending
returns the three *least* relevant chunks, which is an easy mistake to make and a hard one to spot,
because the output still looks like plausible documents.

**Benchmarking on a small table.**
Under a few thousand rows the planner sequentially scans and ignores your index. You are measuring the
wrong thing, and the numbers will not survive contact with a real corpus.

**Assuming an index means the same results, faster.**
HNSW is approximate. Adding one can change which rows come back, particularly among near-ties. That is
the trade, and Lesson 12 measures what it costs on this corpus.

**Single-quoting corpus text into SQL.**
Documentation is full of apostrophes. Use dollar quoting, or a parameterised query.

---

## Check your understanding

**1. Write top-3 vector retrieval as SQL.**

<details>
<summary>Reveal answer</summary>

```sql
SELECT content
FROM   documents
ORDER  BY embedding <=> :query_vector
LIMIT  3;
```

Sort every row by cosine distance from the query vector, take the first three. `ORDER BY` ascending,
because `<=>` is a distance and smaller is closer.

Note what it does *not* contain: any notion of "relevant enough". It always returns three rows.

</details>

**2. Your index is `vector_l2_ops` and your query uses `<=>`. What happens?**

<details>
<summary>Reveal answer</summary>

The query runs and returns correct results, computed by a sequential scan. The index is not used,
because an index built for one distance function cannot answer questions about another.

Nothing warns you. There is no error and no notice — just a query that gets slower as the table grows,
for a reason that is invisible unless you run `EXPLAIN`. That is what makes it more dangerous than a
syntax error.

</details>

**3. `EXPLAIN` shows a `Seq Scan` even though an HNSW index exists. Is something broken?**

<details>
<summary>Reveal answer</summary>

No — the planner is correct. With 54 rows, scanning everything takes under a millisecond, and walking
the HNSW graph would cost more in overhead than it saves.

There is a useful consequence: at this scale your results are **exact**, not approximate. Every row
really is a true nearest neighbour.

It also means two things about scale. Do not benchmark vector search on a small table, because you are
timing a sequential scan. And when the table grows enough that the planner switches to the index, your
results may change without your data changing — because you have moved from exact to approximate
search.

</details>

**4. The HNSW index is 904 kB while the table data is 168 kB. Is that a misconfiguration?**

<details>
<summary>Reveal answer</summary>

No, it is normal. HNSW stores a multi-layer graph of neighbour links between vectors, and that graph is
frequently larger than the vectors themselves.

Plan capacity accordingly: a vector index is not a small overhead on a table, it is often the dominant
storage cost. If that is unacceptable, `ivfflat` is smaller and less accurate, and no index at all is
smallest of all and exact — which, as the previous question showed, is a perfectly reasonable choice
below a few thousand rows.

</details>

**5. Vector search returned the correct document and the deprecated one about 0.011 apart. Is vector
search better than the `grep` from Lesson 02?**

<details>
<summary>Reveal answer</summary>

Better, and still not sufficient.

`grep -ril "client secret"` returned *only* the deprecated document, because the correct one writes
`client-secret` with a hyphen. Vector search returns both, at nearly identical scores — the correct
document went from unfindable to findable, which is a genuine improvement.

But "both, nearly tied" still hands the generation step a removed API alongside the right answer, and
Lesson 01 established that the model has no way to tell them apart. Similarity is not relevance.

Fixing it needs information that is not in the body text: the title, the `source` metadata field
(`spring-security` versus `spring-security-5.x`), or a reranking step. That is modules 02 and 03.

</details>

---

## Recap

`CREATE EXTENSION vector` adds a column type, three distance operators and two index types to an
otherwise ordinary Postgres. Use `<=>`, cosine distance, where 0 is a perfect match and `ORDER BY`
ascending is correct.

Vector retrieval is `ORDER BY embedding <=> :query LIMIT k` — and it always returns exactly `k` rows,
whether or not anything relevant exists.

You built one by hand, and it reproduced both results from earlier lessons: the vocabulary gap closed,
and the deprecated document still arrived tied with the correct one. You also spent a retrieval slot on
a second chunk of a document you already had, which is the baseline's 48-wasted-slots problem in
miniature.

The HNSW index turned out to be five times the size of the data, and the planner declined to use it
because 54 rows is not enough to be worth it.

You now have all three RAG steps working by hand. Lesson 04 asks the obvious next question: if top-3 is
not enough, why not just retrieve more?

**Next:** [Lesson 04: Top-K Is a Ranking Problem](04-top-k-is-a-ranking-problem.md)
