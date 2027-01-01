# f5w3qc. Personal context is open to everyone unless quring is told otherwise — Decision Record

> Date: 2026-12-28
> Decision: whether people use their own memories and skills is one setting of the quring deployment, on when nothing is saved. It asks for no role and no Universe. The Universe setting of quvi-data is no longer read, an explicit false included.
> Rejected: keeping the Universe setting and reading "no Universe" as on — whether a person's own items load would still hang on a Group nobody connects with it; honouring an explicit false of a Universe — the stored false does not tell a choice from a column default; no switch at all — a deployment that will not have per-person instructions steer answers has no other way to say so
> 관계: replaces the setting ADR [k8r3xd](k8r3xd-quvi-data-does-not-read-a-persons-custom-context.md) §2 left in quvi-data's Universe settings, the default ADR [0113](0113-custom-context-axes-are-owner-and-kind.md) §2 item 5 kept, and the Universe in ADR [gp6tw1](gp6tw1-a-market-for-apps-and-skills-anyone-puts-up-only-pickers-get-it.md) §2 row (7)
> 영향 도메인: agent_custom_context · market · orchestrator_adapter

## 1. Context

A person's own memories and skills followed `agentContextEnabled` of their default Universe, off when the Universe did not
set it, could not be read, or did not exist. On a deployment whose accounts reach no Universe it was off for everybody, System
Admins included, and the tool that opens the items refused with "not open to this person's roles", which no role could
change. Nothing was recorded, since the refusal came before the service that audits.

## 2. Decision

- The setting is quring's deployment setting, one for the deployment, on when nothing is saved. A System Admin changes it in
  conversation behind a card (area `personal-context-setting`); there is no screen for it.
- Any usable account reads, registers, edits, turns on and off, places and deletes its own items, and they load into the
  turns it opens. While the setting is off, registering, placing, picking a market Skill and putting one up are refused and
  nothing loads; reading, editing, turning on and off, deleting and restoring stay open.
- quvi-data's `agentContextEnabled` is not read and not carried over, whatever it holds.
- An area that is closed to a person for a reason other than a role says that reason.

## 3. Why

A person's own preferences change that person's answers only, and permissions and row/column filters hold whatever they say
(ACC-I1-S), so there is nothing a role or a Universe has to protect. The default was off so that an upgrade alone would not
change answers; with the setting on, a person's answers change only by what they themselves register or once registered.

An explicit false is not honoured because it is not evidence of a choice. The column the value was moved from was added with
the default 0, and that 0 was copied to the Universe and then to its version, so a deployment that never looked at the
setting holds the same false as one that chose it. Guessing would keep the silent closing this decision removes. A
deployment that wants it off says so once, in the setting that now decides.

## 4. Consequences

- **`agent_custom_context.md`** — ACC-I3 changes its default and its owner; ACC-I20, ACC-I25, ACC-I27 and ACC-A8 follow.
- **`market.md`** — MKT-I1 and MKT-I10 name the deployment's setting.
- **`orchestrator_adapter.md`** — AGH-I35 states what a closed area's refusal says.
- On upgrade, items that a Universe's setting kept from loading load again. A deployment that relied on it turns the new
  setting off.

## 5. Intended asymmetries / exceptions

- quvi-data still stores `agentContextEnabled` and shows it among its settings, and nothing reads it. Taking it out of
  quvi-data is separate work.

## Appendix

### Changelog
- **2026-12-28** — Written.
