# qp0160. A person has no history page; their past conversations are the chat's list — Decision Record

> Partly superseded 2026-09-30 by [qp0176](qp0176-agent-traces-are-not-an-app-screen.md): §2 (3) and §4's "an admin can, in 발화 이력" — the admins' 발화 이력 is gone too, every `/history` address goes to the chat, and the traces are read on control-plane. The rest stands.
> Date: 2026-09-30
> Affects: `../spec/web_auth.md` (I9) · `../spec/console_chat.md` (I22a) · `../spec/ui_ux.md` · `server/src/console/frame.ts` · `server/src/controllers/history.controller.ts` · `web/src/home/More.tsx`

## 0. Summary / TL;DR

"내 이력" is removed from the rail and from 더보기. An ordinary user who opens the history landing or any 내 이력
address, their own included, is sent to the chat. The admins' 발화 이력 stays as it is: the tree, the feed, and every
person's sessions.

## 1. Context

- **내 이력 existed because the conversations happened in Google Chat.** The console had no conversation screen, so the
  history page was the only place to reread one.
- **Since Google Chat was removed, the conversations are in the console's chat.** Each conversation is a thread with its own session
  (ADR qp0072), listed in the chat's sidebar. So 내 이력 showed the same sessions a second time.
- **What only the history page showed** was each turn's tool calls and a project/period filter. It was judged that a
  person does not need them: the chat's sessions are the conversation (2026-09-30).

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The menu | No 내 이력 on the rail or in 더보기 | decided 2026-09-30 | One place for a person's conversations: the chat's list |
| (2) Old addresses | For a non-admin, `/history` and `/history/user/<anyone>` answer a redirect to `/webchat` | decided 2026-09-30 | Links to 내 이력 were shared, and should lead to where the conversations are rather than a refusal |
| (3) Admins | Unchanged: 발화 이력 in the admin group, the tree, the feed, the user list and every person's sessions | — | It is an operator's view across people, which the chat is not |

## 3. Alternatives

- **Move each turn's tool calls into the chat first.** It is not needed by the people who use the chat (decided
  2026-09-30), and the admins keep them in 발화 이력.
- **Keep 내 이력 for the filters.** The chat's list is where a person looks for a conversation. A filter belongs there
  if it is missed.

## 4. Consequences

- A person can no longer see their turns' tool calls. An admin can, in 발화 이력.
- `/history/session/<id>` still answers a person for their own session. Nothing links to it any more.
