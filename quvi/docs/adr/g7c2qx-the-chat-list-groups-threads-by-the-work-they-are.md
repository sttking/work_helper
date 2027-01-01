# g7c2qx. The chat list groups threads by the work they are: repository shelves, issue groups, claude places a conversation — Decision Record

> Partly superseded 2026-10-18 by [v6kq2p](v6kq2p-the-chat-is-three-panes-what-waits-first-the-work-beside-the-answer.md): §2 (1)'s repository shelves — the list stands in three sections by what a row asks of the person (나를 기다림 · 작업 중 · 지난 대화), and a thread's repositories are its row's label and the list's filter. Groups, their heads, folding and archiving stand.

> ⚠️ **Partially superseded by ADR [r4wq8n](r4wq8n-a-conversation-stands-on-its-setups-repositories-and-claude-only-names-its-issue.md)** (2026-10-13) — §2 (4) and the repository half of (6): a conversation stands on the repositories its setup picked, and claude names only its issue or PR; §2 (8)'s merge suggestion is removed, and §3's dropped "setup's repositories" is adopted. The shelves and groups, key threads (3), when claude is asked (5), who wins (7), 닫힘, folding and archiving, the numbers but claude's reason, and the order stand.

> ⚠️ **Partially superseded by ADR [rtm6wf](rtm6wf-what-waits-on-the-person-stands-at-the-top-of-the-chat-list.md)** (2026-10-13) — §2 (1) and (14): a group or loose thread holding a thread with a spinner or a blue dot stands at the list's top, before the shelves, once; the open thread stays there until another opens. The shelves, groups and paging stand for the rest.

> ⚠️ **Partially superseded** (2026-10-13) — §2 (1): a group across repositories stands whole, once, on the shelf of its newest thread, its head naming the others; §3's dropped "a home repository per group" is adopted with that rule.

> Partly superseded 2026-10-14: §2 (1)'s shelf per repository — a shelf is the set of repositories a thread is about, and a thread stands on one; (14)'s thread on two shelves is gone with it. The rest stands.

> Date: 2026-10-08
> Affects: `../spec/console_chat.md` (I7, I49, §5 thread list, groups, realtime) · `server/src/modules/webchat/{WebChatGroupService,ThreadPlacing,ListOrder,WebChatService,WebChatTitleService,ThreadActivityService}.ts` · `server/src/db/schema/web_chat_group.ts` · `server/drizzle/0059_chat_groups.sql` · `server/src/controllers/{web-chat,github-webhook}.controller.ts` · `web/src/chat/{App.tsx,GroupedList.tsx,groups.ts,threads.ts,api.ts,realtime.ts,chat.css}` · `contracts/{src/threadGroups.ts,fixtures/thread-order.json}`

## 0. Summary / TL;DR

The thread list stands in **shelves** (one per repository a thread is about; none = 「레포 없음」) and, in a shelf,
**groups** (usually one issue's work). A key thread (issue, PR, review) is placed by its key with no claude. A
conversation is placed by **claude reading it** — in the call that titles it, and while it has no group, again after
each turn the person spoke in — and only as far as its answer can be believed. A thread about two repositories stands on
both shelves. The person makes, renames, dissolves and merges groups and moves threads (drag on a PC, [선택] → [그룹으로]
on a phone); what they placed, nothing else moves. claude only **suggests** merging two groups. Folding and archiving a
group are kept in the browser.

## 1. Context

- With a conversation per piece of work (ADR qp0161) the list grew long and flat; the same work's issue thread, PR
  thread and conversations stood apart, ordered only by activity (2026-10-08: "채팅 자동 그룹핑").
- Grouping by repository and by issue were compared; repository shelves with issue groups in them and claude's merge
  suggestion for work across repositories were kept, and the first draft was corrected: **the repositories picked in
  a conversation's setup are not the signal** — what the conversation is about is, and claude tells that from the
  conversation (2026-10-08: "레포를 고르는건 중요한게 아니잖아 … 클로드가 파악하는거지").

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Layout | Shelf (repository) → group → row; a group across repositories shows on each of its shelves, its head saying where else (`+homepage`) | decided 2026-10-08 | Found from any repository; no "home repository" to settle |
| (2) A thread on two shelves | It shows on every shelf it is about | decided 2026-10-08 ("고른 레포 모두") | — |
| (3) Key threads | Issue key → its issue; PR thread → its workspace's linked issues; review thread → its PR's workspace's. No claude | — | The key says it; costs nothing |
| (4) Conversations | claude, from the conversation's words — not the setup's repositories | decided 2026-10-08 | See §1 |
| (5) When claude places | In the title's call (no second call); while the conversation has no group, again at the end of each turn in which the person spoke after the last classification; never once grouped | decided 2026-10-08 ("제목 때 + 미분류면 다음 turn") | Each classification is a claude call on the same account limit as the work |
| (6) Believing claude | An issue only if the person already groups it or the conversation wrote it (`owner/repo#N`, a GitHub address, `repo#N` in the organization, or `#N` for a repository the answer or the text names); repositories only in the organization. Else unplaced | — | Unplaced is better than misplaced |
| (7) Who wins | The person over a rule and claude, for good; a dissolved issue group is a tombstone, so neither makes it again | — | A move that undoes itself is worse than no grouping |
| (8) Merging | claude leaves a suggestion (with its reason) when a conversation names issues of two groups; the person answers [합치기] / [따로 두기]. The person can also merge by dragging a head onto another | decided 2026-10-08 | Work across repositories is a judgement |
| (9) 닫힘 | A group whose every issue is closed shows 닫힘, from the issues webhook (closed / reopened); its first name takes the issue's title, read once from GitHub | — | No polling |
| (10) Fold / archive | The person's, per group, in this browser (`localStorage`); a closed group can fold or archive itself by a rule the person turns on; an archived group comes back on new activity | decided 2026-10-08 ("이 브라우저만"; "접을지 보관할지는 사용자 선택, 표시는 해줘야") | — |
| (11) Moving on a phone | [선택] → [그룹으로…] (new group, a group, out of any); dragging is a PC's | decided 2026-10-08 ("선택 후 [그룹으로]") | A touch drag fights the scroll |
| (12) Empty groups | A group no thread stands in goes (a tombstone stays) | arbitrary (2026-10-08) | — |
| (13) Numbers | Group name ≤ 40 characters; a later classification reads the latest 6 messages, each cut at 600; claude's reason ≤ 80 characters; 90 s timeout | arbitrary | The title's own excerpt is the first 4 messages at 600 |
| (14) Order and paging | Shelves by their newest row, in a shelf groups and loose rows by theirs, in a group rows by theirs; ties by name. The cursor is that position (`[shelfAt, shelf, unitAt, unit, lastAt, id]`); a row on two shelves is two places, and a page holds it once | — | A group does not scatter across pages; with nothing placed the order is pj6dmj's |

## 3. Alternatives

- **Repository only.** Most conversations would fall on one shelf (q-play), so grouping would say little; and the setup's
  repositories are often a reused preset.
- **Issue only, no shelves.** Clean for work across repositories, but the repository level was to be kept.
- **A home repository per group.** Needs a rule for which repository is home, and hides the group from the other.
- **claude groups freely, re-clustering the list.** Unstable names and groups that move under the person; and a call per
  read. A closed choice per conversation, kept once made, does neither.
- **Placing a conversation by every issue number it mentions, with no claude.** A mention is not the work; it would group
  a conversation by the first number it quoted.
- **One copy of the order in `contracts/`.** The server reads `@contracts` for types only — there is no runtime path to
  it — so the order is code on both sides, held to one fixture (`contracts/fixtures/thread-order.json`).

## 4. Consequences

- A conversation's first turn carries the classification in the title's prompt; a conversation that stays unplaced costs
  one extra call per turn the person speaks in, until it is placed.
- What claude leaves unplaced stays on 「레포 없음」 until the person moves it.
- Folding and archiving do not follow the person to another browser.
- A merge a person accepts cannot be undone except by dissolving and grouping again.
