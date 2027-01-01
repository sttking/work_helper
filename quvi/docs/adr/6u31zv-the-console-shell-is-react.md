# 6u31zv. The console shell is React: the server sends the page's data, one React tree draws the frame and the screen — Decision Record

> Date: 2026-10-02
> Affects: `../spec/ui_ux.md` (I12) · `../spec/web_auth.md` (I15, the CSP note and its open question) · `../console_components.md` (§9-1) · `server/src/console/frame.ts` · `server/src/controllers/island-page.controller.ts` · `server/scripts/gen-console-icons.ts` · `server/resources/static/js/shortcuts.js` · `web/src/shell/` (new) · `web/src/lib/island.tsx` · `web/src/islands/{shell,bell,webchat,gateway-queue}.tsx` · `web/src/home/More.tsx`

## 0. Summary / TL;DR

The console frame — the rail, the top bar, the phone tab bar, the 🔔 and its panel, the toast, the session-lost bar and
the live stream — is a React shell (`web/src/shell`) that draws the current screen under it, in one tree for the
document's life. The server's console page carries only what it alone knows before the first paint: who this is and
the screens they may open (`#console-frame`, by the same rule that answers the route), the display settings on
`<html>`, the theme script, and the shell's and the screen's modules. Chosen in a conversation on 2026-10-02,
over keeping the server-drawn frame and moving only its inline script into a typed module.

## 1. Context

Once console screens moved without a page load, the frame was three kinds of code that did not share state:

- `frame.ts` drew the rail, the badges and the 🔔 buttons as an HTML string, and carried the live stream and the
  attention logic as ~150 lines of JavaScript inside a string — not type-checked, tested only by
  extracting it from rendered HTML and running it against a fake browser.
- `web/src/islands/nav.ts` moved between screens and then edited the server's DOM: the title, the back arrow, the lit
  row, `body[data-page]`.
- Islands reached into the frame's DOM: the 🔔 panel was a separate React root wired to the frame's buttons with
  listeners, and cleared the notice count's text itself; 더보기's 공지 count was a span the stream script found by
  attribute.

Moving was already fast; this decision is about the code, not the speed.

## 2. Decision

1. **The page** (`frame.ts`) is `<div id="console">`, `#console-frame` (JSON: the page, the screens this person may
   open, the rail's visibility flags and first counts, the account), the screen's stylesheet, and two module scripts —
   `shell.js` and the screen's — which load side by side. No inline script runs; the JSON block is not executable.
2. **The shell** (`web/src/shell/Shell.tsx`) draws the frame with the same markup and classes `console.css` already
   styles, keeps the counts and the 🔔's open state, and draws the current screen under the frame inside an error
   boundary. Moving swaps the screen by a key (the existing rules unchanged: a listed screen moves in place, anything
   else is a page load).
3. **Screens** register a render function (`defineScreen`/`mountByName`) and are drawn in the shell's tree; the
   bootstrap is read once and handed to each.
4. **The live stream** is a typed module (`shell/live.ts`) with the same behaviour; it reports counts to the shell and
   passes the screens' signals on as `qplay:*` window events, as before.
5. **The 🔔 panel** is a component the shell loads on the first press (its own chunk) and shows while open; the shell
   hides the notice count while it is open. 더보기 reads the 공지 count from the shell's context.
6. **Icons** are generated into `web/src/shell/icons.generated.ts` from `icons.html` (one copy; the server test
   checks it).
7. `shortcuts.js` moves through the shell (`window.qplayNavigate`) when it is there.

## 3. Alternatives

- **Keep the server-drawn frame; move only the inline script into a typed module.** Took the untyped script into the
  type-checker and tests at small cost, and left the navigator's DOM edits and the islands' reach into the frame.
  Recommended in the conversation; not chosen.
- **Server-render the React shell and hydrate it.** Keeps the rail in the first paint, but the server would have to
  render React components from `web/`, which changes both builds.
- **Leave it.**

## 4. Consequences

- On a page load the rail appears with the shell's module, together with the screen, instead of with the HTML. Both
  need the shared React chunk the screen already needed. Not measured.
- The rail's visibility is decided in the browser from flags the server sends; the server still refuses a route by
  the same `needs` (web_auth.md I10), and lists only the screens it would answer.
- The console page has no inline script any more; the CSP still allows `'unsafe-inline'` (web_auth.md I15), now for the
  login page's style alone. Whether to drop it stays the open question it was.
- The frame's rules that the server tests checked in HTML (the rail's rows and who sees them, the counts, the 🔔, the
  account) are checked on the shell in `web/src/shell/Shell.test.tsx`; the attention cases moved to `live.test.ts`.
