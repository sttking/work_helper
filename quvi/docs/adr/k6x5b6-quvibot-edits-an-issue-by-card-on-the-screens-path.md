# k6x5b6. QuviBot edits an Issue by card, on the Issue screen's server path — Decision Record

> Date: 2026-11-12
> Decision: `EditIssue` raises an edit card (current value → new value for title, kind, assignee, due date, plus targets
>   to link); [Apply] calls the Issue screen's own edit and link paths as the presser, recorded via QuviBot. A second
>   write outlet in the web console, declared as an exception to UX-I1 like Suggestion judgment (ADR dgdkku).
> Rejected: keep edit on the screen only — the conversation holds the values (a Trace turn's workflowId, "next Friday")
>   and the screen makes the person copy them; a direct-write tool — assignee and due date change others' work, which
>   the model's reading of the operator must not do (ISS-I3's reason); a new server path for the card — two paths split
>   checks and defaults, which is the cost UX-I1 guards against.
> 영향 도메인: issue · ui_ux · quvibot

## 1. Context

QuviBot could create an Issue by draft card (`CreateIssue`) and comment on one (`CommentIssue`), but not change one:
ISS-A2 sent reassignment and due-date changes to the Issue screen, and links other than the Branch QuviBot opens were
added only there. Operators work an Issue in the conversation — they read a Trace turn, decide the deadline moves —
then had to open the Issue screen and retype the workflowId or date. The request was to edit by card, as Issues are
created.

## 2. Decision

- **D1. `EditIssue` raises an edit card; it writes nothing.** The card carries, for each field that would change, its
  value when the card was raised and an editable new value, and the targets not yet linked. Fields equal to their
  current value and targets already linked are dropped; if nothing is left the call is rejected. The same checks as
  the screen's edit and link run before the card stands (assignee eligibility, VOC/QuFeed kind, Branch link scope).
- **D2. [Apply] calls the screen's paths.** The card posts to the same edit and link endpoints the Issue screen uses,
  as the person who pressed, and the timeline records each line via QuviBot. No server path is added.
- **D3. A card raised before someone else's change does not undo it.** On [Apply] the card re-reads the Issue; a field
  that moved away from the card's current value (and is not already at the new value) stops the whole apply. A field
  already at its new value is skipped, so a card that failed half-way can be pressed again.
- **D4. Close, reopen, remove a link and answer a VOC stay on the screen.** Closing ends the work for everyone, and
  removing a Branch link stops its merge from closing the Issue.

## 3. Why

ISS-I3's reason for the card — assigning adds to someone's work, so the model must not do it — is met by a card the
person presses, as with create. UX-I1's cost of two write outlets (split checks and defaults, "where do I change this")
is reduced the way dgdkku did: both outlets run one server path, and the outlets split by where the values are — the
screen when the person is looking at the Issue, the card when the conversation already holds them.

## 4. Consequences

- **`issue.md`** — Edit card in Vocabulary; apply in Actions; ISS-C10 (raise), ISS-C11 (apply); ISS-C4 and ISS-C6 note
  the card runs them; ISS-A1 (create and edit by card); ISS-A2 (close, unlink and answer stay on the screen).
- **`ui_ux.md`** — UX-I1's exception adds Issue edit and link.
- **`quvibot.md`** — Purpose lists edit cards with Issues.

## Appendix

### Changelog
- **2026-11-12** — Written.
