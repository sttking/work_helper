# m3xq7t. An HTML result's 열기 is the browser — Decision Record

> ⚠️ **Partially superseded by ADR [m91kyk](m91kyk-the-desktop-app-has-no-browser-of-its-own.md)** (2026-12-26) — §0's "in the desktop app's browser beside the conversation": the desktop app has no browser of its own. The rest is untouched by that decision.

> Date: 2026-11-07
> Affects: partly supersedes [e3mh8r](e3mh8r-a-result-opens-on-the-canvas.md) §2 (1) · `../spec/console_chat.md` (I41) · `../spec/canvas.md` (§4) · `web/src/chat/composer.tsx`

## 0. Summary / TL;DR

A result chip of an HTML file has **one** button, **열기**, and it runs the file as a page — in the desktop app's
browser beside the conversation, else in a new tab, at the run link of an hour. The chip no longer draws it on the canvas,
and the separate 실행 is gone. A document's and an image's 열기 still open on the canvas.

## 1. Context

Until now an HTML chip had two buttons: 열기 drew shots of the page on the canvas, 실행 ran it. Pressing 열기, the
person expected the page itself and could click nothing on the shots: "output html 옆에 'open' 버튼은 왜 있는지
모르겠어 … 'open'을 했을 때 브라우저에서 열리면 좋겠어" (2026-11-07). Only HTML had the pair; every other file had 열기
alone.

## 2. Decision

1. An HTML result chip's 열기 runs the file as a page, as 실행 did (decided 2026-11-07); 실행 is removed from the chip.
2. Drawing an HTML file on the canvas stays: the agent shows it there with `canvas_show`, and the canvas item keeps
   브라우저에서 실행. The canvas's open route still takes an HTML file; the chip no longer calls it for one.

## 3. Alternatives

- **Keep both, renamed** (e.g. 캔버스 · 브라우저) — still two choices on one chip for what the person reads as one act.
- **열기 on the canvas, 실행 kept** — what was there; the page's own behaviour is what a person opens an HTML result
  for.

## 4. Consequences

- Pointing at an HTML result, leaving memos on it and changing its text in place start from the agent's showing it on
  the canvas, not from the chip.
- An HTML file of several files (its own css and js) still does not run this way — a preview does that.
