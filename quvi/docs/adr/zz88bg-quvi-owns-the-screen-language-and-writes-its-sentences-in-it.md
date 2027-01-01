# zz88bg. quvi owns the screen language and writes the sentences it shows people in it — Decision Record

> Date: 2026-12-05
> Decision: The deployment's screen language is a quvi setting (`quvi.ui-language`, old env name `QUVI_DEFAULT_UI_LANGUAGE`
> still read), and quvi hands web_quvi the language applied to each person. The sentences quvi writes for a person
> (failure, limit end, DB connection failure, output limit, stop) come out in the turn's language — the person's choice,
> else the deployment language — and web_quvi shows them as quvi wrote them.
> Rejected: web_quvi keeps the deployment default and rewrites quvi's Korean sentence from a code — every wording change
> touches both projects, and MCP and API callers read a different sentence than chat; one knob for screen and prompt
> language — a deployment can show Korean screens over English standard prompts.
> 영향 도메인: ui_ux, web_quvi, web_integration
> 관계: ADR [gp5dmr](gp5dmr-screen-language-is-chosen-per-person-and-terms-stay-untranslated.md) D2 (who owns the
> deployment default) and the D4 sentence that leaves quvi-made messages out of scope are superseded. D1, D3, D5 stand.

## 1. Context

gp5dmr gave each person a screen language and put the deployment default in web_quvi, because the pre-login screens
could read it there without calling quvi. It left the sentences quvi writes outside the string files: "quvi does not
know the request's screen language."

The review of #9265 (the SQL agent's limit-end answer) showed what that costs. quvi writes one Korean sentence and,
for a generic failure, a `code`. web_quvi drops the sentence and writes its own from that code, so a reworded quvi
sentence never reaches chat. Changing one sentence means changing both projects; not changing both means MCP and API
callers read one sentence and the chat screen another.

The language settings were also spread out: the person's choice on quvi's user row, the deployment default in
web_quvi, and the standard prompt edition in quvi. quvi already reads the user row once per session for web_quvi, so it
already knows the person's choice — only the deployment default was out of its reach.

## 2. Decision

- **D1. The deployment's screen language is quvi's setting.** `quvi.ui-language` (`QUVI_UI_LANGUAGE`). The old env name
  web_quvi read, `QUVI_DEFAULT_UI_LANGUAGE`, is still read when the new one is absent, so a deployment's `.env` keeps
  its value. web_quvi no longer has the key.
- **D2. web_quvi takes the applied language from quvi.** The user row web_quvi reads once per session carries the
  applied language (the person's choice, else the deployment language). Pre-login screens ask quvi for the deployment
  language and hold it briefly; when quvi does not answer they draw in the last value read, Korean if none.
- **D3. quvi writes the sentences it shows people in the turn's language** — the person's `ui_language`, else the
  deployment language (callers without a person, MCP and API included). `code` and `errorId` stay as signals.
- **D4. web_quvi does not rewrite quvi's sentences.** It still writes the failures it detects itself (quvi unreachable,
  unreadable answer).
- **D5. The standard prompt language stays separate** (`quvi.seed.prompt-language`).

**Rejected**

- **Keep the rewrite in web_quvi.** It is the shape this replaces (§1): two owners per sentence, and outside callers
  read a different sentence than chat.
- **One knob for screen and prompt language.** A deployment can serve Korean-speaking people over English standard
  prompts; the two answer different questions (who reads the screen vs. which edition the model reads).
- **Send the language on every chat request from web_quvi.** quvi already holds the person's choice; a per-request field
  would be a second source that can disagree with the row, and MCP and API callers would still need the deployment
  language in quvi.

## 3. Why

gp5dmr's reason for the default living in web_quvi — the login screen should not need quvi — is weaker than it looked:
the login itself needs quvi, and a brief cache with a Korean fallback keeps the login page drawable when quvi is down.
What it bought was small; what it cost was that the sentence and its language lived in different projects. Moving the
language to where the sentence is written makes one place own both.

## 4. Consequences

- **`ui_ux.md`** — UX-I16: the deployment language is quvi's. UX-I18 Also: the sentences quvi writes for a person follow
  the turn's language; the "not decided" note is settled by this.
- **`web_quvi.md`** — WQ-I11: a request's language comes from quvi (the applied language, or quvi's deployment
  language before login).
- **`web_integration.md`** — WI-I12: quvi writes rows 2 and 3 in the turn's language; web_quvi no longer translates
  from the signal.

## 5. Intended asymmetries / exceptions

- **Operator screens (QuviBot, TUI) stay English.** This decision is about the sentences a customer reads; the operator
  path's language is unchanged.
- **A deployment whose compose passed the old env name only to web-quvi** loses it until the name is passed to quvi.
  The `.env` value carries over by the alias; the compose mapping is per server and outside this repository.
