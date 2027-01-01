# v6kq2p. The chat is three panes: the list by what waits, the answer apart from the work, what the turn carries in the composer — Decision Record

> ⚠️ **Partially superseded by ADR [xa2w3b](xa2w3b-the-chat-lays-out-by-the-room-it-has-not-the-windows-width.md)** (2026-11-09) — §0 (7) and §2 (11)'s 1280px: the panel stands beside the conversation where the room allows (the list, 340px and 420px), not from a 1280px window. The three screens, the cover and the phone's third screen stand.

> Date: 2026-10-18
> Affects: `../spec/console_chat.md` (I33, I38, I40, I42, I49, I51, I52, §4 the composer's box, §5 the screen) · `../spec/ui_glossary.md` · `server/src/modules/webchat/{ListOrder,WebChatService,PrStatusService}.ts` · `server/src/controllers/web-chat.controller.ts` · `server/src/common/GithubPrService.ts` · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/dto/chat/MarkdownView.ts` · `contracts/src/chat.ts` · `contracts/fixtures/thread-order.json` · `web/src/chat/*`
> Supersedes: [g7c2qx](g7c2qx-the-chat-list-groups-threads-by-the-work-they-are.md) §2 (1)'s repository shelves; [rtm6wf](rtm6wf-what-waits-on-the-person-stands-at-the-top-of-the-chat-list.md)'s top as one block on no shelf; [r4wq8n](r4wq8n-a-conversation-stands-on-its-setups-repositories-and-claude-only-names-its-issue.md)'s "stands on the shelves of its setup's repositories" (its repositories are its row's label instead); [qxqxj4](qxqxj4-the-status-line-shows-background-work-by-kind.md)'s line under the composer (the background work is a chip in the composer now)
> Partly superseded 2026-10-20 by [vdpswm](vdpswm-deleting-a-conversation-is-at-hand-a-trash-icon-and-a-phone-row-slides.md): §2 (4)'s 삭제 in the conversation head's ⋯ menu — it is a 휴지통 beside ⋯, one on a hovered row, and a [삭제] behind a phone's row slid left; ⋯ keeps 이름 바꾸기·정보 and 대화 설정.
> Partly superseded 2026-11-08 by [gqbx5q](gqbx5q-the-composers-setup-is-one-button-of-icon-chips.md): §2 (9)'s setup chips, named one by one — a conversation with a setup shows them as one button of icon chips, each section's value only; the effort, the background work and the ring stand.

## 0. Summary / TL;DR

The chat screen is laid out the way agent chat products of 2026 lay out the same job — several conversations working
at once, on repositories, through tools, stopping to ask:

1. **The list stands in three sections by what a row asks of the person**: 나를 기다림 (a question, an answer not
   read), 작업 중 (an agent working), 지난 대화 (the rest). A group stands whole in the section of its most urgent row.
   A thread's repositories no longer place it — they are a **label on its row** and a **filter over the list**.
2. **The answer stands apart from the work.** A turn's steps are one line in its answer (what runs now while it works;
   the calls, the files changed and the failures once it ended); the whole — the turn's **to-do list** and every step —
   is the **작업 기록** panel. What the conversation left — PRs, files, places — is the **결과물** panel.
3. **A PR the conversation names is a card** with the PR's state and its **CI** (passing, failing with the failing
   checks named and linked, running), read from GitHub as the person, kept 30 s, read again every 30 s only while CI runs.
4. **What the next turn carries is chips inside the composer** (저장소 · quvi · MCP · 메모리·스킬, a context ring), each
   opening the setup at its own part; the line under the composer goes.
5. **A question that waits stands over the composer**, not up in the conversation; answered, it is back in its place.
6. **The conversation's head** carries its repositories, its outside places and whether an agent works there; 이름
   바꾸기·정보, 대화 설정 and 삭제 are in its ⋯ menu.
7. **Three widths**: from 1280px the panel stands beside the conversation (open unless the person closed it, kept in the
   browser); from 900px it covers the messages on demand (the question and the composer stay); below, it is a screen of
   its own after the list and the conversation.
8. The word for a repository on these screens is **저장소** — 리포 and 레포 go.

## 1. Context

- The chat was "a little awkward" (2026-10-18): the same thing was called 리포 (status line, setup), 레포 (the list's
  shelves) and 저장소 (the thread info sheet); the status line under the composer laid seven items out in English and
  abbreviations (`effort high`, `context`, `창구 1`, `r1`, `스킬 0`) and wrapped to three lines on a phone; a turn's
  tool lines came before its answer, so the answer was pushed down; the head held the title and a bare 삭제; the
  list's head had three links of one weight; a waiting question scrolled away with the conversation.
- The layout is drawn from how current agent chat products solve the same problems (decided 2026-10-18): Cursor's Agents Window groups by status into "Needs Attention"; GitHub Copilot's sessions view shows each
  session's status and elapsed time; a request against Claude Code on the web asks for the repository on each session,
  where it exists only as a filter; VS Code's Agents window keeps Changes and Files panels beside the chat; Devin keeps
  every command, edit and browser action in one Progress tab; Codex picks the environment where a task is sent and shows
  a diff with "Create Pull Request"; Luke Wroblewski's two-pane layout folds the process into a summary and keeps the
  results apart; the approval-gate pattern shows the proposed action where the person acts.
- The PR card's contents (decided 2026-10-18): the PR's state and its CI matter; line counts, file counts and commit
  counts do not. A read of one PR's state and checks costs ~0.5–0.8 s from the box (measured 2026-10-18, `gh api`, REST
  and GraphQL), so the card must not wait on it; q-play handles no CI events from GitHub's webhook (`check_suite`,
  `workflow_run`), so CI freshness comes from reading again — every 30 s while CI runs (decided 2026-10-18).
- The to-do list claude keeps with TodoWrite never reached the screen; it is the clearest "where is it now" a long turn
  has (decided 2026-10-18 to carry it).
- The right panel on a wide screen: open from the start (decided 2026-10-18).

## 2. Decision

(1) **The list's sections** (spec I49). A row's section is what it asks of the person now: asking or an unread answer —
  or the open thread the screen keeps where it stood — **나를 기다림**; running or background work **작업 중**; else
  **지난 대화**. Asking outranks running, running outranks unread (spec I46's order). A group stands whole in the most
  urgent section any of its rows is in; in a section, groups and loose rows by their newest, in a group rows by theirs,
  ties by name — the server's order and the screen's, held to `contracts/fixtures/thread-order.json` as before. Heads
  are drawn only when something waits or runs; 나를 기다림 and 작업 중 count their rows.

(2) **A thread's repositories are its label and the list's filter.** A row shows up to two repository names before its
  preview; a group's head shows its repositories. Over the list, a chip per repository the person's threads are about
  (newest first) and 저장소 없이 narrow the list — the read takes `repo` (`-` for none) and every page offers every
  repository, so a filter does not take the choices away; the open thread stays open whatever its repositories.

(3) **The list's head** has one button, ＋ 새 대화; 그룹 만들기 and 여러 개 고르기 are in its ⋯ menu.

(4) **The conversation's head** (spec I33) carries the conversation's repositories, its outside places (preview, PR,
  issue) and 작업 중 while an agent works there, under the title; 결과물 opens the panel (with how many results); ⋯
  holds 이름 바꾸기·정보, 대화 설정 and 삭제 (spec I38: deleting is no longer a bare word at the head).

(5) **An answer's steps are one line** (spec I51): while the turn works, the call that runs now; once it ended,
  "도구 N번 · 파일 K개 고침 · M번 실패". Pressing it opens the 작업 기록 panel on that answer.

(6) **The right panel** (spec I51): **작업 기록** — the turn's to-do list as claude last wrote it (a turn that wrote none
  shows the last one written before it) and every step, the latest turn unless an answer's line pointed at another;
  **결과물** — every PR the conversation names, once each (the head's places and the answers alike), as PR cards; the
  files its turns wrote; the other places it points at.

(7) **The to-do list reaches the screen.** The stream parser reads a TodoWrite call's items (its words — the active form
  of the running one — and its state); the turn's message carries the last list (`MarkdownView.todos`). The history
  (`workflow.tool_calls`) keeps none of it, as with a call's input and output (ADR qp0169).

(8) **The PR card** (spec I52) — in an answer (up to three per answer, arbitrary) and in 결과물: it stands at once with
  what its address says; the state (열림 · 초안 · 머지됨 · 닫힘) and the CI fill in from `GET /webchat/pr-status`, one
  GraphQL read of the PR and its head commit's checks, **as the person** (a PR they cannot see is "PR 을 찾지 못했어요").
  A failure anywhere fails the whole, naming each failing check with a link to its run; checks not completed run. The
  server keeps one read 30 s per person × PR; the card reads again every 30 s while CI runs and the tab is shown, and
  stops once CI settles.

(9) **The composer carries what the next turn carries** (spec I40): chips in its tool row — 저장소, quvi, MCP (when any),
  메모리 · 스킬 for a conversation with a setup (대화 설정 · 전부 실림 for one without) — each opening the setup at its
  own part only (the whole, with presets, is the head's ⋯ 대화 설정); the effort only when it is not the default; the
  background work while any runs; a ring for how full the context window is (pressing it asks `/context`). Amber where
  something waits (a quvi link without an account id or password, a server that did not connect).

(10) **The waiting question stands over the composer** (spec I42): while the conversation is `asking`, the card of its
  latest question stands between the messages and the composer; in the conversation the question keeps its words and a
  pointer down to it. Answered, the card is back in its place.

(11) **Three widths** (§5 the screen): ≥ 1280px the panel is a third column, open unless the person closed it (kept in
  this browser); 900–1279px it covers the messages from the right when opened and closes on a press outside — the
  question and the composer stay usable under it; < 900px it is the third screen (list → conversation → 작업 기록), and
  the phone's back goes back one screen. One breakpoint more than before (1280); the layout is CSS, and the script only
  opens and closes.

(12) **저장소** is the word for a repository on the chat's screens (the list, the head, the chips, the setup, the trigger
  summary); 리포 and 레포 are not used (ui_glossary).

## 3. Alternatives

- **Keep the repository shelves and only rename them.** The first proposal: it fixed the words and the status line but
  kept "where is it" answered by repository. Not taken: what a person comes back to the list for is what waits on them
  and what is still working; the repository is the second question, which a label and a filter answer.
- **Fold the dashboard of a turn into the answer (steps expanded under it).** Not taken: the steps pushed the answer
  down; the panel keeps them a press away without the answer moving.
- **PR card with line counts, files and commits.** Not taken (decided 2026-10-18): those numbers are not what a person
  acts on; CI failing is.
- **Receive CI from GitHub's events (check_suite, workflow_run).** Fresher and no re-reads, but it needs the GitHub App's
  subscription and permissions changed by its owner; re-reading every 30 s while CI runs needs nothing outside q-play.
- **Read the PR state when the answer is stored, not when it is shown.** Not taken: CI moves after the answer; a card
  that shows the state at storing time is wrong within minutes.
- **The composer's chips open small pickers of their own.** Not taken: the setup's own part, alone, is the same picker
  without a second copy of its rules.

## 4. Consequences

- The list's sections change as rows change state (a turn starting moves its row to 작업 중, its answer moves it to 나를
  기다림), more often than shelves moved; the rule that the open thread stays where it stood until another opens (from
  rtm6wf) keeps the row under the person's click.
- A thread's repositories are still read the same way (the setup's, the key's — r4wq8n, a group's repositories);
  only where they show changed.
- `/webchat/pr-status` reads GitHub as the person, at most once per 30 s per person × PR; a screen left open with a
  running CI costs one read per 30 s per card, and none once CI settles or the tab is hidden.
- A turn's message carries one more field (`todos`); an older screen ignores it.
- Spec I40's line under the composer, I49's shelves, I33's head and I38's 삭제 at the head are rewritten; I51 (the
  panel) and I52 (the PR card) are new.
- Two breakpoints (899, 1280) to check when the chat's layout changes.
