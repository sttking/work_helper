# sdzyiv. A VOC is an Issue of kind VOC — Decision Record

⚠️ **Partially superseded by ADR [a4eq9x](a4eq9x-a-voc-issue-closes-by-hand-not-by-answer.md)** (2026-11-08) — §2
decision 3: an answer no longer closes a VOC Issue; an operator closes it once the operator spoke last, and the turn
within open is the last speaker. The rest (a VOC is an Issue of kind VOC, a reply reopens, only the answer reaches the
reporter, merge does not close, scope, withdrawal, the move) stays in force.

> Date: 2026-10-31
> Decision: The operator's VOC screen, with its own menu entry and dot, is removed. Registering a VOC opens an Issue
>   of kind VOC in the registration Universe, and operators read, discuss and answer it there. An open VOC Issue is the operator's
>   turn: answering the reporter closes it, a reporter's reply reopens it, nothing else closes it. Only the answer
>   reaches the reporter; comments stay among operators. The reporter's side (raising, "my VOCs", replying,
>   withdrawing, the new-answer dot) is unchanged. System Admin reads and handles every Universe's Issues, of every
>   kind. Existing VOCs are moved to VOC Issues at startup.
> Rejected: keeping the VOC screen beside Issues — two lists for one kind of work, and QuviBot would need its own VOC
>   tools to read the second; a VOC linked to a Work Issue opened per VOC — every VOC becomes two records to keep in
>   step, and the reporter's Conversation would live on neither; a VOC Issue that never closes (ADR 0148) — an answered
>   VOC would stay open, so "open" would stop meaning "an operator must act" in the one list operators work; letting a
>   merged Branch close a VOC Issue — the definition being fixed does not tell the reporter anything; only System
>   Admin reading every Universe's VOCs (ADR 0129) — a system-wide problem shows across kinds, not in VOCs alone.
> 영향 도메인: voc, issue, auth_and_roles, web_quvi, web_integration, service_seam, ui_glossary
> Relation: supersedes ADR [0129](0129-voc-scope-master-sees-every-universe.md) (the VOC read scope is now the Issue
>   scope, ISS-I1) and ADR [0148](0148-voc-is-a-conversation-without-closing.md) (a VOC Issue closes on an answer; the
>   Conversation and its turn rule stay, carried by the Issue's open and closed states).

## 1. Context

A VOC had its own operator screen: an unanswered list ordered so that VOCs back from a reply stood first, a body
search, a count on its own menu dot, operator delete, and a turn rule computed from two timestamps (ADR 0148). Its read
scope was its own too: Master read every Universe's VOCs, others their own (ADR 0129). Issue arrived later with
everything that screen restated — a per-Universe list ordered by recent update, a timeline, links to Trace turns,
assignment, and QuviBot tools to list, read and comment.

The product owner raised it in issue #2627: a VOC is work an operator does, so why is it not an Issue? The separation
was policy, not essence. Nothing a VOC needs is missing from Issue except two things: what the reporter may see, and
that answering the reporter is the act that ends the operator's turn.

## 2. Decision

1. **A VOC is an Issue of kind VOC.** Registration stores the reporter-side record and opens the VOC Issue in the
   registration Universe: no draft card, no assignee, no due date; its creator is the reporter; its body is the
   reporter's reason and content; it carries the objected utterance (question, answer, SQL) and links the Trace turn.
   The registration notification stays (the reason only, off by default).
2. **Kind VOC is opened only by registration.** It is not pickable on the draft card and no edit changes an Issue to
   or from it. A fix found from a VOC is a separate Work Issue that links the VOC.
3. **An open VOC Issue is the operator's turn.** `answer the reporter` records the answer (a body is required) and
   closes the Issue (Completed by default, or Not planned); answering a closed one is allowed. A reporter's reply
   reopens a closed one. A plain close is rejected and a merged Branch does not close it; an operator may still
   reopen it.
4. **Only the answer reaches the reporter.** The reporter sees the operators' answers and their own replies, the
   answerer shown only as "operator". Ordinary comments on a VOC Issue are operators' talk.
5. **Who handles VOCs is who handles Issues** — Universe Admin, System Admin, Semantic Layer Editor, Approver and
   Maintainer.
6. **System Admin reads and handles every Universe's Issues, of every kind**, so that a system-wide problem is visible
   in one place. Everyone else stays in their own Universe, where another Universe's Issue still looks absent.
   Creating a Work Issue stays in one's own Universe, and QuviBot's Issue tools stay in the conversation's Universe.
7. **Withdrawing a VOC deletes its VOC Issue** with the timeline — the one case an Issue is deleted. Withdrawal is
   still allowed only before any answer.
8. **QuviBot reads VOC Issues with `ListIssues` (kind VOC) and `GetIssue`.** It does not answer the reporter; it may
   draft an answer for the operator to paste. `CommentIssue` on a VOC stays among operators.
9. **Existing VOCs move to VOC Issues at startup** with their Conversation and its original times; answered ones
   become closed Issues. The move is idempotent and one VOC at a time; the old Conversation storage is left in place
   and no longer read.
10. **Removed**: the VOC screen, its body search, its unanswered-first order (the Issue list's recently-updated order
    brings a VOC with a new reply to the top), its own menu entry and dot, and operator delete.

## 3. Why

**One queue.** Operators already work the Issue list; a second list for objections is a second place to look, with
its own order, count and filters to keep in step. Open VOC Issues are that queue.

**QuviBot reads it with what it has.** `ListIssues` and `GetIssue` already return body, links and timeline. A VOC on
its own screen would need its own tools to be read; as an Issue it needs a kind value.

**The turn rule fits Issue states without the timestamp comparison.** ADR 0148 refused a close because the operator
cannot know a send is the last word. That still holds — and it is why a reply reopens: closing on an answer does not
end the Conversation, it hands the turn to the reporter. What 0148 needed two timestamps for, open and closed now
carry, and the Issue list already orders by update.

**The reporter's view is the boundary that stays.** Customer accounts reach the reporter surface, so the answer
itself is what crosses, never the comments or the answerer's account. Keeping the operators' talk on comments lets a
VOC be discussed and linked like any Issue without that reaching the reporter.

**System Admin's scope widens for Issues, not only VOCs.** ADR 0129 let the one who assigns Universes read every
Universe's VOCs. With VOCs in Issues, limiting that to one kind would put a rule about kind inside a rule about scope;
a problem spanning Universes shows across Work Issues and Questions too.

## 4. Consequences

- **`voc.md`** — VOC-I1, VOC-I4, VOC-I5, VOC-I10, VOC-C4, VOC-C5 and VOC-C7 are removed (their IDs are not reused).
  New: VOC-I15 (a VOC is handled as an Issue of kind VOC), VOC-I16 (an open VOC Issue is the operator's turn),
  VOC-I17 (only the answer reaches the reporter), VOC-I18 (existing VOCs move with their Conversation and times).
  VOC-I2, VOC-I7, VOC-I11, VOC-I13, VOC-C1, VOC-C2, VOC-C3, VOC-C8 and VOC-A4 are reworded onto the VOC Issue.
- **`issue.md`** — ISS-I1 gains the System Admin exception; ISS-I3 (a VOC Issue is the other Issue opened without a
  card), ISS-I6 (merge does not close a VOC Issue), ISS-C7 (a VOC Issue is closed by an answer, not by close). New
  ISS-I12 (a VOC Issue opens only from a VOC and keeps its kind). Out of scope: deleting an Issue, except a withdrawn
  VOC.
- **`auth_and_roles.md`** — AR-C5 and AR-A6: System Admin reads every Universe's Issues.
- **`web_quvi.md`**, **`web_integration.md`**, **`service_seam.md`**, **`ui_glossary.md`** — the VOC screen is gone;
  a VOC is reached on the Issue screen and from the Trace turn's marker.

## Appendix

### Changelog
- **2026-10-31** — Written.
