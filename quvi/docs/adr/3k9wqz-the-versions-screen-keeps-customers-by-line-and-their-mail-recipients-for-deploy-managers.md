# 3k9wqz. The versions screen keeps customers by line and their mail recipients, for deploy managers — Decision Record

> Date: 2026-11-11
> Affects: `../spec/web_auth.md` (I8) · `../spec/pr_gateway.md` (vocabulary: 버전 관리) · `../spec/ui_glossary.md` · `server/src/controllers/gateway-rules.controller.ts` · `server/src/modules/deploy/DeploySettingsService.ts` · `web/src/versiondiff/`
> Partly supersedes [ayrcmz](ayrcmz-line-management-lives-on-the-versions-screen-and-the-rubric-moves-to-shared-context.md): the screen no longer shows the ledger, and the line switches are the deploy manager's, not the admin's.

## 0. Summary / TL;DR

버전 관리 is the screen where a deploy manager sets what the agents read about versions: which lines are maintained and checked, which customers run each line, and the addresses a mail to each customer goes to. It no longer draws the 분기 대장 (a file in the repository), and its reads and writes are the deploy manager's alone.

## 1. Context

A screen in q-play is for setting what the agent tools read, not for running things: the running is the conversation's (ADR w3k9tz moved the deploy, issue-assignment and routing screens into work tools for that reason). Three things did not fit that line:

- 버전 관리 showed the 분기 대장 — a read-only document whose source of truth is one file in the repository, read there — beside the two per-line switches, which are settings of the review and backport agents.
- The customers per line and what is set for them (line, DB kind, owners, the SI and POC switches) had no screen since the 고객사 screen went (ADR w3k9tz); they were readable only through the conversation's `deploy_status` and changeable only through the admin tool `customer_update`.
- Nothing stored who a mail to a customer goes to. Deploy managers send files to the customer's own staff by mail, sometimes to colleagues first, and kept those addresses in their heads.

## 2. Decision

1. **One screen, 버전 관리, two parts:** 유지보수 라인 (the two switches per line, as before) and, under it, the customers grouped by line — each with what is set for it, the version it runs and its mail recipients. The address `/admin/gateway/version-diff` stays.
2. **The 분기 대장 leaves the screen.** The file stays the source of truth; its updating service and the CTO's decisions written into it are untouched. Nothing but the screen read it for display.
3. **Recipients are a new table** (`deploy_customer_recipient`: customer, address in lower case, kind `staff` or `customer`, an optional label). A recipient is added and removed at once, with no question — it is a list. The same address is one row however it is written.
4. **Who:** only a deploy manager (`DEPLOY_MANAGER`) reads the model or presses anything. The five handlers carry `@Authenticated()` (the class is admin) and ask the list themselves; an admin who is not a deploy manager is refused. The line switches therefore move from the admin to the deploy manager; turning one off still asks first.
5. **The version a customer runs is shown, never typed:** it is the newest delivery record whose 정식 반입 (for a POC customer, 고객사 개발망 반입) finished.
6. **Editing a customer's line, DB kind, owners and the two switches from the screen is not in this change.** They stay with the admin tool `customer_update`; the screen shows them.
7. **No conversation tool reads the recipients yet.** They are stored for the mail step that follows; a tool that lets the model read the addresses of a customer's own staff is a decision of its own.

## 3. Alternatives

- **Reuse `deploy_customer_member` (담당 인원) for recipients.** It is who gets the 반입 확인 cards and sees the customer as theirs, and it holds employees with a bot DM only; recipients include the customer's staff and need no DM. One list for two meanings would send a customer's contact a card, or leave an employee off a mail.
- **Keep the switches admin-only.** Safer for 검수 off, but the deploy managers keep the lines they deploy, and a screen half of whose controls are refused is the shape that made the old board hard to use.
- **Keep the ledger on the screen as a link.** The repository's own file view is the link; a row on the screen that goes elsewhere adds a hop.
- **Cap the number of recipients.** A number nobody chose; the screen is the deploy managers', and a list longer than a mail should carry is theirs to see.

## 4. Consequences

- **The line switches' reach widens** from the admin to the deploy manager. `검수` off lets a line's PRs pass unchecked; a deploy manager can now decide that. The confirmation stays.
- **A customer's contact addresses (outside the company) are stored in the app's DB** and shown to deploy managers. No other route reads them; the next step (a tool for the mail) has to say who sees them in a conversation, since a model reads what a tool answers.
- **The row stays in 더보기 for everyone for now.** Opening the screen as another person shows the refusal and nothing else. Moving it to the 관리 group for deploy managers alone needs a user flag the frame does not carry (the way `canUseLedger` is carried), and is the next change.
- `docs/console_components.md`, `docs/gateway/VERSION_DIFF.md` and the older ADRs that name the screen's ledger part read as they were when written.
