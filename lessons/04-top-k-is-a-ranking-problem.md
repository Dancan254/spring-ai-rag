# Lesson 04: Top-K Is a Ranking Problem

> **Part 1: RAG Without a Framework**

---

## What you'll learn

- Why "just retrieve more" is the wrong instinct, measured rather than asserted
- What a retrieval slot costs, and why the budget is smaller than you think
- Why chunks of the same document crowd each other out — with a number from this corpus
- Why a 0.002 gap between two documents decides your answer, and what that implies for Part 3

---

## Why this matters

By the end of Lesson 03 you had a working retrieval system and two visible problems. The deprecated
document arrived tied with the correct one, and one of your three slots went to a second chunk of a
document you already had.

The instinct at this point is universal and wrong: **raise `k`**. If top-3 missed something, take
top-10. Context windows are large. The model can sort it out.

This lesson is about why that does not work. Not as an opinion — as a measurement you will run against
the ingested corpus in your own database. The result is that raising `k` buys you progressively less
and costs you progressively more, and the reason is that top-K retrieval is not a *lookup* problem
where more results means more coverage. It is a **ranking** problem, and in a ranking problem the only
thing that matters is what comes first.

Getting this straight is what makes Part 3 make sense. If retrieving more were the fix, you would need
no metrics — you would need a bigger `LIMIT`. The reason `rag-retrieval-metrics` exists, and the reason
it reports MRR alongside hit rate, is that "did we find it" and "did we find it *first*" are different
questions with different answers.

---

## Before you start

You need [Lesson 03](03-pgvector-by-hand.md) finished. The queries below run against
`vector_store_azure`, the table holding the ingested corpus — 54 chunks from 24 documents. If that
table does not exist yet in your database, the deterministic SQL in this lesson will not run; do
Lesson 07 first and come back, or read this one and return to the hands-on afterwards.

Your `embed` function from Lesson 02 should still be defined for the parts that use it.

---

## The concept

### `k` is a budget, not a limit

Reread the retrieval statement from Lesson 03:

```sql
SELECT content FROM documents ORDER BY embedding <=> :query LIMIT 3;
```

There is no threshold in there. No condition. Nothing that can decide "none of these are good enough".
Postgres sorts every row and hands back the first three, and it will do that whether the best match is
a perfect answer or a document about something else entirely.

So `k` is not "how many relevant documents to return". It is **how many slots you are buying**, and
every slot is spent whether or not it earns its place.

That reframing matters because slots are not free:

| What a slot costs | Why |
|---|---|
| Input tokens | You pay for every retrieved chunk on every request |
| Latency | More tokens in, slower response, on every request |
| Attention | The model's accuracy degrades as irrelevant context grows |
| A chance to mislead | Every wrong chunk is one the model may answer from |

The last two are the ones people discount. Adding a chunk is not neutral-if-useless. A chunk that is
plausible but wrong is *actively harmful*, because the model has no way to know it is wrong — it was
handed to the model labelled as relevant context, which is the whole mechanism from Lesson 01.

### Precision and recall, and why RAG lives on the wrong side of the trade

Two ancient search metrics, and RAG has an unusual relationship with them.

**Recall** — of the documents that should have been found, how many were? Raising `k` improves recall,
always. Take enough and you will eventually retrieve everything.

**Precision** — of the documents returned, how many should have been? Raising `k` degrades precision,
almost always, because you are adding progressively worse matches to the bottom of the list.

In classic search you can tolerate low precision, because a human is reading the results. A user
scanning ten links discards the seven irrelevant ones instantly and at no cost. Human eyes are an
excellent, free reranker.

RAG has no such reader. The model does not skim and discard — it reads everything you give it as
context and treats all of it as relevant. There is no free filtering step downstream.

So RAG needs precision at small `k` far more than it needs recall at large `k`, which is exactly the
regime where ranking quality dominates and volume does not help.

### Ranking, not lookup

Here is the distinction in one comparison.

A **lookup** returns everything matching a condition. `WHERE id = 42` either finds the row or does not.
Widening the condition genuinely finds more.

A **ranking** sorts everything by a score and cuts. There is no condition. Every row is in the result
set, just further down. Raising `k` does not find new documents — it lowers the cutoff on a list that
already contained everything.

Which means: **if the right document ranks 40th, raising `k` from 3 to 10 does not help you.** It gives
you seven more wrong documents. The fix is to make the right document rank higher, which is a scoring
problem, not a limit problem.

---

## Hands-on

### 1. Watch the ranking, one document at a time

The clearest way to see this is to use a chunk of the correct document as the query and look at what
sits nearest to it. This is fully deterministic — no API call, no cost, and identical every time you
run it:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb <<'SQL'
WITH q AS (
  SELECT embedding FROM vector_store_azure
  WHERE metadata->>'documentId' = 'oauth2-login-setup' LIMIT 1
)
SELECT v.metadata->>'documentId' AS doc,
       round((v.embedding <=> q.embedding)::numeric, 4) AS cosine_distance
FROM   vector_store_azure v, q
ORDER  BY 2 ASC
LIMIT  12;
SQL
```

```
               doc               | cosine_distance
---------------------------------+-----------------
 oauth2-login-setup              |          0.0000
 oauth2-login-setup              |          0.1088
 oauth2-login-deprecated-adapter |          0.1262
 oauth2-custom-provider          |          0.1738
 oauth2-login-setup              |          0.1913
 form-login-setup                |          0.2233
 oauth2-login-deprecated-adapter |          0.2262
 oauth2-login-deprecated-adapter |          0.2354
 form-login-setup                |          0.2354
 authentication-overview         |          0.2660
 jwt-resource-server             |          0.2758
 oauth2-client-credentials       |          0.2854
```

Work down that list with `k` in mind. The first row is the query matching itself at distance 0, so
discount it.

**At k=3** you have `oauth2-login-setup` twice and `oauth2-login-deprecated-adapter` once. Two distinct
documents, one of which is the trap, in three slots.

**At k=5** you have added `oauth2-custom-provider` and a *third* chunk of `oauth2-login-setup`. Two
extra slots bought exactly one new document.

**At k=10** you have picked up `oauth2-login-deprecated-adapter` twice more, `form-login-setup` twice,
and `authentication-overview`. Five extra slots, three new documents, and two of them are the trap
document again.

Nothing improved by going deeper. The trap document did not go away — it multiplied.

### 2. Measure it across the whole corpus

One example is an anecdote. Run it over every chunk in the corpus, using each as a query in turn, and
count how many *distinct documents* appear in its top-k:

```bash
docker exec -i rag-postgres psql -U rag -d ragdb <<'SQL'
WITH ranked AS (
  SELECT q.id AS qid,
         v.metadata->>'documentId' AS doc,
         row_number() OVER (PARTITION BY q.id ORDER BY v.embedding <=> q.embedding) AS rn
  FROM   vector_store_azure q
  JOIN   vector_store_azure v ON v.id <> q.id
),
per AS (
  SELECT qid, k, count(DISTINCT doc) AS distinct_docs
  FROM   ranked, (VALUES (1), (3), (5), (10)) AS ks(k)
  WHERE  rn <= k
  GROUP  BY qid, k
)
SELECT k,
       round(avg(distinct_docs), 2) AS avg_distinct_docs,
       round(avg(k - distinct_docs), 2) AS avg_wasted
FROM   per GROUP BY k ORDER BY k;
SQL
```

```
 k  | avg_distinct_docs | avg_wasted
----+-------------------+------------
  1 |              1.00 |       0.00
  3 |              2.41 |       0.59
  5 |              3.59 |       1.41
 10 |              6.63 |       3.37
```

The `v.id <> q.id` excludes each chunk matching itself, so these are genuine neighbours.

Read the third column as a percentage of `k` and the shape becomes clear:

| k | Wasted slots | Wasted share |
|---|---|---|
| 3 | 0.59 | 20% |
| 5 | 1.41 | 28% |
| 10 | 3.37 | 34% |

**Raising `k` makes the waste worse, not better — proportionally as well as absolutely.** Going from 3
to 10 more than triples your token cost and returns 6.63 distinct documents instead of 2.41. You paid
for 7 extra slots and received 4.2 extra documents, each one a worse match than everything above it.

This is not a quirk of this corpus. It is what happens whenever documents are split into chunks:
chunks of the same document are, unsurprisingly, each other's nearest neighbours. They were written by
the same person about the same topic in the same vocabulary. Every one of them that surfaces displaces
a *different* document that might have been the answer.

The real baseline, measured against actual questions rather than chunk-as-query, is worse still: **48
wasted slots across 54 questions at top-3**, which is 29.6% of the entire retrieval budget. Lesson 12
reads that number in full.

### 3. Ask what raising k would cost you

Multiply it out for the real pipeline. Chunks are ~300 tokens:

| k | Tokens per request | Distinct documents |
|---|---|---|
| 3 | ~900 | 2.41 |
| 10 | ~3000 | 6.63 |

Triple the input tokens on every single request, forever, to raise distinct-document coverage by
about 2.7x — while raising the number of near-miss documents in the context faster than that, and
therefore raising the chance the model answers from the wrong one.

There are corpora where that trade is worth taking. What matters is that it *is* a trade, with a cost
you can compute, and not a free improvement.

### 4. Now do it with a real question

The measurements above use chunks as queries because that is reproducible without spending anything.
The real pipeline uses questions, so run one — this costs a single embedding call:

```bash
Q=$(embed "How do I configure OAuth2 login in Spring Security?")

docker exec -i rag-postgres psql -U rag -d ragdb <<SQL
SELECT metadata->>'documentId' AS doc,
       round((embedding <=> '${Q}')::numeric, 4) AS distance
FROM   vector_store_azure
ORDER  BY embedding <=> '${Q}'
LIMIT  10;
SQL
```

Look at where `oauth2-login-deprecated-adapter` lands, and at the gap between it and
`oauth2-login-setup`. Then try the question the repository documents as its sharpest case:

```bash
Q=$(embed "How do I turn on annotation based method authorization?")
```

The repository records this measured result for that question:

```
method-security-deprecated   0.5756     ← @EnableGlobalMethodSecurity, removed in Spring Security 6
method-security              0.5734
```

**0.0022 apart.** Two thousandths of a point separate a current API from one that was deleted, and the
deleted one is winning.

Your run may order them the other way, and that is not a contradiction — it is the point. Lesson 12
shows that rebuilding the index re-orders pairs this close, which is why the repository quotes MRR as a
range rather than a figure.

Sit with the size of that number. No amount of raising `k` fixes it, because both documents are already
retrieved at k=2. The problem is not coverage. It is *order*, and order is decided by a gap smaller
than the noise in the measurement.

### 5. So what does fix it?

Three things, and none of them is `k`.

**Better chunks.** The wasted slots come from one document occupying several. Split on document
structure — sections, headings — instead of a fixed token count, and each chunk becomes a coherent unit
that surfaces once. This is module `02` on the roadmap, and the number it has to move is hit@k.

**Metadata.** The information distinguishing the correct document from the trap is not in the body
text; it is in the `source` field, which says `spring-security` for one and `spring-security-5.x` for
the other. That is a `WHERE` clause on the `metadata` column, alongside the vector search, in the same
statement — which Lesson 03 showed pgvector can do. Module `03`.

**Reranking.** Retrieve 20 cheaply, then score those 20 with something more expensive and accurate — a
cross-encoder, or the LLM itself — and keep the best 3. This is the standard answer to "the right
document is retrieved but ranks badly", and it moves MRR specifically. Also module `03`.

Notice the shape of all three: they change *what ranks where*, not how much is returned.

And notice what you cannot do yet. Every one of those is a change you would make hoping it helps, with
no way to know whether it did — because a 0.0022 gap is not something you can eyeball, and "the answer
looked better" is not evidence. That is why the next thing this repository builds is not module 02. It
is the measurement harness.

---

## Try it yourself

1. Find the corpus's worst near-tie. For each chunk used as a query, compute the distance gap between
   its first and second neighbour from a *different* document, and sort ascending. How many pairs sit
   within 0.01 of each other? Those are the pairs whose order is decided by nothing meaningful.

2. Take the threshold idea seriously before dismissing it. Embed five real questions from
   `rag-corpus/src/main/resources/eval/questions.json` and five questions about something else
   entirely. Record the top-1 distance for each. Is there a single cutoff that separates the two
   groups? Try it before you decide whether `similarityThreshold` is the easy win it looks like.

3. Recompute the table in step 2 with `k` = 2, 4, 6, 8, 20. Plot wasted share against `k`. Where does
   the curve flatten, and what does that tell you about the largest `k` worth paying for on this corpus?

4. Reason about the fix without building it. If chunking were perfect — one chunk per document — what
   would `avg_wasted` be at k=3? Now say what would happen to hit@k, and what would happen to the
   *quality* of each chunk's embedding when a whole document is squeezed into one vector. You have just
   found the trade-off module 02 has to navigate.

---

## Common mistakes

**Raising `k` to fix a ranking problem.**
If the right document ranks 40th, top-10 does not contain it either. You have bought seven more wrong
documents. Fix the score, not the limit.

**Assuming irrelevant context is harmless.**
Model accuracy degrades as irrelevant context grows, and a plausible-but-wrong chunk is worse than
useless — it is a candidate answer the model cannot recognise as bad.

**Forgetting that `k` counts chunks, not documents.**
Top-3 is three *chunks*. On this corpus that averages 2.41 documents, and on the real baseline it is
worse. Your effective document budget is always smaller than `k`.

**Treating a threshold as an obvious win.**
`similarityThreshold` sounds like it prevents irrelevant results. In practice distances for good and
bad questions overlap heavily, so any cutoff that filters the noise also drops real answers. Measure
before adopting one — exercise 2.

**Reading a 0.002 gap as a real difference.**
It is smaller than the run-to-run variation from rebuilding the index. Lesson 12 quantifies that, and
the discipline it implies is: know your noise floor before you quote a delta.

**Deciding a change helped because the answers read better.**
Fluency is constant. It was constant when the retrieval was wrong. Without a metric you are grading
prose, not retrieval.

---

## Check your understanding

**1. The right document ranks 40th. Does raising `k` from 3 to 10 help?**

<details>
<summary>Reveal answer</summary>

No. It gives you seven more wrong documents and the same missing answer.

This is the lookup-versus-ranking distinction. A lookup with a wider condition genuinely matches more
rows. A ranking already contains every row — raising `k` only lowers the cutoff on a list where the
right document is still 40th.

You have to change what the score does, not how many results you take: better chunking, metadata
filtering, or reranking.

</details>

**2. Why is low precision acceptable in a web search and not in RAG?**

<details>
<summary>Reveal answer</summary>

Because a web search has a human reader, and a human is a free and excellent reranker. Ten links with
three good ones is a fine result — the user discards the seven instantly at no cost.

RAG has no such reader. The model consumes everything it is given as relevant context and cannot skim
or discard. Irrelevant chunks cost tokens, cost latency, degrade accuracy, and supply candidate answers
the model cannot recognise as wrong.

So RAG needs precision at small `k`, which is the regime where ranking quality matters and volume does
not help.

</details>

**3. At k=10 this corpus averages 6.63 distinct documents. Where did the other 3.37 slots go?**

<details>
<summary>Reveal answer</summary>

To chunks of documents already in the list.

Chunks from the same document are each other's nearest neighbours — same author, same topic, same
vocabulary — so once one surfaces, its siblings tend to surface too. Each repeat displaces a
*different* document that might have been the answer.

The share gets worse as `k` grows: 20% wasted at k=3, 34% at k=10. The real question-driven baseline is
29.6% at top-3 — 48 wasted slots across 54 questions.

Fixing it is a chunking problem, which is module 02.

</details>

**4. Two documents score 0.5756 and 0.5734. Which does the model see first, and does it matter?**

<details>
<summary>Reveal answer</summary>

The one at 0.5756 — and on this corpus that is `method-security-deprecated`, describing
`@EnableGlobalMethodSecurity`, removed in Spring Security 6.

It matters twice over. Rank order determines what the model reads first, and position influences which
document it answers from. And a 0.0022 gap is *below the noise floor*: rebuilding the HNSW index can
swap two documents that close, which moves that question's reciprocal rank from 1.0 to 0.5 with no
change to your data or your code.

That is why the repository quotes MRR as a range (0.861–0.870), and why Lesson 12 insists on measuring
the noise floor before claiming any improvement.

</details>

**5. You have four ideas for improving retrieval. What do you build first?**

<details>
<summary>Reveal answer</summary>

The measurement harness.

Every improvement here is a change of a few thousandths in a ranking you cannot see. "The answers look
better" is not evidence — fluency was identical when retrieval was wrong. Without a metric you cannot
distinguish a real improvement from noise, or from a change that helped one question and broke two
others.

That is why `rag-retrieval-metrics` is built second in this repository, immediately after the corpus
and *before* `01-naive-rag`. Part 3 builds it, and Lesson 10 argues the ordering properly.

</details>

---

## Recap

`k` is a budget of slots, not a limit on relevant results. Every slot costs tokens, latency and
attention, and is spent whether or not it earns its place — retrieval always returns exactly `k` rows,
with no notion of "nothing here was good enough".

You measured what raising it buys on this corpus: 0.59 wasted slots at k=3, 3.37 at k=10, with the
wasted *share* climbing from 20% to 34%. Raising `k` makes the waste worse, because chunks of one
document are each other's nearest neighbours and crowd out different documents that might have been the
answer.

And you saw the gap that decides the sharpest case: 0.0022 between a current API and one deleted two
major versions ago.

Top-K is a ranking problem. The fixes are better chunks, metadata and reranking — and none of them can
be evaluated by looking at answers, because a 0.002 gap is invisible to the eye and fluent prose is
produced either way.

That is the end of Part 1. You have built all three RAG steps by hand and found exactly where they
break. Part 2 rebuilds the whole thing in Spring AI, and it will be recognisable rather than magical,
because you already know what every piece compiles down to.

**Next:** [Lesson 05: The Corpus Module](05-the-corpus-module.md)
