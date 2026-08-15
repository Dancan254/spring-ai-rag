# Lesson 01: What RAG Actually Is

> **Part 1: RAG Without a Framework**

---

## What you'll learn

- What a language model actually is, and why that makes RAG necessary
- The three steps of RAG, and why only one of them is hard
- Why RAG rather than fine-tuning, and why RAG rather than a bigger context window
- How to perform a complete RAG query by hand, with two `curl` commands and a copy-paste

---

## Why this matters

There is a sentence that will make the rest of this course make sense, and it is worth stating plainly
before anything else:

**A language model is a function from text to text. It has no memory, no database, and no access to
anything you have not put in the prompt.**

Everything that looks like memory is an illusion maintained by whoever assembled the prompt. When a
chat interface "remembers" what you said three messages ago, something concatenated those messages and
sent them again. When a model "knows" your company's leave policy, someone put the leave policy in the
prompt. There is no other mechanism. There is no hidden channel.

Once you believe that sentence, RAG stops being a technique and becomes an obvious consequence. If the
model can only see the prompt, and the prompt is too small to hold everything you know, then something
has to *choose* what goes in. That chooser is a retrieval system. RAG is the name for wiring one up.

And that reframing tells you where the difficulty lives. It is not in the model. It is not in the
prompt. It is entirely in the choosing — which is why this course spends four lessons on retrieval and
one on generation, and why the number you will optimise in Part 3 measures retrieval only.

---

## Before you start

You need [Lesson 00](00-prerequisites-and-pgvector.md) finished: both `curl` checks returning
successfully, and your four environment variables exported in the shell you are about to use.

---

## The concept

### The model knows a lot, and none of it is yours

A model like `gpt-4.1` was trained on an enormous quantity of public text and has genuinely absorbed
it. Ask it about Spring Security's `SecurityFilterChain` and it will answer well, because that is
public documentation that existed before its training cutoff.

Now ask it about:

- your company's expense policy
- a customer's support history
- your team's internal architecture decisions
- anything written after training finished
- this repository

and it has three options, none of which is "look it up". It can decline, it can give you a generic
answer that is not about your situation, or it can produce something fluent and invented. The third is
the dangerous one, and no amount of prompt engineering removes it, because the information was never
in the model to begin with.

### Three steps, one of which is hard

```mermaid
flowchart LR
    Q["Question"] --> R["1 · Retrieve<br/>find relevant text"]
    R --> A["2 · Augment<br/>build the prompt"]
    A --> G["3 · Generate<br/>call the model"]
    G --> ANS["Answer"]

    KB[("Your documents")] --> R
```

**Retrieve.** Given a question, find the handful of documents most likely to contain the answer. This
is the hard step. It is a search problem, it has been a search problem for fifty years, and attaching a
language model to the end of it does not make it easier.

**Augment.** Put those documents and the question into one prompt. This step is string concatenation.
It is genuinely that simple, and you will do it by hand in a few minutes. Frameworks dress it up with
a template and an advisor, but the underlying operation is "paste the text above the question".

**Generate.** Send the prompt to the model. This is one HTTP call, and the model does what models do.

If you take one thing from this lesson: **RAG quality is retrieval quality**. Give the generation step
the right document and almost any competent model answers correctly. Give it the wrong document and no
model can recover, because it has no way to know the text it was handed is wrong. It was told this text
is relevant. It has nothing else to go on.

### Why not fine-tuning?

Fine-tuning adjusts the model's weights on your data. It is the intuitive answer to "make the model
know my stuff", and it is usually the wrong tool here.

| | RAG | Fine-tuning |
|---|---|---|
| Adding a document | Insert a row | Retrain |
| Deleting a document | Delete a row | Retrain, and hope |
| "Where did this come from?" | Cite the retrieved chunk | No mechanism |
| Wrong answer | Inspect what was retrieved | Inspect nothing |
| Cost of a correction | Seconds | Hours and money |

The decisive column is the third. RAG can tell you *which document* produced an answer, because it
selected that document a moment earlier and can hand it back to you. `01-naive-rag` returns the
retrieved chunks alongside every answer for exactly this reason, and Lesson 08 builds that. A
fine-tuned model has dissolved your documents into weights; there is nothing to point at.

Fine-tuning is for teaching a model *behaviour* — a format, a tone, a domain vocabulary. RAG is for
giving it *facts*. They are complementary, and confusing them wastes a great deal of money.

### Why not just paste everything in?

Modern models have large context windows. Why retrieve at all — why not send every document every time?

Four reasons, in increasing order of importance.

**Cost.** You pay per token, on every request. Sending 300 documents to answer one question means
paying for 300 documents.

**Latency.** More input tokens means a slower response, on every single request.

**Limits.** Context windows are large, not infinite. A real corpus outgrows any window, and the fix
cannot be "buy a bigger window" because your documents grow faster than the windows do.

**Accuracy.** This is the one that surprises people. Model accuracy *degrades* as irrelevant context
grows. Bury the right paragraph among two hundred irrelevant ones and the model is measurably more
likely to miss it or to answer from the wrong one. A bigger context window is not a substitute for
retrieval; past a point it makes things worse.

That last point has a direct consequence for this course, and it is worth flagging now: **retrieving
more is not obviously better.** Lesson 04 raises `topK` and watches what happens.

### The failure this repository is built around

Here is where RAG gets genuinely difficult, and it is not the case you expect.

The `rag-corpus` module contains 24 Spring Security documents. Three of them concern OAuth2 login:

| Document | What it is |
|---|---|
| `oauth2-login-setup` | The **correct** answer — `SecurityFilterChain` + `oauth2Login()` |
| `oauth2-login-deprecated-adapter` | The **trap** — the same task via `WebSecurityConfigurerAdapter`, removed in Spring Security 6 |
| `authentication-overview` | The **noise** — heavy vocabulary overlap, answers nothing |

Ask "How do I configure OAuth2 login in Spring Security?" and a naive top-3 retrieval returns all
three. Not because retrieval is broken — because those three documents genuinely *are* the three most
similar documents to that question. They share every word that matters: "configure", "OAuth2",
"login", "client registration", "Spring Security".

Nothing in the deprecated document announces that it is deprecated, because stale documentation never
does. It is confident, well-written, internally consistent, and describes an API that no longer exists.

The model receives all three and has no basis to prefer one. Whatever it answers, it will answer
fluently. This is not hallucination — the model is faithfully using the context it was given. The
error happened before the model was involved.

**That is the failure the entire repository exists to measure and then fix.** Hold onto it.

---

## Hands-on

You are going to do RAG by hand. Three commands, no framework, no vector database — and by the end you
will have performed every step a RAG pipeline performs.

For this to be a fair test, the question has to be about something the model genuinely cannot know. So
you will ask it about **this repository's own metrics harness**, which was written for this lab and
exists nowhere in any training set.

### 1. Ask without retrieval

```bash
curl -s "${AZURE_OPENAI_ENDPOINT%/}/openai/deployments/${AZURE_OPENAI_CHAT_DEPLOYMENT}/chat/completions?api-version=2024-10-21" \
  -H "api-key: ${AZURE_OPENAI_API_KEY}" \
  -H 'content-type: application/json' \
  -d '{
        "messages": [
          {"role": "user", "content": "In the rag-retrieval-metrics module, what does the wastedSlots metric measure, and what is its value on the 01-naive-rag baseline?"}
        ]
      }' | jq -r '.choices[0].message.content'
```

Read what comes back carefully. You will get one of two things, and both are instructive.

Either the model tells you it does not know of a module by that name — which is the honest and correct
response — or it produces a confident, plausible, entirely invented definition of "wasted slots" in
retrieval systems, possibly with a number attached.

If you got the second, sit with it for a moment. It is well-written. It is the right *shape*. Nothing
about the response signals that it is fiction. This is exactly what a user of your RAG application
sees when retrieval fails, and it is why "the answer looked fine" is not evidence of anything.

### 2. Retrieve — by hand

The retrieval step is "find the text most likely to answer this question". You have 24 documents and a
README, and you are a competent search engine, so do it yourself:

```bash
sed -n '/^## Chunks are not documents/,/^## Baseline/p' \
  ../rag-retrieval-metrics/README.md
```

That prints the relevant section:

```markdown
## Chunks are not documents

A pipeline hands back document ids in rank order, one per retrieved **chunk**, so the same document
appears several times when its chunks all match. The harness deduplicates keeping first occurrence — a
document's rank is its best chunk's rank — and reports the difference as `wastedSlots`.

That number is worth watching on its own. On the `01-naive-rag` baseline it is **48 across 54
questions**: nearly a third of all retrieval slots spent re-finding a document already in the list.
Fixing chunking should move it toward zero.
```

You just performed step 1. You used your eyes and your knowledge of the file layout instead of cosine
similarity, but the job was identical: select a small amount of text likely to contain the answer.

### 3. Augment and generate

Now paste that text into the prompt above the question:

```bash
curl -s "${AZURE_OPENAI_ENDPOINT%/}/openai/deployments/${AZURE_OPENAI_CHAT_DEPLOYMENT}/chat/completions?api-version=2024-10-21" \
  -H "api-key: ${AZURE_OPENAI_API_KEY}" \
  -H 'content-type: application/json' \
  -d '{
        "messages": [
          {"role": "user", "content": "Use the context below to answer the question. If the context does not contain the answer, say so.\n\nCONTEXT:\nA pipeline hands back document ids in rank order, one per retrieved chunk, so the same document appears several times when its chunks all match. The harness deduplicates keeping first occurrence — a document rank is its best chunk rank — and reports the difference as wastedSlots. On the 01-naive-rag baseline it is 48 across 54 questions: nearly a third of all retrieval slots spent re-finding a document already in the list.\n\nQUESTION:\nIn the rag-retrieval-metrics module, what does the wastedSlots metric measure, and what is its value on the 01-naive-rag baseline?"}
        ]
      }' | jq -r '.choices[0].message.content'
```

This time the answer is correct and specific: `wastedSlots` is the count of retrieval slots spent on a
document already present in the results, and it is 48 across 54 questions on the baseline.

**Same model. Same question. Same API. The only thing that changed was the prompt.**

That is RAG, complete, end to end. Retrieval was your eyes, augmentation was a copy-paste, generation
was the same HTTP call as step 1.

### 4. Look at what you actually built

Read your own prompt again and notice its structure:

```
Use the context below to answer the question. If the context does not contain the answer, say so.

CONTEXT:
<retrieved text>

QUESTION:
<the user's question>
```

An instruction, the retrieved context, the question. That is a RAG prompt template, and it is
essentially what `QuestionAnswerAdvisor` will assemble for you in Lesson 08. When you get there and see
the advisor's default template, it will look familiar rather than magical, because you wrote it first.

Notice the instruction in particular — *"If the context does not contain the answer, say so."* That
sentence is the only defence generation has against bad retrieval, and it is a weak one. It helps when
the context is obviously irrelevant. It does nothing at all when the context is a confident,
well-written document about a deprecated API, because that context genuinely does appear to contain the
answer.

You cannot prompt your way out of retrieving the wrong document.

---

## Try it yourself

1. Re-run step 3, but replace the context with the **first** paragraph of
   `rag-corpus/README.md` — text that is real, from the same repository, and irrelevant to the
   question. Does the model answer, refuse, or blend the two? Whatever it does, note that step 1 and
   step 3 are now indistinguishable from the outside: same model, same instruction, plausible-looking
   context, wrong answer.

2. Retrieval is "select the text most likely to answer the question". You did it by reading. Write down
   how you would do it for 24 documents, then for 24,000. At what point does your method stop working,
   and what is the first thing you would reach for? (`grep` is a perfectly respectable answer — Lesson
   02 explains precisely where it breaks.)

3. Take the two OAuth2 documents in `rag-corpus/src/main/resources/corpus/`:

   ```bash
   head -20 oauth2-login-setup.md
   head -20 oauth2-login-deprecated-adapter.md
   ```

   Paste **both** into one prompt as context and ask how to configure OAuth2 login. Then read the answer
   and ask yourself: could a user tell which document it came from? Could you, without the originals in
   front of you?

4. Try to fix problem 3 with prompt engineering alone. Add "prefer current APIs", "ignore deprecated
   approaches", "the current major version is Spring Security 6". Some of these will work on this
   example, because `gpt-4.1` happens to know that `WebSecurityConfigurerAdapter` was removed. Now
   explain why that success does not generalise to your company's internal documents.

---

## Common mistakes

**Believing the model can "look things up".**
It cannot. There is no database connection, no web access, no memory between calls. If it is not in the
prompt, it does not exist. Every apparent exception is something else assembling a prompt on your
behalf.

**Treating a fluent answer as a correct one.**
Fluency is what the model produces regardless. It is uncorrelated with correctness. This is why
`01-naive-rag` returns the retrieved chunks with every answer, and why Part 3 measures retrieval
directly rather than reading answers and nodding.

**Reaching for fine-tuning to add facts.**
Fine-tuning teaches behaviour, not facts, and it destroys your ability to say where an answer came
from. If your documents change more often than never, you want retrieval.

**Assuming a bigger context window removes the need to retrieve.**
It removes the hard *limit*. It does not remove the cost, the latency, or the accuracy loss — and
accuracy genuinely degrades as irrelevant context grows.

**Trying to fix retrieval failures in the prompt.**
By the time the model sees the prompt, the wrong document is already in it, described as relevant
context. The model has no mechanism to doubt it. Fix retrieval.

---

## Check your understanding

**1. A colleague says their chatbot "remembers" the conversation. What is actually happening?**

<details>
<summary>Reveal answer</summary>

Something is re-sending the earlier messages in every request. The model itself is stateless — a
function from the text you send to the text it returns, with nothing carried between calls.

Whoever built the chat interface is concatenating the history into each new prompt. That is the entire
mechanism, and it is the same mechanism as RAG: the context window is the *only* channel into the
model, so everything the model appears to know about your situation was placed there by code you or
someone else wrote.

Module `05-conversational-rag` on the roadmap is about doing this well, because naive concatenation
breaks retrieval — see Lesson 13.

</details>

**2. Retrieval returns the correct document *and* a deprecated one describing the same task. Can a
better prompt fix the answer?**

<details>
<summary>Reveal answer</summary>

Not reliably, and not for the reason you would want.

The model receives both documents labelled as relevant context. Nothing in the deprecated document says
it is deprecated, and the model has no independent way to check. An instruction like "prefer current
APIs" only helps if the model *already knows* which API is current from its training — which is true
for Spring Security and false for your company's internal wiki.

That is precisely why it is unreliable: it works on the demo and fails on the real corpus. The fix has
to happen in retrieval, which is what modules 02 and 03 are for.

</details>

**3. Adding a document to a RAG system versus a fine-tuned model — what is the difference?**

<details>
<summary>Reveal answer</summary>

RAG: embed it and insert a row. Available immediately, and removable just as easily by deleting the
row.

Fine-tuning: retrain the model. Expensive, slow, and there is no reliable way to *remove* a fact
afterwards — the information is diffused through the weights rather than stored anywhere you can point
at.

That last asymmetry matters more than the cost. "Delete this customer's data" is a routine request that
RAG answers with a `DELETE` and fine-tuning cannot really answer at all.

</details>

**4. In the hands-on, step 1 and step 3 used the same model and the same question. Why did only one
answer correctly?**

<details>
<summary>Reveal answer</summary>

Because step 3's prompt contained the answer and step 1's did not.

The model did not "learn" anything between the two calls; there is no state. Step 3 was a different
input, and a language model is a function of its input. All RAG does is arrange for the right text to
be in that input.

This is also why RAG quality is retrieval quality: the generation step in both calls was identical, so
the entire difference in output is attributable to what was retrieved.

</details>

**5. Which of the three RAG steps does this course spend the most time on, and why?**

<details>
<summary>Reveal answer</summary>

Retrieval, by a wide margin — Lessons 02, 03, 04, 07 and all of Part 3.

Augmentation is string concatenation. Generation is one HTTP call. Retrieval is a fifty-year-old search
problem that gets no easier for having a language model downstream, and it is the only step where a
mistake is unrecoverable: the generation step cannot repair a wrong document, because it has no way to
know the document is wrong.

That is also why `rag-retrieval-metrics` measures retrieval only, and why the numbers in Part 3 are
computed without calling the chat model at all.

</details>

---

## Recap

A language model is a function from text to text with no memory and no database. Everything it appears
to know about your situation was put in the prompt by code. RAG is the discipline of choosing what to
put there.

Three steps: retrieve, augment, generate. Augmentation is concatenation, generation is an HTTP call,
and retrieval is where all the difficulty lives — which is why RAG quality *is* retrieval quality, and
why a wrong document cannot be fixed downstream by a better prompt.

You performed a complete RAG query by hand, using your eyes as the retriever. That works for 24
documents. Lesson 02 is about what happens when it does not — and why `grep`, the obvious next step,
fails on the questions people actually ask.

**Next:** [Lesson 02: Embeddings](02-embeddings-by-hand.md)
