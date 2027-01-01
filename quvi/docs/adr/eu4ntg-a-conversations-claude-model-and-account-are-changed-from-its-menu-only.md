# eu4ntg. A conversation's Claude model and account are changed from its menu only — Decision Record

> Date: 2026-12-06
> Affects: `../spec/console_chat.md` (I27) · `web/src/chat/ThreadInfo.tsx`

## 0. Summary / TL;DR

An admin changes one conversation's Claude model and account from the conversation menu (⋯) → "Claude model · account"
only. The info window the list's pencil opens ("Rename · info") no longer carries the section.

## 1. Context

- ADR [n4t7xk](n4t7xk-an-admin-changes-one-conversations-claude-model-and-account-from-its-info-window.md) put the
  section in the pencil's info window (decision 1), and a day later added the conversation menu's entry opening the same
  section on a sheet of its own (decision 7), because nobody opens "Rename · info" to change a model.
- The section stayed in both places. The per-conversation setting was meant to live inside the conversation, from its
  own menu; the sidebar's pencil still offering the model and the account contradicted that (raised 2026-12-06).

## 2. Decision

| # | Decision | Basis |
|---|---|---|
| 1 | The pencil's info window shows the conversation's name and what it is, and no Claude model or account section | decided 2026-12-06: the setting belongs to the conversation, from its own menu |
| 2 | The conversation menu's "Claude model · account" sheet is the one place, unchanged — admin only, the same calls | ADR n4t7xk decisions 2–7 |

## 3. Alternatives

- **Keep both.** Two doors to one setting, one of them in the sidebar where the per-conversation setting was not meant
  to be. Not taken.

## 4. Consequences

- An admin who opened the pencil to change a model finds it in the conversation's menu (⋯).
- `GET /webchat/thread-info` still hands an admin `claude`; the menu's sheet reads it.
