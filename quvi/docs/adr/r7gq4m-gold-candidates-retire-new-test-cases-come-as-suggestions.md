# r7gq4m. Gold Candidates retire; new Test Cases from conversation come only as Suggestions — Decision Record

> Date: 2026-10-26
> Decision: Stop judging executed SQL into Gold Candidates and drop their queue, card and table. A new Test Case from
>   conversation enters only as a Suggestion; its Gold SQL may be the agent's, and [Apply] registers it only if every
>   Gold SQL in it runs on the card's Branch. The screen becomes **Suggestions**, one queue; signals order new Test
>   Case Suggestions.
> Rejected: keep mining every turn and rank the candidates better with signals — signals are sparse and the queue grows
>   faster than people judge; keep both tabs — two queues for one job, one of them unread; keep "Gold is only SQL that
>   ran" (ADR 0122) — the person judging is the gate for correctness, and the machine floor is that it runs.
> 영향 도메인: suggestion (takes over the signal ledger), gold_digger (**retired** — spec file deleted), quvibot,
>   test_infrastructure, ui_glossary, ui_ux, yaja_and_predict_timeout, nl2sql_runtime, universe, trace, voc,
>   starter_question, conversation, sl_version, mcp_server_forward, web_integration, observability, issue
> Relation: replaces ADR [0132](0132-gold-digger-is-a-registration-feature-not-a-workflow.md) and the Gold Candidate half
>   of ADR [zzypv8](zzypv8-a-person-presses-the-card-that-judges-a-suggestion-or-gold-candidate.md); reverses the
>   "Gold only from SQL the agent executed" rule of ADR [0122](0122-gold-digger-retired-gold-comes-from-sql-agent-feedback.md).
>   0122's reason for retiring the separate discovery tool still stands: Gold comes from real conversations.

## 1. Context

Gold Digger existed because there was no way to make Gold from the conversation with the user: every executed
statement was judged against the Gold set in the background, the ones that were not duplicates became Gold
Candidates, and users' signals (saving the SQL as a query, using it in a report) ordered the queue for an operator.

Two things changed. **The answering agent now leaves a new Test Case as a Suggestion** when the user settles what the
answer depends on (`suggestion.md`, ADR zzypv8), so conversation already has a way to Gold. And the candidate queue
did not scale: every turn produced a candidate, most users leave no signal, and a signal on a statement close to
Gold did not tell which statement was Gold. The queue grew faster than anyone could judge it, and the Suggestion tab
next to it held the items people did act on.

## 2. Decision

1. **No background judging.** Executed statements are no longer compared with the Gold set; no candidate is made.
   The queue, its QuviBot card (`ReviewGoldCandidate`) and the `quvi_gold_candidate` table go (changeset v2.16.9).
   Pending candidates are discarded, not migrated.
2. **New Test Cases from conversation enter only as Suggestions.** The answering agent (or QuviBot) writes the question
   and Gold SQL; a person registers it by pressing the card.
3. **Agent-written Gold SQL is accepted; it must run.** [Apply] runs the Gold SQL, every alternative Gold SQL and every
   follow-up turn's Gold SQL on the card's Branch the way QuviBot's ExecuteSql does, and registers nothing if one does
   not run. The screen shows the same check before handing over. Correctness stays the person's.
4. **One screen, Suggestions.** The Gold Digger screen is renamed and keeps only the Suggestion queue, with a kind
   filter (Test Case · Semantic Layer · Context). The old address redirects.
5. **Signals stay and move to `suggestion.md`.** Saving and report use are still recorded per turn. They are shown on
   new Test Case Suggestions only, and order only among rows with the same target and people counts.

## 3. Why

The judging time of the organization's people is the scarce thing, not candidates. Mining every turn spends the
machine's effort where the bottleneck is not, and hands people a list they cannot finish. A Suggestion already comes
with the conditions the user settled and the reason, which is what a person needs to judge.

Requiring Gold to be SQL that ran (0122) protected the yardstick from being invented away from real use. Suggestions
still come from real conversations, so that holds; what changes is that the SQL may be the agent's rewrite of what
ran. That is the person's call on the card. The machine adds one floor: a Gold that does not run fails every grading
and points at the yardstick instead of the Semantic Layer.

A background agent that reviews conversations and leaves Suggestions is the likely next step for passive capture;
it would write into this same queue. It is not part of this decision.

## 4. Consequences

- **`gold_digger.md`** — deleted. Rules that outlive it move:
  - the signal ledger becomes SG-I16 and SG-I17; the ordering becomes part of SG-C2;
  - the run check is SG-I15; SG-A1 and SG-A2 are rewritten;
  - the rerun-coordinate pointer in `universe.md` now names UNI-C15.
  The rewrite, round-trip, over-specification, duplicate and preview rules retire with it.
- **`quvibot.md`** — BOT-A6 (the Gold Candidate card) is removed.
- **`yaja_and_predict_timeout.md`** — YJ-A14 now states only this domain's half of the fingerprint (names kept,
  literals dropped); the other consumer is gone.
- **`test_infrastructure.md`** · **`sl_version.md`** · **`starter_question.md`** — registration paths and "where Gold
  comes from" point at Suggestions (SQ-I15 now cites SG-I1 and SG-I15).
- **`ui_glossary.md`** · **`ui_ux.md`** — `Gold Digger` and `Gold Candidate` become not-terms; the Evaluation bundle
  is Agent Test · Suggestions.
- **Prose pointers** in `nl2sql_runtime.md`, `trace.md`, `voc.md`, `conversation.md`, `mcp_server_forward.md`,
  `web_integration.md`, `observability.md` and `issue.md` drop the retired consumer.

## 5. Intended asymmetries / exceptions

- **The utterance rewriter stays** without its Gold rules: a saved query's title draft still uses it.
- **`PromotionBasis` values written by Gold Candidate approval stay** on existing Test Cases. No new row gets them.
- **Old QuviBot conversations still show Gold Candidate cards**, read-only and marked retired.
- **Audit Log rules for `ReviewGoldCandidate` and the old Suggestion route stay**, so old lines keep their category.
- **Old ADRs keep their links to `gold_digger.md`**; they record the decision at the time.

## Appendix

### Changelog
- **2026-10-26** — Written.
