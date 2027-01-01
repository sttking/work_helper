# n4t7xk. An admin changes one conversation's Claude model and account from its info window — Decision Record

⚠️ **Partly superseded by ADR [eu4ntg](eu4ntg-a-conversations-claude-model-and-account-are-changed-from-its-menu-only.md)** (2026-12-06) — the section is no longer in the pencil's info window (decision 1); the conversation menu's sheet (decision 7) is its only place. The rest stands.

> Date: 2026-12-03
> Affects: `../spec/console_chat.md` (I27) · `server/src/controllers/web-chat.controller.ts` · `web/src/chat/ThreadInfo.tsx` · `web/src/chat/api.ts`

## 0. Summary / TL;DR

The conversation menu (⋯) gives an admin an entry, and the pencil's info window a section, to change that conversation's
Claude model and its account. It makes the calls the account management page already makes — `session-model` and `reassign` — naming the
conversation by its whole session id, which the thread's info now hands an admin. Only an admin sees or can call it; the
section is there for every kind of thread that has a session. The two ids stay two ids.

Decided 2026-12-03, in conversation ("대화 화면에서 모델 혹은 계정 교체할 수 있게 해주기, id 통일하기 중에 뭐로 할까";
for admins only, model and account both).

## 1. Context

- A person wanting one conversation on another model had to find it on the account management page. That page names a
  conversation by its session id (a UUID), and the conversation screen shows its thread key (`conv-…`) in the address and
  the session's first eight characters in the info window. Matching the two by hand took a lookup in the database.
- The change itself already existed: `session-model` sets one conversation's model — kept to the models its account
  allows — and `reassign` moves a conversation to another account, asking the sandbox first and refusing while a turn runs
  (`claude_agent_harness.md` I18, `conversation_model.md` I17a). Both are admin-only.
- The two ids are not one thing: a thread key is a screen's conversation, and a thread can have several sessions over
  time (a conversation ended and started again keeps its key and gets a new session id). The session id is what the
  database, the logs, the audit record and the account management page key on.

## 2. Decision

| # | Decision | Basis |
|---|---|---|
| 1 | The info window gets a "Claude model · account" section for an admin: the models the account allows (read when the section opens), the accounts with why one is not free (at its limit, signed out, paused), and a button for each | the change is wanted where the conversation is |
| 2 | It calls `session-model` and `reassign` of the account management page, and shows the words they answer — a turn running, a model not allowed — as they are | one implementation, one audit record (`AdminAuditInterceptor`), one set of refusals |
| 3 | `GET /webchat/thread-info` adds `claude` — the whole session id, the slot and model now, the accounts and their state — only when the caller is an admin | the whole session id is how the calls name a conversation, and others have no use for it |
| 4 | Admin only | the move spends another account's weekly window, and a shared account is not for anyone to pick |
| 5 | The model list is not part of `thread-info` | it is read by a claude process on the account, which takes seconds; the section asks for it when it opens |
| 6 | The two ids are not merged | one thread key can have several sessions, and everything stored keys on the session id |
| 7 | The conversation menu (⋯) has a "Claude model · account" entry for an admin, opening the same section on a sheet of its own | decided 2026-12-03, a day after the first version: the section sat only in the info window, which the menu names "Rename · info", and nobody opens that to change a model; the menu is in the conversation's head, one press away |

## 3. Alternatives

- **One id for both.** It would have to be the session id or a new column on the session, and a thread's older sessions
  would lose their meaning as "the conversation the key points at". The records and logs that carry the session id would
  all change. The section removes the need to look one up.
- **The thread key shown on the account management page's list.** It still helps an admin working from that page, and is
  small; it was left out of this change.
- **The person who owns the conversation changing its model.** A model is a smaller matter than an account, but it was
  decided to keep both to admins for now; widening it is a later decision.

## 4. Consequences

- An admin sees the section in the info window of their own conversation. A thread with no session yet has none.
- A move is refused with the page's own words while a turn runs. A forced move is not offered here; it stays on the
  account management page.
- The model list is read when the section opens, so a slow account shows "reading the model list…" for a few seconds.
