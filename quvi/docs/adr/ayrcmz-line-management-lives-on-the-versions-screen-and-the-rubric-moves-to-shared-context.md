# ayrcmz. Line management lives on the 버전 관리 screen, and the review rubric moves to 공용 컨텍스트 관리 — Decision Record

> Date: 2026-11-10
> Affects: `../spec/pr_gateway.md` (vocabulary: maintained lines, 버전 관리 · I30 · I33 · Contracts: backport rules, line-divergence ledger, criteria proposals) · `../spec/web_auth.md` (I8) · `../spec/permission_lists.md` · `../spec/ui_glossary.md` · `server/src/controllers/gateway-rules.controller.ts` · `server/src/console/island-pages.ts` · `server/src/modules/webchat/InboxCard.ts` · `web/src/versiondiff/` · `web/src/rubric/` · `web/src/quvilink/QuviLink.tsx`
> Partly superseded 2026-11-10: the 백포트 규칙 part of 버전 관리 is gone, and so are the 검수 기준 section's proposal inbox and decided list — the section is the current text, an editor, the history and undo. The two line switches, the screen's name and the move of the rubric to 공용 컨텍스트 관리 stand.

## 0. Summary / TL;DR

- **The two per-line switches — 유지보수 (a line is a backport destination) and 검수 (the PRs that come to it are reviewed) — are on the 분기 대장 screen, in a first part "유지보수 라인", and the screen is renamed 버전 관리 (en: Versions).** The address `/admin/gateway/version-diff` stays, so links keep working. The conversation's routing tool `review_line_set` stays too; both go through the same service.
- **The review rubric (검수 기준) leaves that screen for 공용 컨텍스트 관리**, beside the app prompts. After the move 버전 관리 holds the maintained lines, the line-divergence ledger and the backport rules.
- **Only an administrator presses a switch; anyone who can open 버전 관리 sees them.** Turning 유지보수 or 검수 off asks first; turning 유지보수 on does not.
- **A banner for a newly detected line is not built yet.**

## 1. Context

The line switches were on the PR 라우팅 board, which retired into work tools ([w3k9tz](w3k9tz-the-deploy-issue-assignment-and-pr-routing-screens-retire-into-work-tools-and-shared-skills.md), 2026-11-08). Since then the only way to change a line was to ask the conversation to run `review_line_set`: a person who wants to see which lines are maintained, or to stop one that no longer gets updates, had nowhere to look. Yet "which lines are maintained" is the input of the backport card and of the agent's backport prediction (`pr_gateway` I33, I35, I51) — a state the CTO reads and changes by hand whenever a release line is cut or retired.

The screen that already owned the line-divergence ledger and the backport rules is about the same subject: what the lines are and how they differ. It was named after its first document, 분기 대장, and it also held the rubric — a document that is not about versions at all but is injected into the review prompt.

## 2. Decision

1. **Line management goes on the screen that owns the ledger and the backport rules**, as its first part. One row per line of the line ledger: the version the line points at, the 유지보수 switch, the 검수 switch. The development line has both switches as well — a release's backport comes to it (the line that follows it is chosen among the destinations), and its review can be switched like any other's — and carries a chip `개발 라인`; a non-development line whose 유지보수 is off carries `유지보수 중단`.
2. **The screen is renamed 버전 관리 / Versions.** Its parts are named for what they hold: 유지보수 라인 · 분기 대장 · 백포트 규칙. 분기 대장 stays the name of the document.
3. **The rubric moves to 공용 컨텍스트 관리**: the proposal box ([기준에 반영]/[무시]), the history with undo and the current text, as one section. Its write routes keep their addresses; the read becomes `GET /admin/gateway/rubric/data` (and `rubric/page`), an administrator's, because the screen it now belongs to is an administrator's. The old `/admin/gateway/rubric` link and the proposal DMs lead there; a proposal card's screen link is drawn for an administrator only.
4. **Edits are admin-only, reads are not.** The switches post to `lines/backport-target` and `lines/review` under `/admin/gateway/**`, whose class is admin and whose posts are written to the audit log; the model they are drawn from rides on `version-diff/data`, which everyone who can open the screen may read.
5. **Turning a switch off asks first** (a confirm dialog, not a browser `confirm`): 유지보수 off changes what later merges' backport cards and the agent's prediction offer; 검수 off lets that line's PRs pass unreviewed. Turning 유지보수 on applies at once. A refused post puts the switch back and says the server's reason.
6. **Only a line the ledger holds can be switched through the screen.** The service creates a ledger row when asked to turn review off for an unknown line; a screen that only draws known lines should not be able to cause that.
7. **A "new line detected" banner is deferred.** Showing a line as new needs a recency threshold nobody has chosen; the table lists a new line like any other (it comes in with 검수 on and 유지보수 off, I33).

## 3. Alternatives

- **A separate screen for lines.** Rejected: the ledger and the rules are read to decide the same switches, and a fourth screen for three small things is the shape that made the old board hard to find.
- **Keep the rubric on the screen, rename it something wider.** Rejected: no name that covers lines, a ledger, backport rules and a prompt document says anything. The rubric is prompt material, and 공용 컨텍스트 관리 is where the app prompts the review also reads are edited.
- **Leave the lines to the work tool.** Rejected: the state has to be seen before it is changed, and a conversation shows one line at a time.
- **Hide the development line's 유지보수 switch** (it is not a release that "stops being maintained"). Rejected: the code treats it as a destination — a release's backport comes to it, and the line that follows it is chosen among the destinations — so a row that cannot be switched would hide a state that is real.

## 4. Consequences

- **Reading 검수 기준 narrows from every signed-in person to administrators.** The rubric used to be the one other document ordinary developers could read; now an ordinary developer reads it only by asking an administrator. A rule approver who is not an administrator still gets the proposal card and still applies or ignores from it, but the card's link to the screen is not drawn for them.
- The routing board's reading still carries the line rows (`reviewLines`); the screen reads them from the line service directly.
- The admin audit log shows the two posts under their own labels.
- The new-line banner is a follow-up and needs a decision about how long a line counts as new.
