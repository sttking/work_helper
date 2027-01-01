# r4wq8n. A conversation stands on its setup's repositories; claude only names its issue or PR, and suggests no merge — Decision Record

> Partly superseded 2026-10-18 by [v6kq2p](v6kq2p-the-chat-is-three-panes-what-waits-first-the-work-beside-the-answer.md): a conversation's setup repositories no longer place it on shelves — they are its row's label and the list's filter. Claude naming only its issue stands.

> Date: 2026-10-13
> Affects: `../spec/console_chat.md` (I49, §5 thread list, groups) · `server/src/modules/webchat/{WebChatGroupService,ThreadPlacing,WebChatService}.ts` · `server/src/db/repositories/{ChatSessionRepository,WebChatGroupRepository}.ts` · `server/src/db/schema/web_chat_group.ts` · `server/drizzle/0060_drop_chat_group_suggestion.sql` · `server/src/controllers/web-chat.controller.ts` · `contracts/src/threadGroups.ts` · `web/src/chat/{App.tsx,GroupedList.tsx,threads.ts,api.ts,chat.css}`
> Supersedes: [g7c2qx](g7c2qx-the-chat-list-groups-threads-by-the-work-they-are.md) §2 (4) and the repository half of (6) — a conversation's shelves are no longer claude's; §2 (8)'s merge suggestion; §3's dropped alternative "the setup's repositories", which this adopts

## 0. Summary / TL;DR

A conversation stands on the shelves of the repositories its setup picked — read from its latest session as the list is
read, so a changed setup moves it, and a conversation with no setup stands on 「레포 없음」. claude no longer says which
repositories a conversation is about: in the same calls as before, it names only the issue or PR the conversation is the
work of, and that puts it in a group. claude suggests no merges; merging two groups is the person's drag alone, and the
suggestions' table is dropped.

## 1. Context

- g7c2qx had claude read a conversation for its repositories as well as its issue, turning down the setup's
  repositories as "often a reused preset", and again after each turn while the conversation had no group. A conversation
  could change shelves between turns, which moved it — and its group — around the list.
- A conversation's repositories are picked when it starts — by the person, or by the trigger or pipeline that starts an
  automatic one — and claude's reading can at best agree with them. 2026-10-13, in chat: "레포는 그냥 선택된 repo 기준으로
  분류하면 되는 거 아냐? 심지어 자동으로 실행되는 대화들도 repo 분류가 있잖아", and "claude는 관련된 issue / pr 번호 정도
  구분하면 될듯? 그룹합치기 제안도 굳이?".

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) A conversation's shelves | The repositories its latest session's setup picked, read at each list read; none (or no setup) = 「레포 없음」. Its group does not add a shelf | decided 2026-10-13 | The repositories are already picked; a guess can only match them or be wrong |
| (2) What claude says | Only the issue or PR the conversation is the work of, `owner/repo#N`, in the title's call and after a turn while it has no group, as before | decided 2026-10-13 | — |
| (3) Believing it | As g7c2qx (6) for the issue, with `#N` alone taken for a repository the setup picked or the text names | — | The setup takes the place of the repositories claude used to name |
| (4) A PR | A PR q-play has a workspace for stands for the first issue it resolves (none linked: no group); any other number is taken as the issue it names | — | Its PR thread is grouped by the same linked issues (g7c2qx (3)), so the two meet |
| (5) Merge suggestions | None. The person merges by dragging a group's head onto another, as before; the suggestions' table and its answer call are removed | decided 2026-10-13 | — |

## 3. Alternatives

- **Keep claude's repositories as a fallback for a conversation with no setup.** Those are conversations from before
  setups (ADR qp0162); they stand on 「레포 없음」 until the person moves them into a group, as an unplaced one did.
- **Keep the suggestions' table, unused.** A table nothing reads or writes; dropped in the same change.

## 4. Consequences

- A conversation claude had put on a shelf by its reading now stands on its setup's shelves; one from before setups moves
  to 「레포 없음」. Its group, if it has one, stays.
- Changing a conversation's repositories moves it at the next list read.
- A conversation with no group still costs a claude call per turn the person speaks in, until it is grouped.
- Pending merge suggestions are dropped with their table.
