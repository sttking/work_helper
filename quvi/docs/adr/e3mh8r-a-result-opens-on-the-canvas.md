# e3mh8r. A result opens on the canvas, not in a tab — Decision Record

> Partly superseded 2026-11-07 by [m3xq7t](m3xq7t-an-html-results-open-is-the-browser.md): an HTML result's 열기 runs it in the browser instead of drawing it on the canvas. A document's and an image's stand, and so does the rest.

> Date: 2026-11-07
> Affects: `../spec/console_chat.md` (I41) · `../spec/canvas.md` (§4) · `server/src/modules/canvas/CanvasService.ts` · `server/src/controllers/{canvas,web-chat}.controller.ts` · `web/src/chat/composer.tsx`

## 0. Summary / TL;DR

A result chip's **열기** opens the file **on the canvas**: an HTML file or a document is drawn as a source — its text can
be changed in place — and an image is shown as it is, as the canvas item named by the file; the panel turns to the
canvas tab. The new-tab opening of an HTML result is gone; every result is otherwise a download, as before.

## 1. Context

An HTML result used to open in a new tab,
locked, because the canvas could then only show images. Once the canvas drew a source itself, the tab was the weaker place:
a still page apart from the conversation, a window of its own in the desktop app. "이제는 캔버스에서 열리면 되는 거
아닌가" (2026-11-07).

## 2. Decision

1. 열기 is on a result chip whose file is HTML, a document the canvas draws, or a PNG, JPEG or WebP image
   (decided 2026-11-07); it draws the file on the canvas and turns the panel to it.
2. The new tab is dropped (decided 2026-11-07): the output route is always a download again. docmill's archive keeps
   its locked inline opening.
3. It is the person's act, so it works whether or not the conversation's setup picked the canvas — that pick is the
   agent's tool.
4. It opens the file as it is now in the chip's conversation; a chip of an ended session says so.

## 3. Alternatives

- **Keep the tab beside the canvas** — offered; not chosen (decision 2).
- **HTML only, or HTML and documents** — the narrower choices offered.

## 4. Consequences

- An HTML result's scripts never run anywhere in the console — on the canvas it is shots.
- Opening a document takes LibreOffice's start, a few seconds; the button says so while it works.
- A file rewritten since the chip opens as it is now, not as the chip was.
