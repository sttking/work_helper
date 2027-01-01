# ftxajw. The Retrieval weight Proposal applies itself after a merge — Decision Record

> Date: 2026-12-05
> Decision: The Retrieval weight Proposal that auto-tune makes on a merge's new main is always applied by the server,
>   under fixed guards: only the Version's latest measurement, once, never a failed run's, and only one that found an
>   improvement. No person approves, dismisses or re-measures it — on no screen and through no QuviBot tool — and the
>   merge dialog closes when the merge returns, with no tuning step after it and no weight preview before it.
> Rejected: a person approving or dismissing the Proposal — the Universe setting "Apply weights after merge" as a
>   standing approval (SLR-C16 as written before), the merge dialog's tuning step, and QuviBot's card for it — the
>   setting already defaulted to on, and with Expression Linking's Decision Head judging every Expression with no K
>   (DN-I17) the weights matter only for Schema Linking's candidate top-K in a large Universe and for lexical fallback,
>   so the gate cost a tool, a setting and a screen step for little; a manual re-measure as the recovery path — it
>   existed to rescue a Proposal waiting for approval, and a missed run now costs at most one merge's tuning.
> 영향 도메인: semantic_layer_retrieval, quvibot, tui, sl_version

## 1. Context

Auto-tune measures Retrieval weights once on every merge's new main and yields a Proposal (SLR-C15). Applying it went
through approval: an operator's, in a tuning step the merge dialog opened after the merge, or the Universe's "Apply
weights after merge" setting, which applied it with no confirmation and defaulted to on. QuviBot had a tool beside its
read that re-measured on the recovery path and raised a card to apply or dismiss main's Proposal, and the screen had a
re-measure button for a run that failed.

Meanwhile Expression Linking's Decision Head came to judge every Expression in scope with no K (DN-I17). Retrieval
weights still decide Schema Linking's candidate top-K in a Universe large enough to narrow, and the lexical fallback
when no head or Provider Decision is set — but no longer the Expressions that reach the prompt in the common case.

## 2. Decision

1. The server applies the new main's Proposal as soon as the measurement ends, in every Universe. The guards that
   approval enforced stay: only the Version's latest measurement, once, never a failed run's, and only one that found
   an improvement.
2. The setting goes. Its stored value is no longer read or written.
3. The manual paths go: the apply, dismiss and re-measure endpoints, the screen's buttons for them, and the QuviBot
   tool. QuviBot's read keeps the latest measurement of main and whether it was applied; it is the one place the result
   is read.
4. The merge dialog ends with the merge: no tuning step after it and no Branch weight preview before it. No one decides
   on the weights, so a preview before the merge or a step after it informs no decision.
5. A failed measurement or a failed application is logged, leaves the weights as they were and never affects the
   merge; the next merge measures again.

## 3. Why

Approval was born when the trigger moved to the merge: weights could then change while nobody watched, so the search
was separated from the write and the write waited for a person. The separation still earns its keep — it makes the
search rerunnable and lets the guards pick one Proposal — but the person did not. The default was already on, so most
Universes never saw the step; where it was off, the step held the operator in the merge dialog for a minute or two and
a Proposal left pending was seen by nobody. Once the Decision Head took Expression selection away from top-K, what the
gate protected became small, while it still cost a QuviBot tool, a setting and a screen step.

## 4. Consequences

- **`semantic_layer_retrieval.md`** — SLR-C16 states the server's application and its guards with no setting. SLR-C13
  separates search from apply without approval, SLR-C14 drops approval from rerun safety, SLR-C15 has no manual trigger,
  recovery included, and SLR-C17 ends the merge with no tuning step and leaves the results to QuviBot's read. The
  setting's vocabulary row and the pending-approval state go.
- **`quvibot.md`** — BOT-C30 no longer lists the Proposal decision among the card ops; the auto-tune loop open
  question no longer says QuviBot re-measures or decides.
- **`tui.md`** — TUI-C18: nothing about the Proposal is QuviBot's.
- **`sl_version.md`** — SV-I5's code link follows the apply path.

## 5. Intended asymmetries / exceptions

- The stored column of the old setting stays in the schema, unused, until a changeset removes it — a schema change
  needs its own version bump.
