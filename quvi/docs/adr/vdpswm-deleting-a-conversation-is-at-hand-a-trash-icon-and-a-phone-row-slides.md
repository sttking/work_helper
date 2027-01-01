# vdpswm. Deleting a conversation is at hand: a 휴지통 at the head and on a row, a phone's row slides to [삭제] — Decision Record

> Date: 2026-10-20
> Affects: `../spec/console_chat.md` (I33, I38, §5 thread deletion) · `web/src/chat/{App,SwipeRow}.tsx` · `web/src/chat/chat.css`
> Supersedes: [v6kq2p](v6kq2p-the-chat-is-three-panes-what-waits-first-the-work-beside-the-answer.md) §2 (4)'s 삭제 in the conversation head's ⋯ menu

## 0. Summary / TL;DR

삭제 comes out of the conversation head's ⋯ menu, where v6kq2p put it two days before:

1. **The conversation's head** has a 휴지통 icon beside ⋯ — grey like the icons around it, red only under the pointer.
2. **A list row** shows a 휴지통 left of its pencil on hover and focus, so a conversation is deleted without opening it.
3. **On a phone** (no hover), a row slid left shows a red [삭제] behind it; sliding deletes nothing.
4. Every one of them asks first, with the same words as before. The ⋯ menu keeps 이름 바꾸기·정보 and 대화 설정.

## 1. Context

- Deleting a conversation removes its sandbox (I38, decided 2026-09-30), so people delete a finished conversation
  right away to free the container — it is one of the most frequent actions on the screen (2026-10-20: "생각보다 되게
  자주 누르거든 … 컨테이너 삭제를 바로바로 해 줘야 우리 리소스 낭비를 안 하잖아").
- v6kq2p (2026-10-18) moved 삭제 from a bare word at the head into the head's ⋯ menu so that the one action that cannot be
  undone did not stand where the eye lands first. That made it three presses (⋯, 삭제, the question) and only from inside
  the conversation; "누르기 너무 불편해졌어".
- Phones delete often too, and a wrong deletion must not come easily ("모바일에서 삭제할 일이 꽤 많아 … 잘못 눌러
  삭제되고 이러면 안 되긴 하는데").

## 2. Decision

(1) **The head's 휴지통.** Beside ⋯ on any conversation that exists on the server and is not "the conversation at that
  time"; it is an icon, not a word, and turns red only under the pointer or focus — v6kq2p's concern is kept, the press
  it cost is not. ⋯ no longer holds 삭제.

(2) **A row's 휴지통.** On a screen with hover, a row shows a 휴지통 left of its pencil while it is hovered or focused, and
  deletes that row's conversation, open or not. It is not drawn while rows are being picked (several are deleted
  through the pick bar, mnkwkh), nor on a screen without hover — a tablet has the head's.

(3) **A phone's row slides.** On a phone the row moves left with the finger and, let go past half the way, stays open over
  a red [삭제]. What keeps a slide from being a mistake:
  - it starts only after 24px sideways that is at least twice the vertical move, so a scroll stays a scroll;
  - a move starting in the 20px at the screen's left edge is left to the browser's back gesture;
  - one row is open at a time; a press on the open row or anywhere else closes it, and a press on the open row does not
    open the conversation;
  - sliding deletes nothing — [삭제] still asks.
  The head's 휴지통 is there on a phone too.

(4) **The question stays.** Each of the three asks "\"<이름>\" 대화를 지울까요?" with the warning about the container,
  exactly as the menu item did.

## 3. Alternatives

- **Only the head's 휴지통 .** Two presses instead of three, but still only from inside the conversation; tidying
  finished conversations means opening each. Taken as part of B, not alone.
- **Keep 삭제 in the menu as well.** Two places for one action beside each other; dropped.
- **An undo toast instead of the question.** Deletion removes the container and stops the running turn at once (I38);
  an undo needs the server to hold the deletion back, which is a change to what deleting is, not to where it is pressed.
  Not taken.
- **A long press on a phone's row.** Not seen until known, and it competes with the browser's own long-press (text
  selection, the link menu). Not taken.
- **A 휴지통 always shown on touch screens' rows.** One stray tap away from the question on every row, and it crowds the
  row. Not taken; the slide is a deliberate gesture.

## 4. Consequences

- The irreversible action is one icon away again at the head; that it is an icon in the icons' grey is what keeps it
  from being the first thing the eye lands on.
- A tablet (wider than a phone, no hover) gets neither the row's 휴지통 nor the slide — only the head's. If tablets turn
  out to delete as often as phones, the slide can be given to them.
- The slide is written by hand on pointer events (no gesture library).
