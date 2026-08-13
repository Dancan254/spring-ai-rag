# rag-corpus

The knowledge base and the evaluation questions. Every example reads from here, which is what
makes the numbers across examples comparable.

Deliberately plain Java — no Spring, no Spring AI. Examples map `CorpusDocument` onto whatever
document type they need, so this module never couples to a framework version.

## Layout

```
src/main/resources/
├── corpus/
│   ├── index.json          # id, title, source, file — the manifest
│   └── *.md                # the documents themselves
└── eval/
    └── questions.json      # question + the document ids that should be retrieved
```

The classpath can't list a directory, which is why `index.json` exists. Add a document by
dropping the `.md` in and adding a row to the manifest.

## Corpus design

The documents are chosen so naive retrieval visibly fails: for a question about configuring
OAuth2 login there is one correct document, one that describes the *deprecated* way, and one
that is about authentication in general. Top-3 vector search pulls all three. That is the
failure the rest of the repo is about.

## The documents

| id | Role |
|---|---|
| `oauth2-login-setup` | The **correct** answer — `SecurityFilterChain` + `oauth2Login()` |
| `oauth2-login-deprecated-adapter` | The **trap** — same topic, via `WebSecurityConfigurerAdapter` (removed in Spring Security 6) |
| `authentication-overview` | The **noise** — heavy vocabulary overlap, answers nothing |
| `form-login-setup` · `jwt-resource-server` · `method-security` | Filler, so top-3 is a real choice |

The first three deliberately share vocabulary — "configure", "login", "client registration",
"Spring Security". Cosine similarity cannot separate them, and that is the entire lesson of `01`.
Nothing in the deprecated document announces itself as deprecated, because stale documentation
never does.

## Built

- [x] `CorpusDocument` — `record CorpusDocument(String id, String title, String source, String text)`
- [x] `EvalQuestion` — `record EvalQuestion(String id, String question, List<String> expectedDocumentIds)`
- [x] `Corpus` — `static List<CorpusDocument> documents()` / `static List<EvalQuestion> questions()`,
      reading the manifest with Jackson and each `.md` off the classpath

Jackson 2 here, not Boot 4's Jackson 3 — this module declares its own `jackson-databind` and stays
free of the framework, which is the point of it being plain Java.
