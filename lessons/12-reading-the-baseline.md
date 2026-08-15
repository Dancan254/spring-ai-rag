# Lesson 12: Reading the Baseline

> **Part 3: Measurement**

---

## What you'll learn

- How to read the baseline report and extract the three findings that matter
- Why 9 of 54 questions retrieve an API that was deleted two major versions ago
- Why identical data, identical code and an identical model produce a different MRR
- The three rules that make a measured comparison honest

---

## Why this matters

You have a number. This lesson is about not fooling yourself with it.

The baseline reports hit@k 0.907, which sounds good. Nine questions out of ten retrieve the right
document — you could put that on a slide. The lesson here is that reading the aggregate is how you miss
the three things actually wrong with this pipeline, all of which are visible in the same report if you
look past the summary line.

And then there is the finding that governs every comparison you will ever make with this harness:
**re-run ingestion on the identical corpus and MRR changes.** Not the code, not the data, not the model.
The same 24 documents, embedded again, produce a measurably different MRR.

Understanding why — and it is not the reason most people guess — is what separates a lab that produces
trustworthy comparisons from one that produces confident noise. Any lab claiming measured improvements
needs to know its own noise floor before quoting a delta, and most do not.

---

## Before you start

You need [Lesson 11](11-the-four-metrics.md) finished and a baseline report from your own instance.

---

## The concept

### The baseline

`01-naive-rag`, 54 questions, top-3, `text-embedding-3-large` shortened to 1536:

| hit@k | MRR | recall@k | p50 | p95 | wasted slots |
|---|---|---|---|---|---|
| 0.907 | 0.861 – 0.870 | 0.898 | 623ms | 1587ms | 48 / 162 |

MRR is quoted as a **range**, deliberately. That is the whole second half of this lesson.

Three findings live in that table, and none of them is "0.907 is good".

### Finding 1 — a third of the budget is wasted

**48 of 162 retrieval slots** go to a document already in the list. Nearly 30% of everything retrieved
is a second or third chunk of a document you already had.

Lesson 04 measured the mechanism and Lesson 07 found the cause in your own data: `TokenTextSplitter`
cuts at 300 tokens with no idea what a section is, so one document becomes two or three chunks that all
match the same query and crowd out different documents.

This is the cheapest big win available, and it is what module `02` is for. The metric to watch is
hit@k, because making a document retrievable that was not is a hit@k change.

### Finding 2 — 9 of 54 questions retrieve a deleted API

Not one unlucky demo. **A sixth of the corpus questions** pull in a document describing an API removed
in Spring Security 6:

```
q-oauth2-login              → oauth2-login-setup, oauth2-login-deprecated-adapter
q-form-login-fields         → form-login-setup,  form-login-deprecated-adapter
q-preauthorize-self-call    → method-security,   method-security-deprecated
```

All three trap pairs, firing reproducibly.

The scores are close because the documents genuinely are close — same task, same vocabulary, same
depth. Lesson 02 established that the embedding model is behaving *correctly* when it reports them as
similar, and Lesson 01 established that no prompt fixes it, because the wrong document was in the
context before the model saw anything.

The sharpest single case is `q-enable-method-security` — *"How do I turn on annotation based method
authorization?"* — where the **deprecated** document ranks first:

```
method-security-deprecated   0.5756     ← @EnableGlobalMethodSecurity, gone in Spring Security 6
method-security              0.5734
```

**0.0022 apart.** Show that before you show any code; it is the most persuasive slide in the deck.

The fix is metadata — `source` says `spring-security-5.x` — or reranking. Module `03`. The metric to
watch is MRR, because both documents are already retrieved and only the order is wrong.

### Finding 3 — the gap between hit@k and MRR

hit@k 0.907, MRR ~0.865. The gap is the point.

Retrieval usually finds the right document, but not always at rank 1. If everything found ranked first,
MRR would equal hit@k. The 0.04 shortfall is questions where the correct document came back at rank 2
or 3, behind something else — frequently one of the deprecated documents above.

That gap is the room reranking has to work in. It also gives you the diagnostic rule:

> **Chunking work moves hit@k. Reranking moves MRR. A change that moves neither did not improve
> retrieval, whatever it did to the vibes.**

### The noise floor — read this before comparing anything

Against a **fixed index**, the harness is exactly deterministic. Run `/evaluate` ten times and get
identical numbers to every decimal place. You verified that in Lesson 10.

Across a **re-ingest**, MRR moves. Rebuilding the index from the same 24 documents three times gave:

| ingest | hit@k | MRR | recall@k |
|---|---|---|---|
| 1 | 0.907 | 0.870 | 0.898 |
| 2 | 0.907 | 0.867 | 0.898 |
| 3 | 0.907 | 0.861 | 0.898 |

Identical corpus. Identical questions. Identical model. Identical code.

**hit@k and recall@k never moved at all.** MRR ranged over **0.009**, because a handful of questions
changed rank by one position while staying inside the top 3.

It is worth being precise about why, because the obvious suspect is innocent.

**Embeddings are deterministic.** Embedding the same sentence twice returns byte-identical vectors. You
verified this yourself in Lesson 02, step 7 — it is not an assumption.

**pgvector's HNSW index is approximate.** That is what the H stands for: a hierarchical navigable small
world graph, walked rather than exhaustively scanned. Building the graph involves insertion order, and a
rebuilt graph can return near-ties in a different order.

And this corpus is **full of near-ties by design**. For `q-enable-method-security` the top two chunks sit
0.0022 apart. Two documents that close can swap on any rebuild — and swapping them moves that question's
reciprocal rank from 1.0 to 0.5, which at 54 questions is 0.0093 of MRR from one question.

That single question accounts for essentially the whole observed spread.

So the pattern makes sense: hit@k and recall@k are robust because they only ask whether a document is in
the top-k, and a swap between positions 1 and 2 leaves both there. MRR reads position, so it sees every
swap.

**This is not a flaw in the harness.** It is what "approximate nearest neighbour" means.

### The three rules

1. **Ingest once, then evaluate every module against that index.** Re-ingesting between modules
   compares two things that were never measured the same way.

2. **Treat an MRR delta under ±0.01 as noise.** That is the observed spread over three rebuilds of
   identical data. A real reranking improvement is worth far more than that; if yours is not, it did not
   work.

3. **hit@k and recall@k are robust to this.** They only ask whether a document is in the top-k, not
   where. Compare them freely.

---

## Hands-on

### 1. Get your own baseline

```bash
curl -s -X POST localhost:8081/evaluate > /tmp/baseline.json
jq '{hitRate, meanReciprocalRank, meanRecall, p50LatencyMillis, p95LatencyMillis}' /tmp/baseline.json
```

Your numbers will be close to the published ones but may differ in the third decimal place, for exactly
the reason above: your index was built by your ingest.

**Keep this file.** It is your baseline, and every comparison you make should be against this index, not
against the numbers in the README.

### 2. Confirm determinism against a fixed index

```bash
for i in 1 2 3 4 5; do
  curl -s -X POST localhost:8081/evaluate | jq -c '{h: .hitRate, m: .meanReciprocalRank}'
done
```

Five identical lines. No re-ingest happened, so nothing moved.

### 3. Read the misses in full

```bash
jq -r '.results[] | select(.isHit == false) |
  "\(.questionId)\n  asked     \(.question)\n  expected  \(.expectedDocumentIds | join(", "))\n  got       \(.distinctDocumentIds | join(", "))\n"' /tmp/baseline.json
```

Five misses. Two are the instructive ones:

**`q-403-after-login`** — *"Why do I get a 403 after successfully logging in?"*, expecting
`authentication-overview`. The question's vocabulary points somewhere else entirely: "403" and "logging
in" match form-login and CSRF documents far better than they match an authentication overview.

Recall Lesson 07 found a **148-character orphan chunk** of `form-login-setup` reading *"A hand-written
HTML form must include the hidden `_csrf` field, and omitting it produces a 403 that looks like a
credentials failure but is not one."* A fragment about exactly this symptom, belonging to a different
document, competing for the slot. Check whether it is in this question's results:

```bash
jq -r '.results[] | select(.questionId == "q-403-after-login") | .distinctDocumentIds' /tmp/baseline.json
```

**`q-two-chains`** — *"How do I use JWT for /api and a login form for everything else?"*, expecting
`multiple-filter-chains`. The question names two things — JWT and login forms — and retrieval finds
documents about each of them individually rather than the one document about combining them.

That is a genuinely hard retrieval problem and not a chunking problem. A question with two topics
produces an embedding that averages both, matching each single-topic document better than the
combined-topic document. Query decomposition — splitting a compound question into parts — is the
standard answer, and it belongs to module `04`'s territory.

### 4. Find the deprecated retrievals yourself

```bash
jq -r '.results[] | select(.distinctDocumentIds | map(test("deprecated|adapter")) | any) |
  "\(.questionId)  →  \(.distinctDocumentIds | join(", "))"' /tmp/baseline.json
```

Count them. The documented figure is 9 of 54.

Then check how many of those had the deprecated document ranked **first**, which is the worse case:

```bash
jq -r '.results[] | select(.distinctDocumentIds[0] | test("deprecated|adapter")) | .questionId' /tmp/baseline.json
```

Every question in that second list is one where the model's first and most heavily weighted piece of
context describes an API that does not exist.

### 5. Measure your own noise floor

This is the exercise that makes you trustworthy, and it costs 54 embedding calls per round.

Record the current numbers, then re-ingest:

```bash
jq -c '{h: .hitRate, m: .meanReciprocalRank, r: .meanRecall}' /tmp/baseline.json

docker exec -i rag-postgres psql -U rag -d ragdb -c \
  "DELETE FROM vector_store_azure WHERE metadata->>'origin' = 'corpus';"
```

Restart the application so ingestion runs, then evaluate again. Repeat once more.

You should see hit@k and recall@k identical across all three, and MRR varying in the third decimal
place. **That spread is your noise floor**, and it is the number you must beat before claiming any
ranking improvement.

If your MRR does not move at all, that is worth understanding rather than celebrating — check whether
`EXPLAIN` shows the planner using the HNSW index or falling back to a sequential scan. Lesson 03 found a
`Seq Scan` at 54 rows, and an exact scan has no rebuild variance to contribute. Where the variance shows
up depends on your Postgres version, statistics and row count.

### 6. Set up an honest comparison

When you build module 02, the comparison must be:

```
same index for the corpus  ✗   — impossible, chunking changed
same corpus                ✓
same questions             ✓
same k                     ✓
same embedding model       ✓
same dimensions            ✓
```

Chunking changes the index by definition, so a re-ingest is unavoidable there. Which means the honest
protocol is:

**Ingest module 02's chunks into a different table, keep module 01's index intact, and evaluate both in
the same session.** Then hit@k and recall@k are directly comparable, and MRR is comparable only if the
delta exceeds ±0.01.

Do not re-ingest module 01's corpus to "refresh" it. You would be moving the thing you are measuring
against.

### 7. What each module has to prove

| Module | Changes | Watch | Has to beat |
|---|---|---|---|
| `02` chunking | How documents are split | **hit@k**, wasted slots | 0.907, and 48 |
| `03` filtering & reranking | What ranks where | **MRR** | 0.865 by more than 0.01 |
| `04` modular RAG | The same thing, framework components | all — should **match** 03 | parity, not improvement |
| `05` conversational | Multi-turn retrieval | a new multi-turn question set | n/a — new measurement |

Module 04 is the interesting one. It is not supposed to improve anything; it reassembles module 03 out
of Spring AI's own `RetrievalAugmentationAdvisor` components. **If its numbers do not match 03's, one of
the two is wrong**, and finding out which is the point of building it.

---

## Try it yourself

1. Compute the MRR that `q-enable-method-security` contributes in each direction. With the deprecated
   document first, its reciprocal rank is 0.5; with the correct one first, 1.0. Divide the difference by
   54. Compare that to the observed 0.009 spread and say how much of the noise floor this single
   question explains.

2. Sort every question by reciprocal rank ascending and take the ten worst. How many involve a
   deprecated document? Is the remainder a chunking problem, a vocabulary problem, or a compound-question
   problem? Classify all ten — you have just written module 02 and 03's requirements.

3. Simulate a perfect metadata filter without building one. Recompute hit@k and MRR from
   `/tmp/baseline.json` with every `*-deprecated*` and `*-adapter` id removed from
   `distinctDocumentIds`. That is the *upper bound* on what module 03's filtering can achieve. Is it
   worth building?

4. Take the noise floor seriously in the other direction. Re-ingest five times instead of three and
   compute the standard deviation of MRR. Is ±0.01 conservative or optimistic? Then decide what you would
   quote in a README.

5. Latency: p50 623ms and p95 1587ms, essentially all of it one embedding call. Estimate what LLM-based
   reranking would do to both. At what latency does the improvement stop being worth it for an
   interactive application — and is that a decision the metrics can make for you?

---

## Common mistakes

**Quoting a delta without knowing your noise floor.**
MRR moves ±0.01 across re-ingests on this corpus with no change at all. A 0.008 "improvement" is
nothing.

**Re-ingesting between measurements.**
The single most common way to produce a meaningless comparison here. Ingest once; compare against that
index.

**Blaming embedding non-determinism.**
Embeddings are byte-identical for identical input — you verified it in Lesson 02. The variance is HNSW
graph construction plus a corpus full of deliberate near-ties.

**Reading hit@k alone and calling 0.907 good.**
It hides that 9 of 54 questions retrieve a deleted API and that 30% of the budget is wasted.

**Comparing your numbers to the README's.**
Different index, different machine. Compare against *your* baseline.

**Expecting module 04 to improve on 03.**
It should match it. A mismatch means one of them is wrong.

**Treating a 0.002 score gap as a ranking signal.**
It is below the rebuild noise. Two documents that close are effectively tied, and which one wins is not
information.

---

## Check your understanding

**1. Identical corpus, identical code, identical model, re-ingested. MRR changed. Why?**

<details>
<summary>Reveal answer</summary>

Because pgvector's HNSW index is **approximate**, and this corpus is full of near-ties by design.

Embedding is deterministic — byte-identical output for identical input, verified in Lesson 02. What
changes is the graph HNSW builds, which depends on insertion order, so a rebuilt index can return
near-ties in a different order.

For `q-enable-method-security` the top two chunks sit 0.0022 apart. Swapping them moves that question's
reciprocal rank from 1.0 to 0.5, which is 0.0093 of MRR at 54 questions — essentially the entire observed
spread from one question.

hit@k and recall@k did not move, because a swap between positions 1 and 2 leaves both documents inside
the top 3.

</details>

**2. Why is hit@k robust to this and MRR not?**

<details>
<summary>Reveal answer</summary>

hit@k asks only whether an expected document is present in the top-k. Reordering two documents that are
both already in the top-3 does not change the answer.

MRR reads *position*. Every swap moves it, and the reciprocal scale is steep — rank 1 to rank 2 costs
half that question's credit.

Practical consequence: compare hit@k and recall@k freely across re-ingests, and treat MRR deltas under
±0.01 as noise.

</details>

**3. hit@k is 0.907. What is wrong with calling that good?**

<details>
<summary>Reveal answer</summary>

It is an aggregate that hides all three real findings.

48 of 162 retrieval slots — nearly 30% — go to a document already in the list, which is fixed-size
chunking wasting the budget.

9 of 54 questions retrieve a document describing an API removed in Spring Security 6, and in some of
those it ranks first.

And the gap between hit@k (0.907) and MRR (~0.865) says the right document is often found but not
first, frequently behind one of those deprecated documents.

A pipeline can score 0.907 and still hand the model a deleted API as its most heavily weighted context.

</details>

**4. You add reranking and MRR goes from 0.865 to 0.871. Did it work?**

<details>
<summary>Reveal answer</summary>

No — that is 0.006, inside the ±0.01 noise floor. It is indistinguishable from re-ingesting the
identical data.

Worse, if you re-ingested to apply the change, you have confounded the two effects and cannot separate
them even in principle.

A real reranking improvement on this corpus should be worth considerably more, precisely because 9 of 54
questions currently retrieve a deprecated document and fixing their order is a large MRR move. If yours
is not, it did not work.

</details>

**5. Module 04 reassembles module 03 from Spring AI's own components. What result would be a problem?**

<details>
<summary>Reveal answer</summary>

Any difference from module 03.

Module 04 is not meant to improve anything — it builds the same pipeline from
`RetrievalAugmentationAdvisor` and the framework's `preretrieval` / `retrieval` / `postretrieval`
components. Same corpus, same questions, same k, same models, same logic.

So the numbers should **match**. If they do not, either the hand-rolled version or the framework
assembly is doing something you did not intend, and finding out which is the entire value of building it.

That is a rare and useful kind of test: two independent implementations of the same specification,
checked against each other.

</details>

---

## Recap

The baseline is hit@k 0.907, MRR 0.861–0.870, recall@k 0.898, p50 623ms, and 48 of 162 slots wasted.

Three findings live in it. A third of the retrieval budget goes to documents already in the list —
chunking, module 02, watch hit@k. Nine of 54 questions retrieve an API removed in Spring Security 6,
with the sharpest case decided by a 0.0022 gap — metadata and reranking, module 03, watch MRR. And the
gap between hit@k and MRR is the room reranking has to work in.

MRR is quoted as a range because re-ingesting identical data moves it by up to 0.009. Embeddings are
deterministic; HNSW is approximate, and this corpus is full of deliberate near-ties. hit@k and recall@k
never moved across three rebuilds.

Three rules: ingest once and compare against that index; treat MRR deltas under ±0.01 as noise; compare
hit@k and recall@k freely.

You now have a baseline you understand, a noise floor you measured yourself, and a diagnostic rule for
which metric to watch. That is everything you need to evaluate an improvement honestly — which is the
part almost nobody has.

**Next:** [Lesson 13: What Breaks the Baseline](13-what-breaks-the-baseline.md)
