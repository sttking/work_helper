# w77qnx. On a phone the conversation docks under a shown Chat Workspace — Decision Record

⚠️ **Partially superseded by ADR [f3k8dv](f3k8dv-on-a-phone-the-docked-conversation-is-one-row-until-asked.md)** (2026-12-26) — §2 on what the strip holds, for quring: one row until the person opens the composer. The rest (the strip under the shown workspace, its expand control, nothing stored on a phone) and all of web_quvi's screen stand.

> Date: 2026-12-14
> Decision: On a phone width (≤767px), while the Chat Workspace is shown (and the view is not the dashboard view), the conversation stays on screen as a thin strip under it — the composer and the latest answer only — so the Canvas's report keeps most of the height. The strip's expand control closes the Chat Workspace and the full-screen conversation stands, as before.
> Rejected: Keeping one panel at a time with the conversation hidden whenever the Chat Workspace is shown — the person speaking to or typing at a screen cannot see the report they are moving (issue #10319). Stacking both panels at equal share — each gets half of a phone's height, as ADR lgip7x found.
> 영향 도메인: chat_workspace, web_quvi

> Relation: partially supersedes [lgip7x](lgip7x-chat-and-quvibot-console-work-on-phones.md) §2 on how Chat lays out while the Chat Workspace is shown.

## 1. Context

ADR lgip7x made Chat on a phone one panel at a time, because stacking the conversation above the workspace left each
half a phone's height. That holds when the person reads or writes: one of the two is the work. It breaks when the
person drives the report by words, which issue #10319 adds: the Orchestrator moves the screen of the report the person is
viewing (`ControlCanvas`), and the person has to see the Canvas while they ask. With the conversation hidden behind a
full-screen Chat Workspace, the composer is not reachable and the report cannot be watched while talking.

## 2. Decision

- While the Chat Workspace is shown on a phone width and the view is not the dashboard view, the conversation is a strip
  at the bottom: the composer (with its attach, dictation and send controls) and the latest answer cut to two lines.
  The Chat Workspace takes the rest.
- The strip's expand control closes the Chat Workspace; the full-screen conversation then stands, as lgip7x decided. The
  report stays in the Canvas.
- Everything else of lgip7x stands: one breakpoint, CSS lays it out, what a phone opens or closes is not stored, the
  full-screen choice and chat position of a wide screen are not changed, the dashboard view shows the report alone.

## 3. Why

lgip7x rejected stacking at an equal share, and that reasoning still holds for equal shares. A strip is not an equal
share: it gives the conversation only what a person needs while watching the report — a place to speak or type, and the
last answer — and leaves the report nearly the whole height. Reading a long answer or going back through the
conversation is still the full-screen conversation, one tap away.

## 4. Consequences

- **`chat_workspace.md`** — CW-I16: a small screen keeps the conversation reachable while the Chat Workspace is shown,
  and an answer ending still never moves the screen (CW-I3).

## Appendix

### Changelog
- **2026-12-14** — Written.
