# jhel78. 이달의 PR is removed — Decision Record

> Date: 2026-12-04
> Relation: partly supersedes [qp0161](qp0161-the-chat-is-conversations-notices-go-to-the-notifications-screen.md) (the link beside an inbox card's buttons)
> Affects: `../spec/pr_of_month.md` (deleted) · `../spec/permission_lists.md` (the scopes, I3, I7, the rows kept) · `../spec/triggered_conversations.md` (pipeline step, I8, I19a, §5) · `../spec/console_chat.md` (I43, I49) · `../spec/claude_agent_harness.md` (the one-shot shape, I15, I16, §4) · `../spec/app_prompt.md` · `../spec/pr_gateway.md` (I10a, I50) · `../spec/async_jobs.md` · `../spec/ui_ux.md` (I10a, 더보기) · `../spec/ui_glossary.md` · `server/drizzle/0175_pom_cards_passed.sql` · `server/src/db/schema/{pr_of_month,permission_member}.ts` · `server/src/modules/gateway/` (the 이달의 PR services, `GatewayMergeService`, `GatewayCheckoutService`) · `server/src/controllers/{home,pr-of-month,pr-of-month-judge-mcp}.controller.ts` · `server/src/modules/webchat/{InboxCard,NoticeConversationService}.ts` · `server/src/modules/console/InboxService.ts` · `prompts/gateway.pr-of-month.user.md` · `server/resources/pr-of-month/` · `web/src/{home,profmonth,notifications,permissions}`

## 0. Summary / TL;DR

이달의 PR — the CTO's monthly ranking of quvi PRs, its screen, its section on 홈, the 1단계 심사 that recommended
candidates after each merge, the 후보 카드, the winner's gift and its keepers — is removed from q-play. Its tables and
their rows stay where they are; nothing reads or writes them. A 후보 카드 or 선물 카드 still asking when this ships is
settled as passed.

## 1. Context

- The software factory (2026-12-04) moves people from writing pull requests to writing issues: agents write the pull requests, review them
  and merge them. A programme that rewards a person's pull request for the month rewards work people no longer do.
- Decided 2026-12-04: "이 기능이 고도화됨에 따라 사람의 역할이 바뀌어서, '이달의 PR'기능을 제거하려고".
- The 1단계 심사 had stopped reading GitHub since it moved into the CTO's PR conversation (issue #1547); that defect
  goes with it.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The feature | Removed whole — the screen and its 더보기 row, 홈's section, the 1단계 심사 after a merge and its tools, the 후보 카드 and its notice kind, the winner's gift and the `POM_GIFT_KEEPER` scope | decided 2026-12-04: "전부 제거" | the role it rewarded is gone |
| (2) The data | The five tables and their rows are kept; dropping them is a later, separate change | decided 2026-12-04: "테이블은 남겨 둠" | a drop cannot be undone |
| (3) Cards still asking | Settled by a migration as passed — the [넘기기] status line, in the owner's screen language | decided 2026-12-04: "남아있다면 pass로 처리된 걸로 마이그레이션 정리해" | no card keeps a button nothing answers |
| (4) `POM_GIFT_KEEPER` rows | Left in the table, neither read nor written, as the retired scopes before them | arbitrary | no destructive migration for a retired scope |
| (5) The link beside an inbox card's buttons | Removed with its last user — no card now has a screen of its own to link to | arbitrary | a link nobody sends is code nobody reads |
| (6) A judging job left running at the deploy | The job sweeper finds no handler for it, reports it and clears the record | arbitrary | the existing rule for a job whose build is gone |

## 3. Alternatives

- **Keep the screen read-only for the past rankings.** The rows stay in the tables for whoever needs them; a screen
  over a programme that no longer runs is one more page to keep in step.
- **Drop the tables in the same change.** Rejected for now (2): it is the one step that cannot be taken back.
- **Keep the 1단계 심사 as a measure of PR quality for the factory.** The factory's measure is the gateway's agreement
  with the CTO and the issue agent's reopens, not a ranking.

## 4. Consequences

- The announcements of past winners stay where they were made — GitHub issues — and the rankings stay in the tables.
- Old links to `/pr-of-month` lead nowhere.
- A person who had muted the 이달의 PR 후보 notice keeps the stored choice; it names a kind the app no longer knows and
  is ignored.
