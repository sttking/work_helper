# w3k9tz. The 배포, 이슈 배정 and PR 라우팅 screens retire into the conversation's work tools and shared skills — Decision Record

> Date: 2026-11-08
> Affects: `../spec/work_tools.md` (new) · `../spec/ui_ux.md` · `../spec/issue_tasks.md` · `../spec/pr_gateway.md` ·
> `../spec/permission_lists.md` · `../spec/web_auth.md` · `../spec/ui_glossary.md` ·
> `server/src/modules/work-tools/` (new) · `server/src/controllers/work-tools-mcp.controller.ts` (new) ·
> `server/src/modules/gateway/MergeBatchService.ts` (new) · `server/src/db/schema/work_tool_write.ts` (new) ·
> `server/drizzle/0113_work_tool_write.sql` · `server/src/controllers/{deploy-console,deploy-board,issue-assign,gateway-admin,gateway-queue}.controller.ts` (removed) ·
> `server/src/controllers/gateway-rules.controller.ts` (the two line switches) · `server/src/console/island-pages.ts` ·
> `web/src/{deploy,issues,gateway}/` (removed) · `web/src/shell/rail.ts` · `web/src/home/{More,Home}.tsx`
> Partly superseded 2026-11-10 by [ayrcmz](ayrcmz-line-management-lives-on-the-versions-screen-and-the-rubric-moves-to-shared-context.md): the line switches are not tool-only — they are also two admin posts drawn on the 버전 관리 screen, beside the routing tool, which stays. The rest stands.

## 0. Summary / TL;DR

Three console screens go: **배포** (`/deploy`, with the admin **고객사** board at `/admin/gateway/deploy`), **이슈 배정**
(`/admin/issues/assign`) and **PR 라우팅** (`/admin/gateway/queue`). What each did becomes a tool of one new MCP server
every conversation carries, **work** (`/mcp-relay/work`), and the order to use them in becomes three shared skills —
`deploy`, `issue-assign`, `pr-routing` — kept as data on 공용 컨텍스트 관리, not in this repository.

- **A read answers at once; every write waits for a card.** A write tool stores the call and puts a card in the
  conversation; it runs only when its speaker presses [실행], as the access-gateway tools' writes do (ADR 19p7dx). Every
  write, not only the ones hard to undo.
- **What a screen checked by hiding a button, the server checks.** Starting a delivery, recording the SI step and taking
  a request are a deploy-request recipient's; recording the final delivery is the customer's 담당 인원's; a customer's
  settings are an admin's. The routes these replace trusted the screen for several of them.
- **Every board-only action moves.** The routing board was also the only door to merge batches, backport waivers,
  direct-push backport candidates, failed automations and the line switches; each is a tool.
- **What ran is in the admin audit log**, under `work-tool:<name>`.

Decided 2026-11-08.

## 1. Context

- The direction was asked for (2026-11-08): "배포 페이지가 좀 없어졌으면 좋겠거든. 배포하는 기능 자체가 에이전트의 스킬이면
  되지 않을까", then the same for issue assignment and PR routing. Where the procedure lives was settled in the same
  conversation: shared context, not code — "공용 컨텍스트로 정의해 놓는 게 맞겠다".
- **The precedents point one way.** The 인프라 요청 screen became the conversation's card and status tool; the
  반출 screen became `ship_prepare` and the desktop app (v2k8nq); 배포정보 became a document. The team asks
  the conversation for its GitHub work already.
- **A skill alone is not enough.** A skill is instructions the model follows. Left to `gh`, a release tag would skip
  the acceptance and the merge-and-wait, an assignment would race the webhook's DM before its due
  date is written (issue_tasks I9), and nothing would ask whether the speaker is on the list. The rules and the records
  stay the server's; the skill is the order.
- **The screens hid buttons the routes did not refuse.** `POST /deploy/start`, `:id/si-done`, `:id/prod-done` and
  `line/record` answered anyone signed in; the screen drew them only for the right person.
- **The routing board was more than routing.** Of its nineteen actions, eleven had no other door (merge batches, the
  waiver, the direct-push candidates — which send no DM — the failure list, the line switches, forcing or
  undoing a confirmation, taking a cycle off routing).

## 2. Decision

| # | Decision | Value | Evidence | Basis |
|---|---|---|---|---|
| 1 | What goes | The four island rows, their rail, tab and 더보기 rows, their console routes, the two line-switch routes, the inbox links to them, the 배포 tab on the phone | decided 2026-11-08 | §1 |
| 2 | Where the work goes | One MCP server, `work`, answered by the app at `/mcp-relay/work`, carried by every conversation whose person is offered at least one of its tools | decided 2026-11-08 | Every signed-in person could open 배포; a setup pick would hide it from the people who used it |
| 3 | Who is offered what | Each tool's own permission, asked when the list is drawn, when the call arrives and when the card is pressed | decided 2026-11-08 | A person who leaves a list between the call and the press must not write |
| 4 | Writes | **Every** write posts a card and runs only on its speaker's press | decided 2026-11-08 | Asked, and chosen over "only the irreversible ones" |
| 5 | Permission of each write | The screen's display rule, now the server's: deploy-request recipient (start, SI, DEV, taking a request), the customer's 담당 인원 (final delivery), `RELEASE_TAG_CREATOR` (a tag), admin (customer settings, record amendments, config refresh, every routing tool), assigner list (issue assignment); requests and a dev-network record stay anyone's | decided 2026-11-08 | Asked, and chosen over "keep the routes' login-only rule" |
| 6 | The routing board's own actions | All become tools, calling the services the board called; merge-batch writes move out of the controller into a service | decided 2026-11-08 | Asked, and chosen over "keep the board" or "drop them" |
| 7 | How long a card can be pressed | 24 hours | the sibling's | ADR 19p7dx's number for the same kind of card |
| 8 | How long a write's row is kept | 30 days | the sibling's | ADR 19p7dx's number; the record is where the write landed and the audit log |
| 9 | Audit | A write that ran is one admin audit row, path `work-tool:<name>`, the arguments as its parameters | decided 2026-11-08 | The board's posts were audited by its interceptor; a write that moved here must not stop being |
| 10 | Old addresses | `/deploy`, `/deploy/<고객사>`, `/admin/gateway/deploy`, `/admin/issues/assign/**`, `/admin/gateway/queue` answer 404; no redirect | arbitrary | As for `/infra` and 배포정보: gone, not moved |
| 11 | Links in cards | The deploy cards' "배포 현황·이력" lines and the inbox's 배포 and PR 라우팅 links are dropped; an old assignment card's [선택] answers with how to ask the conversation | — | They pointed at a page that no longer answers |
| 12 | 홈's 배포 tile | Stays as a number with no link | — | The count is still true; the page it opened is gone |
| 13 | The procedures | Three shared skills, `deploy`, `issue-assign`, `pr-routing`, kept on 공용 컨텍스트 관리 | decided 2026-11-08 | "공용 컨텍스트로 정의해 놓는 게 맞겠다" — a procedure changes without a deploy |
| 14 | What stays | The CTO's reviewer designation card, the deploy and tag chat cards, every notice, the `/my-issues` read, home's 내가 맡긴 이슈 | — | Not screens |

## 3. Alternatives

- **Skills only, with `gh` and the existing chat cards.** The rules in §1 would be the model's to keep; an assignment
  would race its own DM. Rejected.
- **Cards only for the irreversible writes** (a tag, a merge). Fewer presses for batch work. Not chosen: every write
  waits.
- **Keep the routing board as an operations screen and move only the assignment.** Not chosen: the board goes whole.
- **Attach the server only when a setup picks it**, as the access-gateway tools are. The people who used 배포 would
  lose it in every conversation they did not set up.
- **A redirect from the old addresses to a new conversation.** Not asked for.

## 4. Consequences

- There is no table to glance at. "Where is everything stuck" is a question to the conversation (`routing_board`,
  `deploy_status`), answered from the same model the board was drawn from.
- A drag on the board is now a call and a press. Reordering a merge batch of five PRs is five cards.
- The phone's tab bar has three tabs.
- The admin audit screen shows `work-tool:*` paths beside the old `/admin/gateway/**` ones.
- The `deploy`, `customers`, `queue` and `assign` glyphs stay in the generated icon set, unused.
- The per-person 배포 view scope (`내 담당`·`전체`) is still read by 홈's tile and can no longer be changed.
- A notice that names the screen in prose (the gateway's DMs, `pr_gateway.md`'s board contracts) is the next pass; this
  change drops the links, not every sentence.
