# x7hqwt. Starter Questions draw from this deployment's own chat turns, re-dated, with no person curating — Decision Record

⚠️ **Partially superseded by ADR [yc96gh](yc96gh-a-person-approves-every-drawn-utterance-on-a-fresh-answer-and-every-decision-is-kept.md)** (2026-11-10) — §2's "No person curates after turning it on" and the rejection of "a person approving every harvested sentence" in the header (§1's "maintenance decided the gate" and §3's matching reasoning with them): a person now approves every drawn candidate, and verification now covers every candidate, with its answer kept. Still valid: the material is the chat turn's own sentence, simple and compound are told apart by successful data questions, simple groups by query shape (distinct askers is now one of two ways in, SQ-I24), compound by intent, date phrases moved only within the relative date catalog, verification as the harvest's Operator, one UTILITY node, and a failed harvest changing nothing.

> Date: 2026-11-09
> Decision: below the operator's Starter Questions, a Universe may draw sentences its own people typed to the
> Orchestrator and got answered. A scheduled harvest picks them (simple: same query shape from distinct askers;
> compound: grouped by an LLM and verified), moves their date phrases relative to today, and needs no person after
> it is turned on, except to exclude a sentence.
> Rejected: Gold draw as the only automatic source — Gold utterances are the data agent's input, not what people type,
> and carry hard-coded past dates; Prospector as the harvester — it reads one data-surface turn at a time as its asker
> and leaves Branch edits for a person; a person approving every harvested sentence — nobody stays to approve after a
> deployment is handed over; custom memory telling the agent which questions to avoid — the empty-screen list never
> passes through an LLM; comparing every SQL a turn ran — an exploratory first query equals a simple question's whole
> query; requiring one table per answer — drops the exploratory questions that best show the product.
> 영향 도메인: starter_question, pipeline

## 1. Context

The empty conversation screen showed only Starter Questions an operator picked, plus, when turned on, Gold cases that
passed their last run (SQ-I17). In the field both fell short:

- The people who build a deployment hand it over and leave. A pinned list is not maintained afterwards and goes stale.
- A Gold case's utterance is the input the data agent receives, not what a person types to the Orchestrator; it reads
  like a request to a machine.
- Gold utterances often name absolute past dates, so drawn as they are they ask about periods nobody cares about now.
- A customer asked to keep certain questions off the screen. The first attempt was a custom memory telling the agent
  to avoid them, which cannot work: the list is read straight from storage. Per-Gold-case exclusion from the draw was
  added for that.

The deployment already records what its people ask: each chat turn keeps the sentence typed to the Orchestrator and the
data questions it handed to the data surface, with their SQL and row counts.

## 2. Decision

- **Material is the chat turn's own sentence**, never a data question's wording or a Test Case's question (SQ-I21).
- **Simple and compound are separate draw sources with their own slots**, told apart by the number of successful data
  questions (SQ-I20, SQ-I23). Compound stands last.
- **Simple groups by query shape and needs distinct askers** (SQ-I24): only the one data question's SQL, literals
  blanked, is compared; exploratory queries never enter because a simple turn has none.
- **Compound groups by intent through an LLM, and needs verification instead of an asker count** (SQ-I25, SQ-I28).
- **Only date phrases change**, moved relative to today by counting from the turn's day, within the report's relative
  date catalog; an anchor stays, and a phrase the catalog cannot say drops the sentence (SQ-I27).
- **A re-dated or compound sentence is asked once, as the harvest's Operator, and stands only if it answers with
  rows** (SQ-I28). The Operator is whoever turned the draw on (SQ-I20); not the person who typed the sentence, who
  never asked for this run (SX-I9). An Operator who left or lost the role stops verification instead of being
  replaced.
- **No person curates after turning it on**: harvest rebuilds material on a schedule from a recent window, keeps the
  previous material when it fails, and an operator only excludes (SQ-I29, SQ-I30, SQ-A6).
- The LLM step is one UTILITY node, `STARTER_HARVEST` — one call, no tool loop, no custom context (PL-I2b).

## 3. Why

- **Maintenance decided the gate.** A person approving each sentence is the safest shape, but the product is installed
  and handed over; a gate nobody staffs leaves the draw empty forever. Evidence replaces the person: distinct askers
  for what many ask, verification for what changed or explores, and one exclusion switch for what still slips through.
- **Picking is not writing.** SQ-I5 keeps the product from putting its own sentences in front of people because they
  may not reach the deployment's data. Material is the deployment's own sentences that did, so the concern does not
  apply; the product composes nothing and changes only date phrases.
- **Why not Prospector.** It reads data-surface workflows, which are exactly the Orchestrator's rewrites, one turn at
  a time, and what it leaves is a Branch edit for a person to apply (SG-I2). Choosing first questions needs the chat
  turn and a view across many turns, and the Starter Question list is not versioned.
- **Why two kinds.** Comparing every SQL a turn ran groups a complex question with a simple one whenever the agent's
  first exploratory query is that simple question. Keeping only one-table answers fixed that but dropped the questions
  where exploration happened, which are the ones that show what the product does. Counting successful data questions
  splits the two, and each gets a grouping that works for it.
- **Why relative wording, not a placeholder rendered at read time.** The agent already resolves "last month" when a
  person types it; storing the relative wording keeps the read path a plain list (SQ-I3) and the sent sentence
  identical to what is shown (SQ-I2).

## 4. Consequences

- **`starter_question.md`** — §1 adds the utterance draw. Vocabulary gains simple, compound, material, excluded,
  harvest, re-date, verify, exclude, draw source, chat turn, data question, query shape and asker; draw becomes
  source-neutral. New SQ-I20–SQ-I30, SQ-C6, SQ-A5, SQ-A6; SQ-C1 lists the utterance draw. §6 no longer puts generating
  or usage-based ranking out of scope as such: writing sentences and reordering shown Starter Questions stay out.
  Two distinct askers make a simple group material (SQ-I24); harvest reads the last 90 days (SQ-I29).
- **`pipeline.md`** — the NodeType table gains `STARTER_HARVEST` under UTILITY.

## Appendix

### Changelog
- **2026-11-09** — Written.
