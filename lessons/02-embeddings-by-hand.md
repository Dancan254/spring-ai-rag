# Lesson 02: Embeddings — Turning Meaning Into 1536 Numbers

> **Part 1: RAG Without a Framework**

---

## What you'll learn

- Why keyword search fails on the questions people actually ask — demonstrated on this corpus
- What an embedding is, without hand-waving about "semantic space"
- How to compute similarity between two pieces of text using only `curl` and `jq`
- Why this course asks for 1536 dimensions from a model whose default is 3072

---

## Why this matters

In Lesson 01 you retrieved a document by reading. That works for 24 documents and stops working
somewhere around 200, so the obvious next step is to search for keywords.

It is worth being precise about why that fails, because "keyword search is not semantic" is a slogan
and slogans do not stick. So instead of asserting it, this lesson demonstrates it on the actual corpus
in this repository, with a real question from the real evaluation set — and the result is worse than
"keyword search misses the right document". It returns the **wrong** document, alone, with total
confidence.

Once you have seen that, embeddings stop being a fashionable technique and become the obvious repair.

---

## Before you start

You need [Lesson 01](01-what-rag-actually-is.md) finished, and your Azure environment variables
exported. All the file paths below are relative to:

```bash
cd rag-corpus/src/main/resources/corpus
```

---

## The concept

### Watch keyword search fail

The evaluation set in `rag-corpus` contains this question:

```json
{
  "id": "q-oauth2-client-registration",
  "question": "Where do I put the client id and client secret for a GitHub login?",
  "expectedDocumentIds": ["oauth2-login-setup"]
}
```

A perfectly ordinary question, and the phrase "client secret" is right there in it. So search for it:

```bash
grep -ril "client secret" .
```

```
oauth2-login-deprecated-adapter.md
```

**One hit, and it is the wrong document.**

Not "the right document plus some noise". Not "nothing found, fall back to something else". Keyword
search confidently returned the single document describing an API that was removed in Spring Security
6, and did not return the correct document at all.

Look at why:

```bash
grep -in "client-secret\|client secret" oauth2-login-setup.md oauth2-login-deprecated-adapter.md
```

```
oauth2-login-deprecated-adapter.md:18:you want to log in with gets its own entry with a client id and client secret:
oauth2-login-deprecated-adapter.md:28:            client-secret: ${GITHUB_CLIENT_SECRET}
oauth2-login-setup.md:32:            client-secret: ${GITHUB_CLIENT_SECRET}
oauth2-login-setup.md:36:            client-secret: ${GOOGLE_CLIENT_SECRET}
```

There it is. The correct document contains `client-secret` — the hyphenated YAML property key — and
never writes the words "client secret" as prose. The deprecated document happens to have a sentence
that spells it out.

A hyphen. The entire retrieval outcome turned on a hyphen.

You can patch this specific case — strip punctuation, add stemming, tokenise on word boundaries. And
then you meet the next question:

```json
{
  "id": "q-oidc-logout",
  "question": "After logout the user is signed straight back in, how do I fix it?",
  "expectedDocumentIds": ["oidc-logout"]
}
```

```bash
grep -ril "signed straight back in" .
```

Nothing. Of course nothing — nobody writes documentation in the words of the person who is confused.
The document explains OIDC end-session endpoints and RP-initiated logout. The user describes a symptom.
They share the word "logout" and essentially nothing else, and searching for "logout" alone returns
six files including CSRF protection.

This is **vocabulary mismatch**, and it is the fundamental problem in search. The person asking and the
person who wrote the answer chose different words for the same thing. Every keyword technique — TF-IDF,
BM25, stemming, synonym lists — is an attempt to narrow that gap, and all of them are working with the
wrong unit. They compare *strings*. The question is about *meaning*.

### What an embedding actually is

An embedding is a list of numbers that locates a piece of text as a point in space, arranged so that
text with similar meaning lands nearby.

Start with two dimensions, which you can draw:

```mermaid
flowchart TB
    subgraph space["A 2-D 'meaning space' (a lie, but a useful one)"]
        direction TB
        A["'How do I configure OAuth2 login?'<br/>(0.9, 0.8)"]
        B["'Setting up login with GitHub'<br/>(0.85, 0.75)"]
        C["'How do I encode passwords?'<br/>(0.2, 0.9)"]
        D["'The cat sat on the mat'<br/>(-0.7, -0.4)"]
    end
```

The first two are close because they mean nearly the same thing, despite sharing almost no words. The
third is somewhat near — still Spring Security — and the fourth is far away, because it is about
nothing relevant at all.

Now the honest version: it is not two dimensions, it is **1536**, and no individual dimension means
anything you could name. There is no "security-ness" axis. The model learned an arrangement in which
distance correlates with meaning, and the individual coordinates are not interpretable. You cannot look
at dimension 412 and say what it represents, and nobody can.

That is fine. You never need to interpret a coordinate. You only ever need to compare two points, and
comparing points is arithmetic.

### Comparing two points

Two vectors, two questions you could ask: how far apart are they, and do they point the same way.
Embeddings use the second one — **cosine similarity**, the cosine of the angle between the vectors.

| Cosine similarity | Angle | Meaning |
|---|---|---|
| `1.0` | 0° | Identical direction |
| `~0.6` | ~53° | Related |
| `0.0` | 90° | Unrelated |
| `-1.0` | 180° | Opposite direction |

Direction rather than distance, because magnitude carries no useful information here. In practice you
will rarely see a negative value between two pieces of ordinary text; the interesting range is roughly
0.3 to 0.9, and what matters is not the absolute number but which of two candidates scores higher.

You will meet the same quantity in three different costumes in this course, so it is worth naming them
all now:

| Name | Range | Best is | Where you see it |
|---|---|---|---|
| Cosine similarity | −1 → 1 | highest | This lesson, computed by hand |
| Cosine distance | 0 → 2 | lowest | pgvector's `<=>` operator, Lesson 03 |
| Spring AI score | 0 → 1 | highest | `document.getScore()`, Lesson 08 |

Cosine distance is simply `1 − similarity`. They are the same measurement, and mixing up which
direction is "good" is a genuine and common source of confusion when you first read a pgvector query.

---

## Hands-on

### 1. A helper for embedding text

You will embed a lot of short strings. Define a shell function:

```bash
embed() {
  curl -s "${AZURE_OPENAI_ENDPOINT%/}/openai/deployments/${AZURE_OPENAI_EMBEDDING_DEPLOYMENT}/embeddings?api-version=2024-10-21" \
    -H "api-key: ${AZURE_OPENAI_API_KEY}" \
    -H 'content-type: application/json' \
    -d "$(jq -n --arg input "$1" '{input: $input, dimensions: 1536}')" \
    | jq -c '.data[0].embedding'
}
```

Building the request body with `jq -n` rather than string interpolation means quotes and apostrophes in
your input do not break the JSON. Test it:

```bash
embed "How do I configure OAuth2 login in Spring Security?" | jq 'length'
```

```
1536
```

### 2. Look at one

```bash
embed "OAuth2 login" | jq '.[0:8]'
```

```json
[
  -0.020446476,
  0.0016838837,
  -0.010021476,
  0.019543983,
  -0.0074376026,
  0.011700456,
  -0.033115234,
  0.0059183375
]
```

Small signed floats, clustered around zero. There is nothing to interpret and nothing to be impressed
by — this is what meaning looks like when a model writes it down. The whole vector is 1536 of these.

### 3. Check whether they are unit vectors

Here is a fact worth verifying rather than believing, because it has a practical consequence:

```bash
V=$(embed "OAuth2 login")
jq -n --argjson v "$V" '[ $v[] | . * . ] | add | sqrt'
```

```
0.9999999...
```

The vector has length 1. OpenAI's `text-embedding-3-*` models return **normalised** vectors, including
when you shorten them with the `dimensions` parameter.

The consequence: for unit vectors, cosine similarity *is* the dot product, because dividing by the
magnitudes divides by 1. That makes similarity a single pass of multiply-and-add, which is why vector
search over millions of rows is feasible at all.

Do not assume it for every model. Verify it, as you just did, when you switch providers.

### 4. Compute similarity between two texts

```bash
cosine() {
  jq -n --argjson a "$1" --argjson b "$2" '
    def dot($x; $y): reduce range(0; ($x | length)) as $i (0; . + ($x[$i] * $y[$i]));
    def norm($x): dot($x; $x) | sqrt;
    dot($a; $b) / (norm($a) * norm($b))
  '
}
```

Now settle the question that broke `grep`:

```bash
Q=$(embed "Where do I put the client id and client secret for a GitHub login?")
CORRECT=$(embed "Every provider you want to log in with is a client registration. Configure them under spring.security.oauth2.client.registration with a client-id and client-secret for each.")
UNRELATED=$(embed "Spring Security stores passwords using a PasswordEncoder. BCrypt is the default.")

echo "correct:   $(cosine "$Q" "$CORRECT")"
echo "unrelated: $(cosine "$Q" "$UNRELATED")"
```

You will see something in the region of:

```
correct:   0.72
unrelated: 0.31
```

Your exact numbers will differ — they depend on the model version — but the *ordering* is the point and
it is robust.

Look at what just happened. The question says "client secret"; the matching text says `client-secret`.
The question says "GitHub login"; the text says "provider you want to log in with". The question says
"where do I put"; the text says "configure them under". They share almost no exact tokens, and the
embedding scored them 0.72 while scoring an unrelated Spring Security sentence 0.31.

That is the vocabulary gap closing. No stemming, no synonym list, no query expansion — the model
learned during training that these phrasings occupy the same region of space.

### 5. Now find the limit

Embeddings are not magic, and it is important to see the failure before you trust them. Compare the
question against text from the **deprecated** document:

```bash
DEPRECATED=$(embed "Client registrations are configured under spring.security.oauth2.client.registration. Each provider you want to log in with gets its own entry with a client id and client secret.")

echo "correct:    $(cosine "$Q" "$CORRECT")"
echo "deprecated: $(cosine "$Q" "$DEPRECATED")"
```

The two scores come out close — often within a few hundredths, and the deprecated one sometimes wins.

This is not a bug and it is not a bad embedding model. Read the two sentences: they describe the same
task, in the same vocabulary, at the same level of detail. **They mean nearly the same thing, and the
embedding correctly reports that they mean nearly the same thing.**

The information that distinguishes them — that one is for Spring Security 5.x and describes a class
deleted in version 6 — is not in the text. It is in the document's title, in its `source` metadata
field, and in knowledge about the framework's release history. An embedding of the body text cannot
recover what the body text does not say.

That sentence is the thesis of this entire repository. Embeddings fixed vocabulary mismatch. They did
not fix *relevance*, and no amount of better embedding will, because the problem is not in the vectors.
Lesson 04 measures the damage, and modules 02 and 03 on the roadmap are about attacking it with
chunking and with metadata.

### 6. The dimensions decision

You have been passing `"dimensions": 1536` without justification. Here is the justification, and it is
a real constraint you will hit the moment you change embedding models.

`text-embedding-3-large` returns **3072** numbers by default. Ask for them:

```bash
curl -s "${AZURE_OPENAI_ENDPOINT%/}/openai/deployments/${AZURE_OPENAI_EMBEDDING_DEPLOYMENT}/embeddings?api-version=2024-10-21" \
  -H "api-key: ${AZURE_OPENAI_API_KEY}" -H 'content-type: application/json' \
  -d '{"input": "OAuth2 login"}' | jq '.data[0].embedding | length'
```

```
3072
```

And **pgvector's HNSW index refuses any column wider than 2000 dimensions.** Configure the obvious
thing and schema creation dies with:

```
ERROR: column cannot have more than 2000 dimensions for hnsw index
```

Three ways out, and the choice matters:

| Option | Cost |
|---|---|
| Drop the HNSW index, use a flat scan | Every query reads every row. Fine at 54 rows, not at 54,000 |
| Switch to `text-embedding-3-small` | 1536 natively, slightly lower quality |
| Ask `-3-large` for 1536 | Keep the index and most of the quality |

This course takes the third. The v3 embedding models are trained so that a prefix of the vector is
still a usable embedding — you can truncate and renormalise without the result becoming nonsense, which
is not true of embedding models in general. The `dimensions` parameter does exactly that server-side.

Two consequences to carry into Lesson 06:

**The number has to be written twice and the two must agree.** Once for what the model returns, once
for how wide the Postgres column is. Disagreement fails at *insert* time, not at startup, so ingestion
gets most of the way through before it blows up.

**Embedding width is a property of the column, not the query.** Changing embedding model means a new
column width, which means a new table — you cannot mix 1536- and 3072-wide vectors in one table, and
you cannot compare them if you could. That is why `application.yml` names its table
`vector_store_azure` rather than `vector_store`.

### 7. Determinism, and what it costs

Embed the same text twice:

```bash
A=$(embed "OAuth2 login"); B=$(embed "OAuth2 login")
[ "$A" = "$B" ] && echo "identical" || echo "different"
```

```
identical
```

Byte for byte. Embedding is deterministic — same input, same model, same vector, every time.

Remember this. In Lesson 12 you will find that re-ingesting the identical corpus moves the MRR metric
by a few thousandths, and the obvious suspect is embedding non-determinism. It is not. You have just
ruled it out, and the real cause is somewhere else entirely.

The cost: one API call per chunk at ingestion, and one per question at query time. This corpus is 54
chunks, so a full ingest is 54 calls. Trivial here; the habit of counting them is not.

---

## Try it yourself

1. Build a small ranking by hand. Embed the question `"How do I turn on annotation based method
   authorization?"` and compare it against one sentence from each of `method-security.md` and
   `method-security-deprecated.md`. Which wins? Lesson 12 reports what the full pipeline does with this
   exact question, and the answer is uncomfortable.

2. Find the limit of "meaning". Score these three against `"How do I configure OAuth2 login?"`:

   ```
   "How do I set up login with GitHub?"          (different words, same meaning)
   "How do I configure OAuth2 logout?"           (one word different, different meaning)
   "OAuth2 login configuration is not covered."  (same words, opposite meaning)
   ```

   The third is the interesting one. Predict its score before you run it, then explain the result. What
   does it tell you about whether embeddings understand negation?

3. Does length matter? Embed a single word, a sentence, and three paragraphs from any corpus document,
   and score each against a specific question. You have just discovered the central tension of
   chunking, which Lesson 07 has to resolve: long chunks carry more context, and their embeddings are
   more diluted.

4. Embed the *title* `"Configuring OAuth2 Login in Spring Security"` and the *title*
   `"Setting Up OAuth2 Login with WebSecurityConfigurerAdapter"`, and score both against the question.
   The titles separate more cleanly than the bodies did in step 5 above. What does that suggest about
   what should be embedded — and why might including titles in the chunk text be a cheap improvement?

---

## Common mistakes

**Expecting a dimension to mean something.**
No individual coordinate is interpretable. Only comparisons between whole vectors carry information.

**Comparing embeddings from different models.**
A vector from `text-embedding-3-large` and one from `-3-small` are not in the same space. The
arithmetic will run happily and the numbers are meaningless. Change the model, re-embed everything.

**Comparing embeddings of different widths.**
A 1536-wide and a 3072-wide vector cannot be compared at all — pgvector will refuse, which is the good
outcome, because silently doing it would be worse.

**Assuming a high score means "correct".**
It means "similar". The correct document and the deprecated one score nearly identically because they
genuinely are nearly identical. Similarity is not relevance, and that gap is what Part 3 measures.

**Setting the model's `dimensions` and forgetting the column's.**
Ingestion runs, embeds a batch, and fails on insert. The two numbers in `application.yml` must match.

**Assuming every embedding model returns unit vectors.**
`text-embedding-3-*` does. Verify with the norm check before you rely on dot product being cosine.

---

## Check your understanding

**1. `grep -ril "client secret"` returned only the deprecated document, and missed the correct one. Why?**

<details>
<summary>Reveal answer</summary>

The correct document writes it as `client-secret`, the hyphenated YAML key, and never spells the phrase
out in prose. The deprecated document happens to contain the sentence "...gets its own entry with a
client id and client secret".

`grep` compares strings, and a hyphen makes two strings different. That is vocabulary mismatch in its
purest form, and the result is worse than a miss: it is a confident, single-result answer that is
exactly wrong.

Embeddings compare meaning, and score the correct document highly despite the hyphen.

</details>

**2. Cosine similarity 1.0, 0.0 and −1.0 — what does each mean?**

<details>
<summary>Reveal answer</summary>

`1.0` — the vectors point in the same direction; the texts mean the same thing. `0.0` — perpendicular;
unrelated. `−1.0` — opposite directions.

In practice, ordinary text pairs land between about 0.3 and 0.9, and you almost never see negatives.
The absolute value matters less than the ranking: what you need to know is which candidate scores
*higher*, not whether 0.62 is a good number in the abstract.

pgvector's `<=>` reports cosine *distance*, which is `1 − similarity`, so there lower is better.

</details>

**3. Why does this course ask for 1536 dimensions from a model whose default is 3072?**

<details>
<summary>Reveal answer</summary>

Because pgvector's HNSW index refuses columns wider than 2000 dimensions, and 3072 exceeds that. The
naive configuration fails at schema creation with `column cannot have more than 2000 dimensions for
hnsw index`.

The alternatives are dropping the index for a flat scan — every query reads every row, which does not
scale — or switching to `text-embedding-3-small`. Asking `-3-large` for 1536 keeps the index and most
of the quality, and it works because the v3 models are trained so a truncated vector is still usable.

The number then has to appear twice and match: `spring.ai.openai.embedding.dimensions` and
`spring.ai.vectorstore.pgvector.dimensions`.

</details>

**4. Embedding is deterministic. Does that mean a search over embeddings always returns the same order?**

<details>
<summary>Reveal answer</summary>

No — and this is worth getting wrong now rather than in Lesson 12.

Embedding is deterministic: identical input gives byte-identical output, which you verified. But the
*search* runs through an HNSW index, which is an **approximate** nearest-neighbour structure. A
rebuilt index can return near-ties in a different order.

On this corpus, near-ties are everywhere by design, so re-ingesting the same 24 documents moves MRR by
a few thousandths while hit@k does not move at all. Lesson 12 measures that noise floor, which is the
number you need before you can claim any improvement is real.

</details>

**5. The correct document and the deprecated document score almost identically against the question.
Is the embedding model performing badly?**

<details>
<summary>Reveal answer</summary>

No. It is performing correctly, and that is the problem.

Both documents describe the same task, in the same vocabulary, at the same depth. They genuinely mean
nearly the same thing, so a model that reports high similarity is right.

What distinguishes them is not in the body text at all — it is in the title, in the `source` metadata
(`spring-security` versus `spring-security-5.x`), and in knowledge of the framework's release history.
No embedding of the body can recover information the body does not contain.

That is why the fix is not a better embedding model. It is chunking (module 02) and metadata filtering
and reranking (module 03).

</details>

---

## Recap

Keyword search fails on real questions because the asker and the author choose different words — and on
this corpus it fails in the worst possible way, returning the deprecated document alone because the
correct one hyphenates `client-secret`.

An embedding is 1536 numbers locating text as a point in space, arranged so that similar meaning lands
nearby. No coordinate is interpretable; only comparisons are. Cosine similarity measures the angle,
appears as cosine *distance* in pgvector, and — because these vectors are unit length — is just a dot
product.

You also found the limit: embeddings closed the vocabulary gap and did nothing at all about the
deprecated document, because similarity is not relevance.

You now have vectors, and they are sitting in your shell where nothing can search them. Lesson 03 puts
them in Postgres.

**Next:** [Lesson 03: pgvector by Hand](03-pgvector-by-hand.md)
