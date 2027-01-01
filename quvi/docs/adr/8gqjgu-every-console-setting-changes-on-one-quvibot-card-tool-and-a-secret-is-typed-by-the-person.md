# 8gqjgu. Every console setting changes on one QuviBot card tool, and a secret is typed by the person — Decision Record

⚠️ **Partially superseded by ADR [pcz014](pcz014-quvibot-is-the-door-of-every-screen-operation-permission-settings-and-fences-included.md)** (2026-12-04) — §2.4 and the fence sentence of §3: permission settings and the fences agents work inside are written by card like every other setting. The two setting tools, one row per card and the typed secret (§2.1–2.3) stand.

⚠️ **Partially superseded by ADR [qab9fz](qab9fz-on-mcp-a-secret-card-opens-as-a-quvi-page-the-client-links-to.md)** (2026-12-06) — §2.3's last sentence: the MCP surface takes a secret too, typed by the person on a QUVI page the client links to, never through the client. The rest of §2.3 stands.

⚠️ **Partially superseded by ADR [fhzxrx](fhzxrx-setting-tools-are-one-pair-per-sidebar-bundle-and-pipelines-have-their-own.md)** (2026-12-12) — §2.1: the setting areas are read and changed by one tool pair per sidebar bundle, and Pipelines have their own pair; the Context bundle keeps a tool per screen. One row per card, the press runs it, and the typed secret (§2.2–2.3) stand.

> Date: 2026-11-30
> Decision: QuviBot reads and changes every console setting through the two setting tools it already had — one read,
>   one confirmation card — with the setting area as an argument; each area is a screen's settings on that screen's
>   path and roles. A secret field takes only a marker from the agent, and the person types the value into one console
>   input that travels with the press. Permission settings and the fences agents work inside stay on their screens.
> Rejected: a read tool per feature (one for the QuFeed settings was proposed) — it re-dumped screens and still left the
>   writes on the screens; a read and a write tool per screen — about thirty near-identical tools side by side, where
>   picking the wrong one of two similar tools is the common failure; keeping secret-bearing settings (DB Sources, the
>   mail channel, MCP Servers' secrets) screen-only — it left the operations that most need help off QuviBot, and was
>   only ever "the agent must not see the value", which the person typing it answers.
> 영향 도메인: ui_ux, quvibot, secret_at_rest, conversation_trigger, notification, mcp_event, db_connection, mcp_client,
>   llm_provider, starter_question, semantic_layer

## 1. Context

ADR vp4swy made QuviBot the main door of every console operation and called the specs that still named a screen as
the only outlet drift, to be revised one at a time. The settings were the largest such group: Conversation Triggers,
Notification recipients and conditions, MCP Event conditions, DB Sources, MCP Servers and more were written to on
their screens only, each spec with its own "no agent tool" sentence. A proposal to add a read tool for the QuFeed
settings alone made the shape of the gap plain: what was missing was not one more read but the writes, under a
person's press, for every setting. Several of those settings carry secrets (a DB password, an SMTP password, an OAuth
client secret, a Webhook's secret header), and "the agent must not see it" had been the reason to keep them off.

## 2. Decision

1. **One pair of tools for every setting area.** `GetSettings` reads, `EditSettings` raises a card; an `area` argument
   names the screen's settings. Each area calls that screen's core path with that screen's roles and keeps its approval
   steps. A new area adds an adapter, not a tool. The Settings screen's own values keep their earlier form.
2. **One row per card, the press runs it.** The agent's call changes nothing. The card shows each changed field's
   current and new value; only a person with the area's role gets one, and the press is judged by the presser's roles.
3. **A secret is the person's to type.** Which fields are secret is declared by the area; a value shaped like a secret
   is refused in any other field. The agent passes a marker; the card shows a block per secret field; the person types
   the value into one console input shared by every feature; the value travels with the press beside the card's call
   and is in no result, refusal, log or record. The MCP surface takes no secret.
4. **Two kinds of setting stay on their screens.** Permission settings (as vp4swy decided), and now the fences agents
   work inside: Query Guard, the MCP Gateway's Guardrail, the switch that refuses statements outside the semantic
   schema, the Trigger limits, the Notification guardrails, the Anomaly Watch floor. They are readable, not writable,
   on QuviBot.

## 3. Why

Settings are simple reads and saves; what a person adds is the judgment and the press, which the card already
carries (vp4swy). A tool per screen grows the catalog with every screen and makes neighbours of tools that differ by
one noun. The secret rule follows the outside practice of keeping the value out of the model's reach: a window
outside the agent, the value injected where it is used. A fence is the one write a card does not make safe: the agent
raising the card may be the one misled, and a person pressing a card that loosens the agent's own limits is the
weakest point of the design.

## 4. Consequences

- **`ui_ux.md`** — UX-I20 gains the fence row; UX-A12 (Drift Watch) gains the card.
- **`quvibot.md`** — BOT-C1 row 1 covers every console setting and drops DB Source CRUD from the open row; BOT-C43
  states the two tools and their areas; BOT-I13 loads the setting card for the roles that save settings.
- **`secret_at_rest.md`** — SEC-I8: a secret typed for a QuviBot card never passes through the agent.
- **`conversation_trigger.md`, `notification.md`, `mcp_event.md`, `db_connection.md`, `mcp_client.md`,
  `llm_provider.md`, `starter_question.md`, `semantic_layer.md`** — their "screen only / no agent tool" sentences say
  the card instead, naming what stays screen-only.

## Appendix

### Changelog
- **2026-11-30** — Written.
