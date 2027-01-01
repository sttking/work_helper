# fx2m7q. console screens move without a page load: the frame stays, the screen is swapped — Decision Record

> Partly superseded 2026-10-02 by [6u31zv](6u31zv-the-console-shell-is-react.md): §2 (1)–(3) — the frame is a React shell, which lists the screens in `#console-frame` and moves between them itself; `nav.js` and the server-drawn rail are gone. The rules of moving (§2 (3)–(6)) stand.
> Date: 2026-10-02
> Affects: `../spec/ui_ux.md` (I12) · `server/src/console/frame.ts` · `server/src/controllers/island-page.controller.ts` · `web/src/islands/nav.ts` (new) · `web/src/lib/island.tsx` · `web/src/islands/{webchat,gateway-queue,bell}.tsx` · `web/src/chat/realtime.ts` · `web/vite.config.ts`

## 0. Summary / TL;DR

The first console page of a visit is still drawn whole by the server. From then, a click on a link to another console
screen this person may open, and back/forward between two screens, swap only the screen: the old island is unmounted
(its clean-ups stop its timers and streams), a fresh `<main>` takes the new one, and the frame's title, back arrow and
lit rail/tab row follow. The frame, the live stream (`/events`), the bell and the console bootstrap stay for as long as
the document lives. Anything the navigator cannot do in place becomes an ordinary page load, so the server stays the
one that answers and refuses. Asked for in a conversation on 2026-10-02 ("spa 전환").

## 1. Context

Every move between console screens was a page load: the server drew the frame and computed the rail's
values, the browser re-ran the scripts, the island asked `/console/bootstrap` again, the live stream reconnected, and
only then did the screen ask for its own data. The rail and tabs were cut at each move. The case that raised it was
going from the chat to the issue assignment screen.

The decision that made every move a page load rejected a persistent shell as "the full SPA #621 decided against". The ruling it cites is a comment on #624,
posted under `daquv-hajkim`, whose reason was that a full SPA "would demand a JSON endpoint for all ~34 controllers
at once; islands do not". By then every console screen was an island reading its own JSON endpoint, so that reason no
longer held. In the same conversation it turned out that ruling had never been made.

An earlier body swap had failed for islands because a module runs once: re-inserting an island's script does not
mount it again.

## 2. Decision

1. **The frame stays server-drawn.** The rail's rows, their visibility and the first screen are as before. The page
   carries the screens this person may open (`#console-pages`, the same `needs` rule that answers the route), and
   `nav.js`, loaded before the screen's own module.
2. **A screen registers how it mounts** (`defineScreen` in `lib/island`). Loading its module the first time mounts it,
   as on a page load; a later visit asks the registry. The registry lives in the one chunk every entry shares.
3. **The navigator** takes a plain left click on a same-origin link whose path is one of those screens, and
   back/forward to such a path. It unmounts the old screen first and at once, puts a fresh `<main>` in its place (the
   chat's `.chat-frame` when the screen fills the height), updates the address, the title, the top bar's back arrow or
   logo, the lit row and `body[data-page]`, then loads the screen's stylesheet and mounts it. Back/forward within one
   screen (`?issue=…`, a wizard step) is that screen's own; only the frame follows.
4. **Everything else is a page load:** a path that is not one of those screens, a click with a modifier or a target,
   a form, a same-address link, and a screen whose module or stylesheet will not load (a deploy replaced the build
   under the page).
5. **What a page load used to do for the screen left behind is done on leaving it:** the chat says it is no longer
   in front (it said so on `pagehide`, which a swap does not fire), the bell's panel closes on arriving at another
   screen, and the live script reads the current screen and title at each update instead of once.
6. The console bootstrap is read once per document and shared by the screens mounted in it; a failed read is not kept.

## 3. Alternatives

- **A React shell holding the rail and tabs, screens as routes.** For moving it gives nothing more: what made a move
  slow was loading the document, and swapping only the screen removes that whoever draws the rail. What it would give
  is code — the frame's ~150-line live script kept as a string in `frame.ts`, the navigator's DOM edits (title, back
  arrow, `.on`) and the bell's wiring to the frame's buttons would become React state — at the cost of rewriting the
  frame, sending the rail's visibility flags in the bootstrap, and either drawing the rail on the server as well or
  painting a page's first screen without it until the script runs. Not taken here; a separate decision if wanted.
- **Keep page loads, make them cheaper.** An earlier decision already took the GitHub counts off the page; the scripts, the
  bootstrap, the stream's reconnect and the cut rail remain on every move.
- **Keep the chat and the PR routing board as page loads** (their `data-no-nav` once meant that). The case
  that raised this was leaving the chat; both unmount cleanly, so they move like the rest. `data-no-nav` stays a marker.

## 4. Consequences

- A move costs the new screen's data request (and, on its first visit, its module and stylesheet), not a document.
- A document can live long: after a deploy it keeps the old scripts until a page load. A screen not yet visited loads
  from the new build or, if its old file is gone, by a page load.
- The server's per-screen refusal runs on a page load only. A swap reaches only the screens the page listed for this
  person, by the same rule, and each screen's data endpoint keeps its own check.
- Not measured: how much time a move saves.
- Not done here: keeping a screen's data across moves (a screen asks for it again each time it mounts).
