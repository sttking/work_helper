# xa2w3b. The chat lays out by the room it has, not by the window's width — Decision Record

> Date: 2026-11-09
> Decision: On a PC the right panel stands beside the conversation wherever the list as drawn, the panel's 340px and the conversation's 420px fit, and covers the messages otherwise — no longer from a 1280px window. The list draws at its dragged width only as far as the conversation keeps 420px (never under 240px), keeping the dragged width. A new conversation's setup fills the height the messages leave (260–720px) and turns its sections into a row of tabs by its own width (≤ 528px), not the window's (≤ 719px). The rail's rows scroll between its head and its foot. The permissions tables scroll on their own and the pending bar stands at the foot of the screen's column.
> Rejected: the list folded by itself when the room runs short — a fold is the person's (ADR vcrsr9), and a screen that folds it unasked moves the pointer's target; a conversation narrower than 420px to keep the panel beside it at 1280px — what the window-width rule did, leaving the setup a 104px pane; the whole rail scrolling with its foot held at the bottom — the account card that pops out of the foot is clipped by a scrolling rail; a smaller zoom shortcut in the desktop app — Ctrl+Shift+= and Ctrl+- already zoom the main window.
> Affects: `../spec/console_chat.md` (I51, §5 the screen) · `../spec/ui_ux.md` (I6) · `web/src/chat/App.tsx` · `web/src/chat/chat.css` · `web/src/chat/setup.css` · `web/src/shell/Shell.tsx` · `server/resources/static/css/console.css` · `web/src/permissions/*` · `web/src/skills/{Skills.css,TreeEditor.tsx}` · `web/src/islands/{claude-auth,claude-usage}.css`
> Supersedes: [v6kq2p](v6kq2p-the-chat-is-three-panes-what-waits-first-the-work-beside-the-answer.md) §0 (7) and §2 (11)'s 1280px; [vcrsr9](vcrsr9-the-pc-rail-folds-to-its-icons-and-the-chat-list-folds-away.md) §0 (4)'s 1280px

## 0. Summary / TL;DR

1. **The right panel goes beside the conversation by room, not by window.** From 900px, beside when the list as
   drawn (0 when folded) + 340px + 420px fit in the chat's own width; otherwise it covers the messages, as below 1280px
   before. Folding the list or the rail can make the room.
2. **The list draws within the room.** A dragged width (240–560px) is drawn only as far as the conversation keeps
   420px, never under 240px; the dragged width is kept and comes back with the room.
3. **The new conversation's setup fits its column.** It fills the height the messages leave, between 260px and 720px,
   and its sections become a row of tabs across its top where its own width is at most 528px — a 560px conversation
   column less the messages' padding. The setup sheet and a trigger's form query their own width the same way; the
   sheet still fills a phone below 720px.
4. **The rail's rows scroll** between the head (logo, 🔔) and the foot (account, filebox, settings, logout).
5. **The permissions tables scroll on their own**, the name column held at the left, and the pending changes stand at
   the foot of the screen's column (above the phone's tab bar) instead of across the whole window.
6. **Window-width breakpoints are 899/900 only**; a block's own layout (the skill editor's tree, the session rows of
   Claude 사용량, its chart) follows its container's width. The skills page's `max-width: 900px` overlap becomes 899px.

## 1. Context

A survey asked on 2026-11-09 ("새 대화 화면이 반응형이 좀 안 좋은 것 같다") found the chat deciding by the window
while its own column depended on the rail, the list and the panel. Measured in a headless Chromium on a mock that drew
the then-current CSS:

| Window (CSS px) | Before | After |
|---|---|---|
| 1366×768 at 125% (1093×560) | setup's right pane 257px; messages and setup both scrolling; rail foot cut by 84px | setup as tabs; one scroll; rail rows scroll |
| 1920×1080 at 150% (1280×660), panel open | conversation 378px; setup's right pane 104px | panel covers; conversation 718px; right pane 444px |
| 960×1000, list dragged to 560px | conversation 158px | list drawn at 298px; conversation 420px |

The setup's height was 64% of the window whatever stood above it, so on a short window the messages and the setup
scrolled one inside the other. The rail had a fixed height with no scroll, so zooming the page past about 150% put the
account, settings and logout out of reach. The permissions page's by-person table (about eleven columns) pushed the
whole page sideways below about 1100px, and its pending bar, fixed across the window, sat under the PC rail and under
the phone's tab bar.

## 2. Decision

As §0. The numbers were proposed on the mock and accepted as shown (2026-11-09): 560px of conversation for the setup's
tabs, 260–720px for its height, 420px kept by the conversation (vcrsr9's `CONVERSATION_MIN`, unchanged) for both the
list's clamp and the panel's place, and a conversation allowed below 420px only where even a 240px list leaves less.

## 3. Alternatives

- **Fold the list by itself when the room runs short.** Not taken: the fold is the person's and kept in this browser
  (vcrsr9 §0.3); folding unasked moves what was under the pointer. Between about 900px and 1080px windows the
  conversation can be narrower than 420px with the list at its 240px; that is accepted.
- **Keep the 1280px window rule and shrink the conversation.** That is the old behaviour — at 1280px the conversation
  had 378px and the setup a 104px pane.
- **Scroll the whole rail with the foot held sticky.** Not taken: the account card that opens above the avatar
  reaches past the rail, and a scrolling rail clips it. The rows scroll in their own box instead.
- **A VS Code-style zoom shortcut in the desktop app.** Not needed: Ctrl+Shift+= and Ctrl+- already zoom the main
  window through Electron's default menu; the rail's scroll is what zooming needed.

## 4. Consequences

- On a 1280px window with the rail and a 320px list open, the panel now covers the messages instead of standing
  beside them; folding the rail or the list brings it beside.
- The chat has one window breakpoint (899/900) to check; the panel's place is the script's (`data-work`), from the
  chat's measured width.
- The phone tab bar's height is assumed at 68px above the safe area for the permissions bar, as the dojo's fixed button
  already does.
