# ntc4fl. A pressed button speaks only when it did not do what was pressed — Decision Record

> Date: 2026-11-01
> Affects: `../spec/console_chat.md` (I13b) · `../spec/issue_tasks.md` (I10, Intended asymmetry) · `server/src/modules/gateway/{ReviewActionService,ReviewPipelineService,ReviewMergeDecisionService,GatewayConflictFixService,GatewayBackportEditService,GatewayIssueLinkService}.ts` · `server/src/modules/issue/IssueAssignNoticeService.ts`

## 0. Summary / TL;DR

A gateway card button that did what was pressed sends nothing more. The card has already turned into a status card,
or the work it started reports on its own when it ends. A notice goes out only when the press did not do what it
asked for: the work was refused or failed, the question was already over, or a pick was replaced. Assigning an issue to
yourself no longer sends you an assignment notice.

## 1. Context

- On 2026-09-22 I13b decided that a button's result is "content not on the screen" and is sent. That covered the
  assignee pick result, the issue link result, the start of a backport fix, and a draft cancellation. Each of these
  became one more line on the 알림 screen, and a push when away, right after the press. Pressing [🚫 Don't route] on
  the designation query was the case that showed it.
- What the line said was mostly the press itself: "배정했습니다", "라우팅하지 않았습니다", "재검수를 시작했습니다".
  The status card already says it. For work that runs on, its own result comes later anyway.
- Self-assignment was decided on 2026-09-09 to send a notice ("work appeared" is a record for oneself too). In use it
  rang for something the person had just done.
- Decided 2026-11-01.

## 2. Decision

1. A button handler returns no text when the press did what it asked for, and nothing is posted. Where the handler
   still has something to say, it is said only because the press did not go as pressed: refused, failed, already
   handled, or a pick that was invalid and replaced.
2. The scope is the four reply paths of the gateway's card buttons: the designation query (pick and [🚫 Don't
   route]), the issue link question, the per-cycle buttons (conflict auto-fix start, apply and discard; drift keep and
   re-check; retest; stall assign), and the request-card notices (backport fix start, verify and discard; draft
   cancel).
3. A pick that was replaced still says who got the request, ahead of the reason. The person needs to know who has it.
4. A linked issue that was already in the body counts as done. The press asked for a link, and the link is there.
5. The deadline card's answers are untouched. [계속 진행] still says the new deadline, and a refused extension still
   says why. The deadline results were kept on purpose.
6. The issue assignment notice is skipped when the assigner's login equals the assignee's. The notice to the issue's
   opener is unchanged.

## 3. Alternatives

- **Keep the result line and only stop the push.** The line would still pile up on the 알림 screen, and the request
  was about the line.
- **Send the result as a status under the card only (I35).** That only works for a one-line reply while the press is
  being handled. Several of these replies are posted to a different space or thread, so the rule would not hold.
- **Skip self-assignment only for one person.** There is no per-person setting for this notice, and a notice about
  your own act is not useful to anyone.

## 4. Consequences

- When a pick is left on auto, who got the first request is no longer posted. The board and 내 PR show it.
- The conflict-fix service still sends its own result to the person who pressed [적용] or [폐기], because it is also
  the failure ledger's input. Only the reply to the press is gone.
- The other buttons with the same shape are left as they are: [🚀 지금 머지], [다시 시도] for a backport, [백포트 PR
  만들기], [넘기기], and the re-review request. They are candidates for the same rule.
- Someone who assigns an issue to themselves sees it on 내 이슈, and in the morning summary once its deadline is near.
