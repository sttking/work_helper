# 7kq2wd. The cards that wait stand above the message box, oldest first — Decision Record

> Date: 2026-12-26
> Decision: every card that waits on the person in a conversation stands in one line right above the message box, in the order the
>   server recorded them to begin waiting, one open at a time; the conversation keeps a record of what was asked and answered.
> Rejected: leaving the cards after the last message — a person who reads further up, or whose talk goes on, does not see them; showing
>   the latest card — with overlapping cards the one that has waited longest is the one hidden; ordering on the screen by arrival —
>   two devices, or one after a reload, disagree; storing the answered cards in the default chat — a second state of one wait.
> 관계: supersedes decision 4 of ADR h4c7dq, and the last item of its §5
> 영향 도메인: sub_session

## 1. Context

Work handed over runs side by side, so its cards overlap. They stood after the last message (ADR h4c7dq, decision 4), and answers and
news pushed them up. The chat this product is modelled on docks its waiting card above the message box, and people do not miss it
there, but it was seen to break its order. The cause is that it docks only one, picked by searching the messages from the end: the
latest. With one card at a time that looks like the order of arrival; when two overlap, the newer hides the older, and takes the
place of a card being read.

## 2. Decision

1. **One line, given by the server.** One request returns the conversation's own waiting cards and, in the default chat, those of other
   work, sorted by the recorded time, then session id, then the order within the session. The screen does not sort. The sort is made in
   the application: DBMSs collate text differently, and one that keeps whole seconds makes equal times common.
2. **The conversation's own cards end by its stream**, which is newer than the request; one the request does not know yet stands last.
3. **The open card is held** until it ends or the person moves, and a press is not taken for 700 ms after it changed or moved.
4. **The record is read, not written.** Answered cards of other work are read from their own sessions, as the waiting ones are.
5. **Every conversation uses the same part.** A card in a sub-session scrolled away just the same.

## 3. Why

The place above the message box is the one place a person who writes always sees. Holding the open card is what makes it safe to answer
there: the line changes at any moment by what other work does, and the finger is already on its way.

## 4. Consequences

- **`sub_session.md`** — SBS-C15 is new. SBS-C7: an answered card no longer stays until the next turn; it leaves, and its record stands.

## 5. Intended asymmetries / exceptions

- A card that expired leaves a line in the session it belongs to and none in the default chat: nothing was answered.
- The desktop app's approval of a server command stays in the app's own window: that app decides on the person's PC and trusts no
  answer a page or the server gives (RD-I2a).
