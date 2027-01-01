# pcz014. QuviBot is the door of every screen operation, permission settings and fences included — Decision Record

> ⚠️ **Partially superseded by ADR [9rtxtt](9rtxtt-the-tool-count-is-a-cost-one-screen-one-read-one-write.md)** (2026-12-04) — §2.3: an operation whose question differs no longer gets its own tool; it joins the tool that already reaches its screen as a `view` or `op`, and a setting screen's records and buttons are its area's. §2.1, §2.2 and §2.4 stand.

> ⚠️ **Partially superseded by ADR [n98w15](n98w15-semantic-layer-file-import-and-export-stay-on-the-screen.md)** (2026-12-05) — §2.1: Semantic Layer file import and export are not on QuviBot; they stay on the screen. §2.1 stands for every other screen operation, and §2.2 and §2.4 stand.

> ⚠️ **Partially superseded by ADR [6wq3pk](6wq3pk-inquiry-purpose-stays-off-quvibot.md)** (2026-12-05) — §2.2: inquiry purpose settings are not on QuviBot; they are written on the Settings screen only, and QuviBot does not read the record of choices. §2.2 stands for every other permission setting and fence, and §2.1 (with ADR n98w15's exception) and §2.4 stand.

> ⚠️ **Partially superseded by ADR [qab9fz](qab9fz-on-mcp-a-secret-card-opens-as-a-quvi-page-the-client-links-to.md)** (2026-12-06) — §2.4's MCP sentence: the MCP surface issues a secret too, shown to the person on a QUVI page the client links to, never through the client. The rest of §2.4 stands.

> Date: 2026-12-04
> Decision: Every operation on a console screen is also on QuviBot, as a tool or, for a write, as a confirmation card
>   that runs with the roles of the person who confirms it. No operation is kept screen-only on purpose: permission
>   settings and the fences agents work inside go out like every other setting. A secret the operation issues is shown
>   to the person on the card only.
> Rejected: keeping permission settings and fences screen-only (ADR vp4swy §2.3, ADR 8gqjgu §2.4) — the person on the
>   screen and the person on the card are the same person with the same roles, so the exception guarded nothing the
>   card does not, and it left QuviBot unable to help with the operations people find hardest; a second holder of the
>   role confirming a card that widens a conversation's reach, or the confirming person signing in again — each adds a
>   permission the screen never asks for, a second approver does not exist in a deployment with one admin, and a
>   deployment that signs people in by pre-authenticated headers has no password to ask again.
> Relation: partially supersedes ADR vp4swy (§2.3) and ADR 8gqjgu (§2.4).
> 영향 도메인: ui_ux, quvibot, secret_at_rest, semantic_layer, universe, inquiry_purpose, list_folder, db_connection,
>   conversation_trigger, notification, agent_custom_context, context

## 1. Context

ADR vp4swy made QuviBot the main door of every console operation and kept one exception, permission settings, on the
reasoning that the tools QuviBot loads follow the roles of the person it works for (BOT-I13), so a conversation that
changed roles could widen what it reaches. ADR 8gqjgu added the fences agents work inside (Query Guard, the MCP
Gateway's Guardrail, the switch that refuses statements outside the semantic schema, the Trigger limits, the
Notification guardrails, the Anomaly Watch floor) on the reasoning that the agent raising a card may be the one
misled, and that a person confirming a card that loosens the agent's own limits is the weakest point.

Around those two exceptions more screen-only operations had settled, each with its own reason: opening and
withdrawing a Pull Request and moving a session to an existing Branch (BOT-I2), node tool placement and pipeline tags
(UX-A7), the Prospector overlay and default (UX-A9), inquiry purpose settings (IP-A2), list folders (LF-C2), Code
Mapping collection runs and JSON import (BOT-C18), Drift Watch's Run now and Ignore (UX-A12), the Execute as subject
setting (DB-C9), the Trigger call key, the Notification test send, and on QuviBot's own reach: node wiring, Tool
Tuning and turning custom context on or off and moving it between nodes (BOT-I15, ACC-C4). Each left QuviBot unable to finish a job a person
had asked it to do.

## 2. Decision

1. **Every screen operation is on QuviBot.** A read is a tool. A write is a tool, or a confirmation card when a person
   is responsible for it (UX-I6); the card runs on the screen's core path with the confirming person's roles. A screen
   stays optional and offers nothing QuviBot does not.
2. **No exception for permission settings or fences.** Users and roles, Signup Codes, API Keys, Access Rules and
   Masking, inquiry purpose settings, Execute as subject, and every fence are written by card like any other setting,
   and read by tool. The person's roles are the gate on the card exactly as on the screen; no second approver and no
   new sign-in step is added. An approval step a screen already has stays on the card (BOT-C43).
3. **Operations that share a question, input and result share one tool** (UX-I5). A screen's settings are an area of
   `GetSettings`/`EditSettings`; an operation whose question differs gets its own tool.
4. **An issued secret reaches the person only.** A value the operation issues (an API Key, a Signup Code, a Trigger
   call key) is shown to the person on the card after confirming, and is in no tool result, refusal, log, record or
   conversation. A channel whose client would carry it (the MCP forward surface) does not issue it. This mirrors the
   typed secret of SEC-I8.

## 3. Why

The card already answered who decides: the agent prepares, a person confirms, as that person. Permission settings and
fences were kept off because a conversation could widen its own reach, but a person on the screen holding the same
roles can do exactly the same thing, and the card shows what changes before it runs. The exception protected nothing
that the person's roles do not already decide, and it cost QuviBot the operations where reading and preparing help
most.

A second approver or re-authentication was weighed for the widening direction and refused: it invents a permission the
screen does not ask for, so the same act would be judged differently per door (UX-I2); it cannot be met where one admin
runs the deployment; and pre-authenticated header sign-in has no password quvi could ask for.

The issued secret is the one thing the card cannot simply copy from the screen, because the screen shows it in a
response the agent would read. Showing it on the card only keeps the rule SEC-I8 set for typed secrets: the agent does
not need a value to make the operation happen.

## 4. Consequences

- **`ui_ux.md`** — UX-I20 drops the permission and fence rows. UX-A7, UX-A9, UX-A10, UX-A12 and UX-A13 put their
  operations on QuviBot beside the screen. The open question on Access Rules and Masking closes: both are on QuviBot.
- **`quvibot.md`** — BOT-I2 gives QuviBot cards for moving a session to an existing Branch, opening and withdrawing a
  Pull Request, and closing and reopening a Branch outside one. BOT-C1, BOT-C18 and BOT-C43 drop their screen-only
  parts; BOT-I13 row 2 follows each area's screen roles.
- **`agent_custom_context.md`, `context.md`** — ACC-C4, ACC-C6 and CTX-I9: turning custom context on or off, its
  placement, others' personal context and node wiring are cards a person confirms; BOT-I15 and BOT-C2 follow.
- **`secret_at_rest.md`** — SEC-I9: a secret a QuviBot card issues is shown to the person only.
- **`semantic_layer.md`, `universe.md`** — SL-I69 and UNI-I9: the switch changes on a card or the screen, both
  confirming before allow.
- **`inquiry_purpose.md`** IP-A2, **`list_folder.md`** LF-C2, **`db_connection.md`** DB-C9,
  **`conversation_trigger.md`**, **`notification.md`** — their screen-only sentences say the card instead.

## Appendix

### Changelog
- **2026-12-04** — Written (daquv-core/quvi#9042).
