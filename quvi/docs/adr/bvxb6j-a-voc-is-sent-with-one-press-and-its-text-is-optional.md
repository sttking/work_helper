# bvxb6j. A VOC is sent with one press and its text is optional — Decision Record

> Date: 2026-12-07
> Decision: The chat screen's report form drops the three fixed reasons and makes the text optional, so sending a VOC is one press. A person who wants to say more says it in full: through an MCP client's agent, which writes the situation and has the person confirm it (ADR gaapxh). The Issue title is the first line of the text, or the question objected to when there is no text.
> Rejected: removing the report button — users often do not know VOC exists, and an agent only offers it after the user complains, so a button is the one entry that needs no one's initiative; chat's own agent does not offer it yet either (chat has no confirmation card for it). Keeping a required reason — it made the press slower and was a guess the user made about their own problem; the reason was only ever a routing hint in a notification (VOC-I8). Keeping the reason as an optional list — a half-filled list is a signal nobody can rely on to count or route.
> 영향 도메인: voc, web_quvi

## 1. Context

The VOC form asked for one of three sentences and required text under it. Both are friction at the moment the user is annoyed, and a user who does want to explain (what was expected, what the figures should be) had only a small box. MCP clients now let an agent write that explanation and the person confirm it (ADR gaapxh), so the screen no longer has to be where long explanations are written.

## 2. Decision

- The report form has one optional text box and a send button that is always enabled.
- VOC-C1 accepts empty content. Nothing else in registration changes: the turn must be one the reporter can see, the Universe is the reporter's.
- The Issue title is the content's first line; with no content it is `VOC — <the question>`.
- A notification carries a reason only for VOCs that have a reason line (VOC-I8): the Notification-mail report (VOC-A5) and VOCs registered before this.
- "My VOCs" shows a "(no text written)" line where the text would be.

## 3. Why

A VOC is a signal that an answer was wrong; the cheapest honest signal is the press itself, and the question and answer already travel with it. Text and a reason were never what made the VOC useful to operators: the utterance and the Trace turn were.

## 4. Consequences

- **`voc.md`** — VOC-C1 (content may be empty, title rule); the Purpose and the open question about a separate reason value.
- **`voc.md`** VOC-C12 and ADR gaapxh are unchanged: the MCP path already has no reason.
- Not decided here: a chat-side agent entry. Chat's Orchestrator does not offer `RegisterVoc`, so for now "say more" has no path inside chat.

## Appendix

### Changelog
- **2026-12-07** — Written.
- **2026-12-07** — "Not decided here: a chat-side agent entry" is decided: chat's Orchestrator offers `RegisterVoc` and the person finishes in the report form (ADR gaapxh), so "say more" has a path inside chat.
