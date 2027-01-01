# qp0072. Several conversations at once — a conversation thread has its own session and sandbox — Decision Record

> Partly superseded 2026-09-30 by [qp0161](qp0161-the-chat-is-conversations-notices-go-to-the-notifications-screen.md): "the main timeline stays the person's main conversation" (main is 이전 대화, one conversation in the list) and (3)'s "anywhere else: the main session" (a thread under a card or a notice or work thread is its own conversation). The rest stands.
> Date: 2026-09-28
> Affects: `../spec/conversation_model.md`(I1) · `../spec/console_chat.md`(I7a) · `entity/ChatSession` · `service/chat/ChatSessionService` · `service/command/QPlayEventService`·`SlashCommandService` · `service/webchat/ChatContextService` · `static/js/chat.js` · `templates/console/chat.html` · `db/flyway/V20260928_01__chat_session_thread.sql`

## 0. Summary / TL;DR

A person can hold several conversations at once. [새 대화] above the chat's thread list opens a **conversation thread**
(`conv-…`). Each conversation thread has its own session, and so its own sandbox (qp0048): its own files, its own Claude
context, its own `/clear`. The main timeline stays the person's main conversation, as before.

## 1. Context

- **What the PR sandbox gave.** One person could run several PR workspaces at once: each had its own thread, session
  and container, so one fix and one feature could proceed side by side. Editing moves into the conversation sandbox,
  so that ability has to live there.
- **The conversation was one per person.** A READ_ONLY session is unique per (email, space) by a partial unique index.
  Every web chat message — main, or a reply under an answer — went to it. A sandbox is per session (qp0048), so in effect
  a person had one sandbox.
- **Expand-only migrations** (`deploy_runtime.md` I12). The unique index on READ_ONLY cannot be loosened in the same
  deploy that relies on it, because the old slot is still serving.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) A conversation thread | A thread whose id starts with `conv-`. The screen makes the id when [새 대화] is pressed and opens it empty; the first message creates it on the server, in that thread and not in main | decided 2026-09-28 | Parallel work needs a visible, deliberate place of its own |
| (2) Its session | A session of a new kind, `THREAD`, keyed by `(email, space, thread)`: at most one active per thread (a new partial unique index), beside the main READ_ONLY one | expand-only (I12): a new kind and a nullable column leave the READ_ONLY index and the old jar alone | One session per conversation, and so one sandbox per conversation (qp0048) |
| (3) Where a message goes | In a conversation thread: its session. Anywhere else (main, a reply under a main question, notices): the main session, as before. `/clear`, `/config effort` and stop act on the conversation of the place they are sent from. The status line follows the open thread | decided 2026-09-28 | A reply under an answer in main continues the main conversation, as people use it today |
| (4) `/resume` | A THREAD session is continued in its thread, not moved; `/resume <hash>` says so | arbitrary | |

## 3. Alternatives

- **Every thread a conversation.** A reply under a main question would lose the main conversation's context, which is
  how people follow up today.
- **A slash command to open one.** A person should see where a conversation lives; a thread in the list is that place.
- **Several READ_ONLY sessions by loosening the index.** It needs a contraction migration while the old jar still reads
  the main session as unique (I12).

## 4. Consequences

- **More sandboxes per person.** Each open conversation thread's sandbox stops after 2 idle hours and is removed 7 days
  after stopping (qp0048). No per-person cap on running ones yet — revisit if a person's open threads crowd the box.
- **Rolling back** past this change leaves THREAD rows that an older jar cannot read as its enum. Before such a rollback,
  end them and fold them into READ_ONLY:
  `UPDATE chat_session SET ended_at = COALESCE(ended_at, now()), kind = 'READ_ONLY' WHERE kind = 'THREAD';`
- **Per-session state is per thread.** The quvi link passcode is entered per conversation thread, like the rest
  of a session.
