# agkq0k. The PC body is one column up to 1360px wide on every screen — Decision Record

> Date: 2026-10-01
> Affects: `../spec/ui_ux.md` (I6) · `../console_components.md` (§2, §10) · `server/resources/static/css/console.css` (`.wrap`) · `web/src/gateway/queue.css` · `web/src/audit/audit.css` · `web/src/versiondiff/VersionDiff.css`

## 0. Summary / TL;DR

- On a PC (≥900px) every console screen's body is one centered column at most **1360px** wide, up from 900px.
- The per-screen widths go: `.wrap.wide` (1360px, defined but used by no screen), the gateway queue's and the audit
  log's 1280px and the version diff's 1000px. A screen no longer sets its own width.
- The chat screen is unchanged: it fills the width beside the rail (`ui_ux.md`, "Intended asymmetry").

## 1. Context

The 900px column came with the PC frame (2026-09-17, I6), chosen against the phone frame stretched wide. Beside the
chat screen, which uses the whole width, the other screens read as cramped — on a 1920px monitor the space beside the
200px rail is about 1720px and the column's content used 836px of it (2026-10-01, on 클로드 사용량). Three screens
had already widened themselves one by one, each to its own number.

## 2. Decision

`.wrap` is `max-width: 1360px` at ≥900px, with the 32px side padding as before; the content is 1296px at most. The
number was chosen from 1200 · 1360 · 1600 on 2026-10-01: a cap was wanted (an unbounded line on a wide monitor
reads badly), and 1360 nearly fills a 1920px monitor while a wider one centers it.

## 3. Alternatives

- **No cap, like the chat screen** — a single list row would run the whole width of a wide monitor; a cap was
  wanted.
- **1600px** — on 1920 about the same as the chat screen, but long lines on a wide monitor.
- **1200px** — still visibly narrower than the chat screen on 1920.
- **Widen screen by screen (`.wrap.wide`)** — that is how three screens drifted to three numbers; one width is simpler.

## 4. Consequences

- Single-list screens (알림, 문서 and the like) get long rows on a PC. The PC density values (I6) are unchanged.
- A screen that wants a narrower reading width now has to ask for it; none does today.
