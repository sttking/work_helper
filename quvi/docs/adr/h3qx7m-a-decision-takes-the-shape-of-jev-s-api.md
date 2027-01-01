# h3qx7m. A decision takes the shape of Jev's API — Decision Record

> Date: 2026-11-23
> Decision: a Decision Node's decision is one decision input and named questions that do not read each other, with
>   Jev's three question types (`choice` · `noul` · `score` as `CHOICE` · `YES_NO` · `SCORE`), Jev's answers, and Kev's
>   labelled-answer form. Several candidates judged alike are questions of one decision. No endpoint answers Jev's API
>   from outside quvi.
> Rejected: one Decision Node per candidate (per rubric item, per table) — a candidate added or removed becomes a node
>   added or removed, and the shared input is rendered once per node; quvi's own request and answer shape — the
>   shapes people who use decision models know are Jev's and Kev's, and a private one needs a translation table for
>   every reader and every labelled set brought in; a Jev-compatible HTTP endpoint — only Pipeline nodes ask for
>   decisions, and an external API is not exposed without an outside caller (UX-I3); Jev's own type names (`noul`) —
>   a coined word, kept as the documented counterpart of `YES_NO` instead.
> 영향 도메인: decision

## 1. Context

The Decision Node design (issue #6828) was drafted as "a Jev-shaped internal class": one state, several questions of
type choice, yes/no or score, each answered with probabilities. The first node, LABEL_REVIEW, was built with only the
choice type, one input per column, and the spec named the three types without saying what each answers or how it maps
to Jev. The next uses — judging an analysis answer item by item against a rubric, Schema Linking table by table — are
many yes-or-no questions over one long input, exactly the request shape Jev and its open reproduction Kev serve, and
the spec gave no rule for them, which left "one node per item" open as a reading.

## 2. Decision

1. A decision is one decision input and named questions; the questions share the input and do not read each other.
2. The three question types are Jev's, with Jev's answers: a pick with its probability for `CHOICE`, the probability of
   yes for `YES_NO`, the expected level from 0 for `SCORE`. `YES_NO` is scored as a two-way choice, as Jev scores it.
3. A Training Example's answer is written as a Kev training label writes it: the option's name, `true` / `false`, or the
   level's position from 0.
4. Candidates judged alike are questions of one decision.
5. quvi keeps its type names, each documented beside Jev's; no Jev-compatible endpoint is opened.

## 3. Why

Following a shape people already know costs nothing at design time and saves every later reader a mapping, and Kev's
training format makes a labelled set portable in both directions. The independence of questions is not only Jev's
choice: a head is trained on the hidden state of one input and one question, and an answer slot that could see another
question's answer would move with it.

## 4. Consequences

- **`decision.md`** — DN-I13 states the shape; the Vocabulary defines decision, question, item and the type table with
  Jev's counterparts; Out of scope excludes a Jev-compatible endpoint.
- Code today implements `CHOICE` only; `YES_NO` and `SCORE` are drift against DN-I13 until a node needs them.

## Appendix

### Changelog
- **2026-11-23** — Written.
