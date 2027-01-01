# pve2l8. Prospector reads a person's turns under that person's settings and leaves Suggestions — Decision Record

> Date: 2026-10-26
> Decision: Add **Prospector**, a background agent that reads chat turns and leaves Suggestions of every kind — new
>   Test Case, Semantic Layer edit, Context edit — in the existing queue. It never applies or judges. Each person's
>   turns are read as that person, under that person's settings: the Universe's default with the items a Universe
>   Admin filled for their own turns on top (read scope, schedule, LLM, Suggestion kinds, off). It may rewrite Gold SQL; [Apply]
>   still runs it first.
> Rejected: one Prospector per Universe under a designated Operator — one setting cannot serve people whose LLM,
>   quiet hours and interests differ; one Prospector per Universe Admin over the whole Universe — the turns of people who
>   cannot configure anything would have no setting of their own; skipping every turn the answering agent already
>   suggested on — that agent may have left a Test Case and missed a Semantic Layer or Context edit; a standing
>   Prospector Branch — a Suggestion names no Branch, the presser's does (SG-I2); a service identity — quvi has none
>   (SX-I9).
> 영향 도메인: suggestion, universe, sql_execution, audit_log, pipeline, ui_glossary, ui_ux
> Relation: the follow-up ADR r7gq4m §3 anticipated ("a background agent that reviews conversations … would write into
>   this same queue"). Answers ADR 0106 §3 (§3 below). Rewords SG-A2. Extends UNI-I10 (a Universe Admin keeps one more kind
>   of personal setting).

## 1. Context

r7gq4m left one way into the Suggestions queue: the answering agent, during the turn. It cannot see what happens
after the turn — the user saving the SQL, editing it before keeping it, using it in a report — or patterns across
turns and users. A background reader can.

Deployments and people differ in what they want read (every turn, or only corrections), when (a quiet hour for LLM
usage, or right away) and with which LLM. quvi already has the shape for this: a Universe value with a person's
filled items on top, choices limited to a list opened for it (UNI-I10, for the answering LLM).

## 2. Decision

1. **Settings: Universe default, Universe Admin overlay.**
   - The Universe Admin sets the Universe's Prospector default, including whether Prospector is on for the
     Universe.
   - A person with the Universe Admin role (a System Admin holds what it does, AR-I1) may override, for their own
     turns, any of: **read scope**, **schedule**, **LLM**, **Suggestion kinds**, and may **turn Prospector off** for
     their own turns. Only filled items override; the rest come from the default. People without that
     role keep no Prospector setting — they never see a Suggestion (SG-I7) — so their turns follow the default.
   - LLM choices come from a list the Universe Admin opens in the default, never free input (as UNI-I10). The LLM is a
     model name on the Universe's provider; empty means the Prospector node's model. The person's personal LLM
     adjustment does not reach Prospector — it is the answering agent's.
2. **Whose settings, whose identity.** A turn is read under the settings of **the person who asked it**, as that
   person (SX-I9 row 1: the person the turn belongs to). That identity fixes the Universe whose main is read; the
   LLM is the one their settings resolve to. The Semantic Layer is read as an editor reads it, without the asker's
   Access Rules: those are judged from Request Attributes, which quvi does not store (AS-I1), and the Suggestions
   are judged by a Universe Admin, who sees the Semantic Layer whole.
3. **Read scope**: every turn, or any combination of: turns with a signal (`SAVED_SQL`, `SAVED_SQL_EDITED`,
   `REPORT_DATASET`, `REPORT_DATASET_EDITED`) · turns whose SQL the user edited before keeping it · turns with a VOC
   report (`voc.md`; the VOC flow itself is unchanged). Each turn is read once; a
   per-person watermark records how far. Prospector reads the question, clarifying questions and answers, the SQL the
   turn ran, the user's kept version if any, the VOC report's text if any, and the Semantic Layer and Test Cases on main. **Never result rows.**
4. **Schedule** (one of): at a set time (KST), reading what entered the scope by then · as soon as a turn enters the
   read scope (on the turn's end for "every turn", on the earliest chosen signal or VOC report otherwise), within a
   minute. Turns that enter while Prospector is off for their asker are never read, so turning it back on does not
   flood the queue.
5. **Suggestion kinds** (any of): Test Case · Semantic Layer · Context.
   - **Test Case**: the question and a Gold SQL that Prospector may write or rewrite, as the answering agent may
     (r7gq4m §2.3). It does not run it; [Apply] runs every Gold SQL as the presser (SG-I15).
   - **Semantic Layer / Context**: the same Suggest tools and arguments as the answering agent.
6. **Overlap and repeats.**
   - A turn the answering agent already suggested on is still read; Prospector adds what that agent did not.
   - Prospector does not add a Suggestion identical (same tool, target and arguments) to one that is Unjudged — it
     would be a pure copy. A different Suggestion on the same target is added, and counts in the same-target order.
   - A target a person Discarded may be raised again.
7. **No cap.** Nothing limits how many Unjudged Suggestions Prospector leaves. The default order (same-target
   count, then people, then signals) is what surfaces the important ones.
8. **What it writes.** A Suggestion with `source = PROSPECTOR`, `workflowId` and `userId` of the source turn, and
   the Universe of the turn (TR-I9). The excerpt rule is unchanged (SG-I10). Its tool calls are recorded with the
   actor `prospector`, not the person whose turn it read (AU-I5).
9. **Applying is unchanged** (SG-I2, SG-I15). Prospector adds no path to the Semantic Layer, Context or Test Cases.
10. **Where it lives.**
    - **Runtime**: a dispatcher ticking every minute (as Yaja's), holding a DB lease row `prospector`, that reads
      the turns whose owner's schedule is due. It scans what ended, was signalled or got a VOC since its last scan, so
      "as soon as" needs no hook in the turn end or the signal path. One `quvi_workflow` row per turn read, type
      `PROSPECTOR` and named after the source turn, so a person can trace why a Suggestion exists and a turn is never
      read twice. A read that fails is not retried. The lease row lives in the existing name-keyed scheduler lease
      table, seeded at boot.
    - **Agent**: a `PROSPECTOR` node under `ANALYTICS`, seed prompts in Korean and English, read tools plus the
      Suggest tools. Its node LLM is what the person's settings resolve to. Like every tool-calling node it loads the
      Memory and Skills an operator places on it.
    - **Storage**: the Universe default and each person's overlay and watermark are `quvi_text_store` JSON keys. No
      table, no changeset (`/reversible-experiment`: off by default, proposal queue only). Neither setting is a
      Version value: it operates the queue, it does not answer on the Universe's data.
11. **Surfaces** (UX-C1). Both settings are writes a person is responsible for: one outlet each, a screen; no tool, no
    external API.
    - A **Prospector page** in the Context group, after Suggestions: Prospector leaves the Suggestions judged there,
      which become the Test Cases Agent Test runs, so the three are one job (UX-I12). It has two tabs:
      - **Reads** (monitoring): every turn Prospector picked, read, failed or skipped, with why it entered the scope,
        the LLM, tokens and the Suggestions it left, each linked to its Trace (SG-I22, UX-I8).
      - **Settings**: the Universe default, and under it a Universe Admin's overlay ("My turns"). The personal LLM
        adjustment has no screen to sit beside, and the people who may keep an overlay are exactly the people that
        page admits (UX-A9).
    - The Suggestions page gains a **source filter** (answering agent · Prospector) and shows the source on each row
      and card; QuviBot's `ListSuggestions` returns the source.

## 3. Why — and the answer to ADR 0106 §3

0106 asks of any autonomous proposal: *is the material for its judgment inside the workspace?*

- **The material is a person's own turn.** Prospector reads what a user asked, settled and kept; it carries that to a
  person who can judge it. Where it rewrites Gold SQL, the rewrite is a draft on a card, and correctness stays the
  presser's, as for the answering agent (r7gq4m §3).
- **The judge is a person, every time.** Nothing applies without a press (SG-I1).
- **It is not a loop.** Its input is turns, never its own Suggestions: each turn is read once, and nothing it left
  feeds its next read. A Discarded target comes back only from a new turn, not from Prospector revisiting its output.

Against SG-A2: SG-A2 forbade a background **judge** over executed statements. Prospector judges nothing; it drafts
Suggestions a person judges.

## 4. Consequences

- **`suggestion.md`** — SG-I18 (as the asker, under the asker's settings; never result rows), SG-I19 (read scope,
  schedule, once), SG-I20 (no copy of a waiting Suggestion), SG-I21 (chosen kinds only, applies nothing), SG-A7 (no
  cap), SG-A8 (the asker is the Suggestion's user). SG-I11 takes the Universe from the source turn for both sources.
  SG-A2 is reworded: no background judge; Prospector drafts, a person judges. Source becomes a filter (SG-C2) and a
  list field.
- **`universe.md`** — UNI-I17: the Prospector default per Universe, outside the Version axis; UNI-I10 widens: a
  Universe Admin also keeps a Prospector overlay, filled items only, choices from opened lists.
- **`sql_execution.md`** — none needed: Prospector runs no SQL on the customer DB. Noted in Out of scope, since SX-I9
  is the rule a reader will look for.
- **`audit_log.md`** — the `prospector` actor joins the non-person actors (AU-I3 row 1, AU-I5).
- **`pipeline.md`** — the `PROSPECTOR` node under `ANALYTICS`, a tool-calling node (PL-I11).
- **`ui_glossary.md`** — `Prospector`: the background agent that reads turns and leaves Suggestions. Not-terms:
  Gold Digger, Miner, Scout. The `Suggestion` entry gains Prospector as a second source.
- **`ui_ux.md`** — UX-A9: the overlay sits on the Prospector page's Settings tab, under the default.
- **`suggestion.md`** — SG-I22: every picked turn leaves a read (read, failed or skipped) with its record.

## 5. Intended asymmetries / exceptions

- **Turns of people without the Universe Admin role are read, but they cannot tune how.** They never see Suggestions (SG-I7), so the setting
  would be about something invisible to them; the Universe default stands for them.
- **A Suggestion's `userId` is the asking user even when Prospector wrote it**, so it counts toward "people" in the
  default order; `source` says who wrote it.
- **The Assayer keeps its arbitrary-user identity** for now; this ADR does not copy it.

## Risks accepted

- **Volume.** "Every turn" with no cap is the read pattern r7gq4m retired for outgrowing the people judging it. The
  difference now is that a deployment chooses it, and the order surfaces repeated targets first. If a queue outgrows
  the people judging it, the remedy is narrowing the default's read scope.

## Open questions

- Tokens per read are shown; should the page also show money? That needs a price per model, which QUVI does not keep.

## Appendix

### Changelog
- **2026-10-26** — Drafted from the decisions of 김하정 (settings layering and who overrides, on/off, read scope incl.
  VOC, schedule, kinds, Gold SQL rewrite, overlap, exact duplicates, Discarded repeats, no cap).
- **2026-10-26** — Implemented with the spec changes. Settled while building: "as soon as" is the next minute's tick
  rather than a hook; the overlay sits under the default on the Settings screen (no personal settings screen holds
  the LLM adjustment); LLM choices are model names on the Universe's provider that the default opens; Test Cases are
  given to Prospector as their questions; a failed read is not retried; turns that enter while off are skipped.
- **2026-10-27** — Placement and monitoring, decided by 김하정: Prospector moves from a Settings tab to its own page in
  the Evaluation group, with a Reads tab that monitors it. Every picked turn now leaves a read, including skipped
  ones and failures before the run starts (SG-I22). The page links to the Suggestions Prospector left, locks "My
  turns" while the default is off, and picks LLMs from the provider's model list when it gives one.
- **2026-10-27** — Placement and the read of the Semantic Layer, decided by 문예빈: main folded the Evaluation group into
  the Context group, so the Prospector page sits there, after Suggestions. SG-I18 no longer claims the asker's reach
  bounds the Semantic Layer read: Access Rules need the asker's Request Attributes, which are not stored (AS-I1), so
  it is read as an editor reads it.
