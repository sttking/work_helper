# 2nftij. The screen is a subset of the tools, and the agent that carried them is not named — Decision Record

> Date: 2026-12-19
> Decision: What a screen does is a subset of what the tools do, and a write a person is responsible for is a
>   confirmation card the person confirms. This continues the principle of ADR vp4swy and ADR pcz014 without the name
>   they gave it: no agent or tool bundle is called "QuviBot" any more. The tool bundle is the operator tools; the
>   agent is quring's agent.
> Rejected: keeping the name and only retiring the console screen (the 12-17 options a and b: leave it as is, or keep
>   it as the name of the MCP operator-tool bundle) — a name that is kept names a second agent next to quring's, and a
>   bundle name on the MCP surface makes it a contract (UX-I4); inventing a new name for the old one — the principle
>   needs no name, and a new name would be retired in turn.
> Relation: continues ADR vp4swy (QuviBot is the main door of every console operation) and ADR pcz014 (permission
>   settings and fences included) in a form that names no agent. Both stand as the record of what was decided then;
>   neither is edited. Their later partial supersessions (9rtxtt, n98w15, 6wq3pk, qab9fz) apply to the principle as
>   they did.
> 영향 도메인: ui_ux, ui_glossary, quvibot, mcp_server_federation, data_layer

## 1. Context

ADR vp4swy made one agent the main door of every console operation and ADR pcz014 took permission settings and fences
in. The rule that came out of them was written as a fact about that agent: "QuviBot is the door of every console
operation" (UX-I20). Two things have moved since. The operator surface is an MCP tool set any agent reaches through
`/mcp/data` (MSF-I10), so the tools no longer belong to one agent. And quring is the agent product, so a second
agent named for the console is a name for something the product already has.

On 2026-12-17 the CTO decided that "QuviBot" is not kept as a product word, and on 2026-12-19 that the principle is
kept without it (#11338).

## 2. Decision

1. **The principle, in words that name no agent**: every console operation is an operator tool; a screen is optional
   and does only what the tools do — it never holds a capability the tools lack; a write a person is responsible for
   (or one not yet worth leaving to the agent) is a confirmation card, and only the person's confirmation runs it,
   as that person.
2. **No new name.** The tool bundle is called "operator tools", as the spec already calls it. The agent is quring's
   agent. The glossary row for "QuviBot" is removed and the word joins the names not used.
3. **What the name carried stays with the domain that owns it**: the rules of `quvibot.md` that survive (writes go to a
   Branch only and main is a person's merge, Survey, a Conversation Trigger's agent choice, the Suggestion confirmation
   card) move into the spec of the area that holds them, and `quvibot.md` is removed.
4. **Stored names change by the stored-value rules**, not by hand: an enum value or text_store key is converted once
   at startup (DL-A2), a table or sequence by a rename changeset (DL-N3), and a name that outside clients read
   (MCP path, tool and argument names, an installed plug-in's name) keeps the old name as an alias that is only read.
   The `/mcp/quvibot` path is not kept as an alias (CTO, 2026-12-17); servers registered with it and tokens issued for
   it are cut and consent again at `/mcp/data`.

## 3. Why

The value of the principle was never the name. It is that no screen holds a capability an agent cannot reach, because
what only a screen can do is what no agent can check, explain or be held to. Written without the name, the rule
binds the same things and does not depend on which agent carries it.

## 4. Consequences

- **`ui_ux.md`** — UX-I20 is retitled and reworded; UX-I1, UX-I4, UX-I6, UX-C1 and the setting rules that cited the
  name say "operator tool" or "confirmation card". Rule numbers do not change, so citations by number stand.
- **`ui_glossary.md`** — the `QuviBot` row is removed.
- **The rest** — the wording, the code names, the MCP path and the stored values follow in the order set in #11338.

## Appendix

### Where the rules of `quvibot.md` went

`quvibot.md` (ID prefix BOT) is removed. A card keeps no ID across specs, so an old ID maps to its new home here. **Moved** cards took a new ID; **merged** cards were already said by the card named; **retired** cards were about the console conversation's stored session and are gone.

| Old | New | Old | New |
|---|---|---|---|
| BOT-I1 | SV-I27 | BOT-C23 | TR-C7 |
| BOT-I2 | SV-I28 | BOT-C24 | TR-C8 |
| BOT-I5 | UX-I22 | BOT-C25 | FED-C7 |
| BOT-I6 | CTX-I12 | BOT-C27 | MSF-C12 |
| BOT-I7 | OBS-I16 | BOT-C28 | MSF-C13 |
| BOT-I13 | MSF-I15 | BOT-C30 | MSF-C16 (principle: UX-I20) |
| BOT-C3 | CTX-C14 | BOT-C32 | SBX-C4 |
| BOT-C4 | MSF-C15 | BOT-C39 | DOC-C10 |
| BOT-C5 | CTX-C15 | BOT-C41 | DN-C7 |
| BOT-C11 | SL-C16 | BOT-C43 | UX-C3 |
| BOT-C14 | SL-C17 | BOT-C44 | SBX-C3 |
| BOT-C16 | MSF-C14 | BOT-A2 | OBS-A6 |
| BOT-C17 | SL-C18 | BOT-A4 | SG-A10 |
| BOT-C18 | CM-C16 | BOT-A25 | SV-A12 |
| BOT-C19 | CL-I13 | BOT-A27 | SV-A13 |
| BOT-C20 | OBS-C6 | BOT-C21 | TI-C24 |

Merged: BOT-I3 → NR-I1 · BOT-I11 → SV-I2 · BOT-I15 → PL-I11 · BOT-C1 → UX-I20, UX-C3 · BOT-C2 → CTX-A2 · BOT-C6 → CTX-I9 · BOT-C8, C9, C10 → SL-C6 · BOT-C12 → SL-I40 · BOT-C13 → SL-I48, SL-I49 · BOT-C15 → SL-I43 · BOT-C26 → SBX-I1 · BOT-C29 → the `tool-authoring` skill · BOT-A5 → SG-I14, SG-C3 · BOT-A26 → SV-A9 · BOT-A28 → MSF-I2, MSF-I4, MSF-A5, MSF-A6.
Retired: BOT-A3 (no interactive confirm; UX-I20 and MSF-C8 say a card is not a wait) · BOT-A13 (a session's stored Branch; MSF-I2 holds the MCP channel's).
IDs that were already gone before this change (BOT-I4, I8–I10, I12, I14, C7, C22, C31, C33–C38, C40, C42, A1, A6–A12, A14–A24) stay gone; ADRs and `docs/VERSION_DIFF.md` that cite them or any old ID above are frozen and keep the old text.

### Changelog
- **2026-12-19** — Written (#11338).
- **2026-12-19** — Added the table of where `quvibot.md`'s rules went (#11338).
