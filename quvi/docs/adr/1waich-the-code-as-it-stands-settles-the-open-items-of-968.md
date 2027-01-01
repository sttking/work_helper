# 1waich. The code as it stands settles the open items of #968; the spec follows it — Decision Record

> Partly superseded 2026-10-12: row (2)'s `preview_logs` answer cap — there is no cap now. The rest stands.

> Date: 2026-10-02
> Affects: `../spec/*.md` (the items listed in §2) · `../ops/` · `../cp_share/deployment.md`

## 0. Summary / TL;DR

Writing the #608 ADRs (#927) turned up 113 places where spec and code disagree (#968). #1006 fixed the ones that
needed no decision and left about forty marked "decision needed" — numbers, notice recipients, security judgements
and behaviour choices — plus two holds from #608 (web_auth I5, the scope of `Proc.spawn`).

They were decided all at once: **the code at main on 2026-10-02 is right, and the spec follows it.**

- A number whose original basis is gone keeps its value. Its grade is *arbitrary — the basis is gone, kept as it is*.
- A behaviour the spec did not describe, or described otherwise, is written down as the code does it.
- An unverified **safety** assumption is not decided by this rule. It goes to its spec's Open questions.
- The infrastructure items follow control-plane's answer on #968: what control-plane runs is described there, not here.

## 1. Context

- **Where the items came from.** Each #968 item was observed on 2026-10-01 by reading the code at main; none was
  reproduced. #1006 re-checked and fixed the ones where the code was plainly right or the spec was the SoT, and listed
  the rest under "결정 필요".
- **What most of them had in common.** The basis of the current value or behaviour had gone — Google Chat's reply
  windows and message limit (#487), the Java process model (#753), the person PR workspace — while the
  code kept working. The spec still gave the old reason, or a reason that was never true.
- **The cost of deciding each one.** About forty separate questions, each small, with the code already running in
  production for weeks without incident on any of them.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The open "decision needed" items of #968 and the two #608 holds | The code at main on 2026-10-02 is the decision; spec, docs and comments follow it | decided 2026-10-02 | The code is what has been running; a spec that disagrees with it misleads the next reader more than an old value does |
| (2) A number whose basis is gone (the deploy-tree lock wait 8 s, the `preview_logs` answer cap, the docmill update limit 20 s, the preview concurrency cap 15, the audit screen's page sizes) | Kept; graded arbitrary — basis gone, kept as it is | decided 2026-10-02 | Nothing measured says another value is better; changing it would be a new guess |
| (3) An unverified safety assumption (the preview fallback key over a live dump, the guessability of the 6-hex workspace suffix, the git-guard hook under an `ultra` subagent, and the like) | Not decided; written as an Open question in the spec that owns it | decided 2026-10-02 | "The code is right" says nothing about whether it is safe |
| (4) What control-plane runs (the box, the preview certificate and its renewal, DNS, the edge nginx, the slot count) | Deleted from q-play's ops docs and specs; the seam keeps only the contract | control-plane's answer on #968, measured 2026-10-01 | A q-play agent can neither change nor measure them, and these descriptions had already gone stale |

## 3. Alternatives

- **Decide each item on its own.** The right answer for any one of them, but it would have left the specs wrong for
  as long as forty questions took, and most would have ended at "keep what runs".
- **Leave the items open in #968.** An open drift list is read by nobody once its issue is closed; the spec is where
  the next reader looks.
- **Fix the code toward the spec.** Several spec statements were never true of any code (a reason that does not hold,
  a check nobody performs); moving the code to them would be new design, not a fix.

## 4. Consequences

- A value or behaviour settled here can be revisited, but by a new ADR with a reason — "the spec said otherwise" no
  longer counts.
- Some behaviour the spec now states plainly may be worth changing (a broadcast reaching leavers, an hourly re-review
  ending in a repeated admin notice, an orphan sweep that can remove a live liquibase workspace). Writing it down makes
  it visible; changing it is a separate issue.
- Rubric r1's header still carries the replaced "add an item when a reviewer objects" rule. It is a production DB
  revision, not code, and is out of scope here; it changes only through the rubric's own approval flow.
- The Open questions added under (3) are the remaining work of #608.
