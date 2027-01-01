# vcrsr9. The PC rail folds to its icons, and the chat's list folds away — Decision Record

> ⚠️ **Partially superseded by ADR [xa2w3b](xa2w3b-the-chat-lays-out-by-the-room-it-has-not-the-windows-width.md)** (2026-11-09) — §0 (4)'s "from 1280px": the panel is beside wherever the room allows; and the list's dragged width now draws only as far as the conversation keeps 420px. The folds and the panel's widening stand.

> Date: 2026-10-26
> Decision: On a PC the rail can be folded to an icon strip of about 56px, on every screen, by pressing the logo at its head, and the chat's conversation list can be folded away, with a button at the start of the conversation's head to bring it back. Each fold is kept in this browser; a phone has neither. Beside the conversation, the right panel is 340px until the person drags its left edge wider, as far as the conversation keeps 420px; that width is kept in this browser too.
> Rejected: a fold button of its own above the rail's foot — the list's fold is at the top, and folded it was lost among the foot's icons; the rail folded on the chat alone — the rail is the shell's, and a frame that changes width between screens moves everything under the person's pointer; the rail hidden entirely — on a PC the 🔔 and the counts live in the rail; the list folded to a strip — a row is a title, so a strip has nothing to show and only takes width; the folds kept with the account — what fits depends on the screen in front of the person, as with the theme (ADR qp0190) and the right panel (v6kq2p); a right panel narrower than 340px — the width was asked to grow, not to shrink; a cap of the list's 560px — on a wide screen it stops short of what the work log can use.
> Affects: `../spec/ui_ux.md` (I6) · `../spec/console_chat.md` (I51, §5 the screen) · `web/src/shell/Shell.tsx` · `web/src/shell/texts.ts` · `server/resources/static/css/console.css` · `web/src/chat/App.tsx` · `web/src/chat/chat.css` · `web/src/chat/texts.ts` · [#1409](https://github.com/daquv-core/q-play/issues/1409)

## 0. Summary / TL;DR

1. **The rail folds to its icons.** The logo at the rail's head folds it to about 56px and opens it again; under the
   pointer or the focus, the logo's symbol gives way to the fold's glyph, which says what a press does. Folded,
   each row is its icon, with its count on the icon's corner; its name stays in the row for a screen reader and is its
   tooltip. The 🔔, the 관리 group (set apart by a line in place of its label) and the foot (avatar, filebox, settings,
   logout) stay. The fold holds on every screen, and the 🔔 panel and any bar a screen fixes beside the rail follow the
   narrower width.
2. **The chat's list folds away.** A button in the list's head folds it; the conversation then takes its column, and a
   button at the start of the conversation's head brings the list back. The focus goes to whichever button now stands
   for the fold. The search shortcut brings a folded list back and puts the focus in its search box.
3. **Both are kept in this browser**, as the right panel's state is (v6kq2p §2 (11)), and neither exists below 900px,
   where the rail is the tab bar and the list is a screen of its own.
4. **The right panel widens from its left edge**, as the list does from its right: from 340px, its width until now, as
   far as the conversation keeps 420px, kept in this browser, and a double click puts it back. With less room — the
   window narrowed, the rail or the list opened — it draws narrower and keeps the width set for when the room comes
   back. This holds from 1280px, where the panel stands beside the conversation; narrower it covers the messages as
   before.

## 1. Context

On a PC the rail took 200px and the list 240–560px on every chat screen, and neither could be put away (#1409, asked
2026-10-26): someone working in one conversation for a while had a third of a 1280px screen taken by navigation. The
same request asks for two conversations side by side, which needs that width most; folding comes first because it is
useful alone and the split depends on it.

The right panel (v6kq2p) was a fixed 340px. A turn's steps are long lines — a command, a path — and reading them there
meant reading them cut; the list beside it could be dragged wider, the panel could not (asked 2026-10-26, on review of
this record's first form).

## 2. Decision

As in §0, decided 2026-10-26. The rail's fold is the shell's, since the shell draws the rail for every screen (ADR
6u31zv); its width is set on the document's body rather than on the rail, because the 🔔 panel stands outside the frame
and reads the same width. The list's fold is the chat screen's own. Folding changes only what is drawn: the list keeps
its rows, its read position and its next page while folded, and opening a conversation, reading it and sending in it
are the same with the list folded or not.

The right panel's floor is its old width, 340px, because the ask was to read it wider. Its ceiling is the conversation's
420px — what the conversation has at 1280px with the rail, the list and the panel all open — so widening the panel never
leaves the conversation narrower than the narrowest screen already gives it. That makes the folds what frees the room:
at 1280px with nothing folded the panel cannot widen; with the rail folded it can reach 484px, with the list folded
660px.

## 3. Alternatives

- **A fold button of its own above the rail's foot.** The first form of this record. It was turned down on review the
  same day: the list's fold sits at the top of its column, so the two folds stood at opposite ends, and on the folded
  strip the button was one more icon among the foot's. The logo links nowhere, so making it the fold takes nothing away;
  what it costs is that a logo is not expected to fold, which the glyph shown under the pointer answers.
- **Fold the rail on the chat screen alone.** It is the screen that needs the width, but the rail is the frame every
  screen shares (ui_ux I4, I12): moving from the chat to 홈 would widen the rail and shift the screen under the pointer.
- **Hide the rail entirely.** More width, but on a PC the top bar is not drawn, so the 🔔 and the rail's counts would go
  with it.
- **Fold the list to a narrow strip.** A list row is a conversation's title; a strip of a few dozen pixels has nothing
  to show for it and takes width the conversation could use.
- **Keep the folds with the person's account.** The same person uses a laptop and a wide monitor; what fits is the
  screen's question, as with the theme (ADR qp0190) and the right panel.

## 4. Consequences

- Two more states to check when the PC frame or the chat's columns change: the rail folded or not, and the list folded
  or not, at each of the chat's widths (899, 1280).
- The logo is a button on a PC; the phone's top-bar logo stays a picture.
- At 1280px with nothing folded the right panel's edge drags nowhere; the room comes from a fold.
- With the list folded, its head's [＋ 새 대화] is out of sight; a new conversation is the shortcut or the list brought
  back.
- Where the browser refuses storage, the rail's fold lasts for the page alone and every screen still draws; the chat's
  own preferences (the list's width and fold, the right panel) need storage, as they did before.
