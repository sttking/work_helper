# f3k8dv. On a phone the docked conversation is one row until the person asks for the composer — Decision Record

> Date: 2026-12-26
> Decision: In quring, while the result panel is shown on a phone width (≤767px), the conversation under it is one row: expand the conversation, the turn's state, and open the composer there. The composer and the latest answer stand only while the person has opened them.
> Rejected: Keeping the composer and the latest answer in the strip at all times — they took 28–40% of the screen, and with the keyboard up or the phone on its side the composer itself was cut off. Removing the composer from the strip — the person could no longer speak to a report they are watching, which is what the strip is for (ADR w77qnx).
> 영향 도메인: chat_workspace

> Relation: partially supersedes [w77qnx](w77qnx-on-a-phone-the-conversation-docks-under-a-shown-chat-workspace.md) §2 on what the strip holds, for quring. web_quvi keeps w77qnx as it is.

## 1. Context

w77qnx put the composer and two lines of the latest answer under the Chat Workspace, meaning a strip that leaves the
report nearly the whole height. On a phone the composer is two rows of thumb-sized buttons, so the strip measured 239px of
an 844px screen, 322px with follow-up questions, and its 40% cap on a short one. The cap cut from the bottom: with 460px
left above a keyboard, the send button lay below the edge of the screen. A person reported that the chat covers the pane.

## 2. Decision

- The strip is one row, 44px high. It expands the conversation (closing the panel, as before), says when a turn runs or
  waits for the person, and opens the composer in place.
- With the composer open, the panel stays. The latest answer steps aside on a short screen, follow-up questions are left to
  the full conversation, and the composer is never cut off.
- Opening the panel anew starts from the one row. Nothing of this is stored.

## 3. Why

Most of the time a person opens a report to read it, and only sometimes to steer it by words. One press more for the
second is a smaller price than a third of the screen for the first.

## 4. Consequences

- **`chat_workspace.md`** — CW-I16: what the strip holds in quring, and what stays on the screen with the composer open.

## Appendix

### Changelog
- **2026-12-26** — Written.
