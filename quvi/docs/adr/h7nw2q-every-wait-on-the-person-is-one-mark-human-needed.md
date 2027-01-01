# h7nw2q. Every wait on the person is one mark, 확인 필요 / Human needed — Decision Record

> Date: 2026-12-04
> Affects: [`../spec/console_chat.md`](../spec/console_chat.md) (I7, I42, I46, I49, the thread list) ·
> `../spec/ui_glossary.md` · `server/src/modules/webchat/HumanWaitService.ts` ·
> `server/src/modules/webchat/ThreadActivityService.ts` · `server/src/modules/ship-relay/ShipRelayService.ts` ·
> `contracts/src/chat.ts` · `web/src/chat/App.tsx` · `web/src/chat/AskDock.tsx`

## 0. Summary / TL;DR

A conversation's row said "답 필요" / "Answer needed", and its card stood over the composer, only while the agent waited
on a question (`AskUserQuestion`). An agent's turn stops on its person in other ways too — a confirmation card of a work
tool or an access tool, a firewall request card, a security review's verdict card, a card held in its conversation, a
call the desktop app asks them to approve — and none of those marked the row or the session. Every one of them now sets
the thread's `asking` state: the row says **확인 필요 / Human needed**, the conversation stands in 나를 기다림, and the
card that waits stands over the composer, folding as the question's did. An approval only the desktop app can give has
no card in the chat, so a line saying so stands there instead.

## 1. Context

- The question's mark and dock came from ADR qp0166 and ADR v6kq2p; the other waits came later (the work and access
  tools' cards, ADR w3k9tz and 19p7dx; the firewall request card; the remote directories' approvals, ADR rd7pcn) and were
  never added to it, so a conversation stuck on a card read "finished" in the list (owner, 2026-12-03).
- Each wait already has a place that tells it is still open: the write rows' `pending` inside their 24-hour wait; the
  relay call's `pending` and not `auto` inside its 10-minute wait; and the card itself for the firewall request (its
  button goes once recorded), the verdict card (its verdict buttons give way to refresh and judge-again) and a held card
  (its work buttons go once settled).

## 2. Decision

1. **One mark for every wait** (owner, 2026-12-03): the question, the work and access tools' confirmation cards, the
   firewall request card, an approval the desktop app asks for (a remote command, a secret, a value), the security
   review's verdict card and a card held in its conversation. The state keeps its name, `asking`; what it means widens.
2. **The words**: the row's badge is **확인 필요** in Korean and **Human needed** in English (owner, 2026-12-03); the
   dock's head says Q-Play waits for the person.
3. **In the session, as the question was** (owner: "지금 Answer needed 가 나오던 방식이 딱 좋아. 입력창 위에 고정하되,
   접을 수 있게"): the latest waiting card the screen holds stands over the composer and folds; for an approval only
   the app gives, a line says the desktop app waits.
4. **The server says what waits**: `/since` names, per waiting thread, a question, the cards' message names and an
   approval in the app, so the screen docks the card the server counts and not an older one with the same buttons.
5. **Work still works**: a turn waiting on an approval in the app is still a turn. Who asks whether a conversation works
   (a gate step, the limit resume) reads where work runs, not the mark.
6. **The chat list hears the app's calls**: a relay call made, decided or expired also sends a `chat` signal, so the
   list moves at once rather than at the next 20-second poll.

## 3. Alternatives

- **A separate mark per kind** ("답 필요", "실행 필요", "앱 승인 필요"). Rejected: the person's question is "does it
  wait on me?", and the card or the line in the session says what for.
- **The connect card of quvi or an MCP server.** Left out (owner, 2026-12-03): nothing settles it, so whether it still
  waits could only be guessed from the grant.
- **The screen deciding from the cards it holds** (any card with a work-tool button). Rejected: a work-tool card past
  its wait keeps its buttons until pressed, and a page may not hold the card at all; the server's rows say it.

## 4. Consequences

- Waits that live only in the desktop app — the Tier-1 step-up, the PC network's window, an OTP — leave nothing on the
  server, so a conversation held by one still reads `running`.
- The preview line's `HITL(<tool>)` still names only the question.
- The app badge, the tab title and push still count unread answers only, as they did for the question.
- A waiting card the open page does not hold (scrolled far back) marks the row but docks nothing until it is read.
