# 6wq3pk. Inquiry purpose stays off QuviBot — its settings and its record are on their screens only — Decision Record

⚠️ **Partially superseded by ADR [n4t8wz](n4t8wz-inquiry-purpose-record-is-read-by-quvibot.md)** (2026-12-17) — §2.2: QuviBot now reads the record of choices with `ReadInquiryPurposes`. §2.1 stands: the settings are on the Settings screen only.

> Date: 2026-12-05
> Decision: The inquiry purpose settings are written on the Settings screen's Chat UI tab only, and the record of
>   choices is read on its own screen only. QuviBot has no setting area for them and no read of the record.
> Rejected: the settings as a QuviBot setting area (ADR pcz014 §2.2) — they customize what the chat screen asks
>   people, not curation work QuviBot does, so the area only added a name the agent never has to choose; the record as
>   a QuviBot read (adding the purpose to ListWorkflows) — no curation task needs it, and the audit read that does is
>   the record screen's.
> Relation: partially supersedes ADR pcz014 (§2.2, inquiry purpose settings only).
> 영향 도메인: inquiry_purpose, ui_ux, quvibot

## 1. Context

ADR pcz014 put every console screen operation on QuviBot and named the inquiry purpose settings among the permission
settings that go out by card like any other. They became a setting area of `GetSettings`/`EditSettings`. Whether
QuviBot should also read the record of choices stayed open (IP-C1). Looking at both again, the inquiry purpose is a
setting of the chat screen — whether it asks people for a purpose, which purposes it offers — set beside the chat
screen's other settings, and the record is an audit read for the people who review it.

## 2. Decision

1. **The settings are on the Settings screen only.** The Chat UI tab's Inquiry purpose section and its save are
   unchanged; QuviBot has no setting area for them, so `GetSettings` does not list one and `EditSettings` refuses the
   name as an unknown area.
2. **The record is on its own screen only.** QuviBot does not read the choices or the questions under them.

## 3. Why

A QuviBot name earns its place when the agent has something to decide with it while working a Semantic Layer and its
context. Choosing what the chat screen asks people is a product customization an operator makes once, on the screen
that holds the chat screen's other questions; it is not part of the work QuviBot exists for, and its name rode every
settings read for no task that needed it (UX-I5). The reasoning of pcz014 still holds for permission settings in
general — the card guards nothing less than the screen — so this is not a return to keeping permission settings off
QuviBot, only a judgment that this one is not QuviBot's work.

## 4. Consequences

- **`inquiry_purpose.md`** — IP-A2 places the settings and the record on their screens only; the IP-C1 open question
  closes as "screen only".
- **`ui_ux.md`** — UX-I20's exceptions become a short list of decided cases: Semantic Layer file import and export
  (ADR n98w15) and the inquiry purpose.
- **`quvibot.md`** — unchanged: neither BOT-C43 nor BOT-I13 named the inquiry purpose.

## 5. Intended asymmetries / exceptions

- The Settings screen offers a setting QuviBot does not, against UX-I20's "a screen offers nothing QuviBot does not".
  The other permission settings stay areas.

## Appendix

### Changelog
- **2026-12-05** — Written.
