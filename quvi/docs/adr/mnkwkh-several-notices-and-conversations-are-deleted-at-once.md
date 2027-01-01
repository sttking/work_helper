# mnkwkh. Several notices and conversations are deleted at once — Decision Record

> Date: 2026-10-01
> Affects: `../spec/console_push.md` (I27, §5 delete several) · `../spec/console_chat.md` (I38, §5 several threads' deletion) · `server/src/controllers/{notifications,web-chat}.controller.ts` · `server/src/modules/console/ConsoleNoticeService.ts` · `server/src/modules/webchat/WebChatService.ts` · `server/src/db/repositories/ConsoleNoticeRepository.ts` · `web/src/islands/notifications.tsx` · `web/src/chat/{App.tsx,api.ts,chat.css}`

## 0. Summary / TL;DR

The 알림 list and the chat's conversation list can delete several rows at once (#935): [선택] puts a box on each row,
[전체 선택] picks every row the screen holds, and [삭제] asks once before deleting. Each row is deleted exactly as its
own [삭제] deletes it. There is no cap on how many.

## 1. Context

- Notices and conversations could be deleted only one at a time — one press per notice (I27), one header [삭제] per
  conversation (I38). Both lists pile up (ADR qp0161 makes one conversation per piece of work), and clearing them was a
  press per row.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where | The 알림 list (issue notices and the bot's notices) and the chat's conversation list. 처리할 것 cards are not included | decided 2026-10-01 | #935 |
| (2) How | Pick with a box per row, plus [전체 선택] | decided 2026-10-01 | — |
| (3) What [전체 선택] picks | The rows the screen holds: the 알림 list's up to 50 + 50, the conversations the list has read so far (ADR pj6dmj pages it) | — | What the person sees is what they are deleting; a page not read yet is not deleted unseen |
| (4) Asking | Both lists ask once before deleting several ("알림 N건을 지울까요?" · "대화 N개를 지울까요?" with the single delete's warning) — unlike one notice, which is deleted without asking (I27) | decided 2026-10-01 | A mistaken press loses many at once |
| (5) Cap | None | decided 2026-10-01 | — |
| (6) Conversations, one after another | Each conversation goes through the single delete's steps (stop its turn, mark its record, end its session and sandbox) in order; one that fails does not stop the rest, and stays picked | — | The same steps as one delete, so a bulk delete ends each conversation as fully as one press does |
| (7) A blank entry | Skipped, not read as 이전 대화 (main) the way a single delete reads it | — | A stray empty entry must not delete 이전 대화 |

## 3. Alternatives

- **[전체 삭제] that deletes everything on the server, read or not.** It deletes conversations and notices the person has
  not seen on the screen, behind the list's paging; dropped for (3).
- **The screen calling the single delete once per row.** One request per row and a partial result the screen has to
  assemble; a single request returns what was deleted and what failed.
- **Conversations deleted in parallel.** Each ends a sandbox (container and volume); in order keeps the load to one at a
  time, at the cost of a longer wait for many.

## 4. Consequences

- With no cap, deleting many conversations waits for each sandbox to go in turn; the button reads "지우는 중…" meanwhile.
- [전체 선택] on the 알림 list reaches only the shown 50 + 50; after deleting them the next ones come up and can be
  picked again.
