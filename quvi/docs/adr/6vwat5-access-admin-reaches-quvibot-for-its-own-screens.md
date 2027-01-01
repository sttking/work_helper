# 6vwat5. Access Admin reaches QuviBot for its own screens — Decision Record

> Date: 2026-12-04
> Decision: The QuviBot floor is curation readers and Access Admin. A person holding Access Admin and no curation
>   reader's role gets the tools of the screens Access Admin opens only: the permission setting areas and the reads of
>   Users, Audit Log and Resources Version.
> Rejected: keeping Access Admin off QuviBot and on the screens — it leaves the one role that owns the Users screen
>   without the door every screen operation now has (ADR pcz014), so the permission setting cards would serve only
>   people who hold Access Admin beside another role.
> 영향 도메인: quvibot, tui, mcp_server_forward, auth_and_roles

## 1. Context

ADR pcz014 put every screen operation on QuviBot, permission settings included. QuviBot, however, worked only for
curation readers (BOT-I13 row 1), and Access Admin is not one: it is kept apart from the people who work with the
Semantic Layer and Universes (AR-I1). The operations ADR pcz014 brought to QuviBot for permission settings were
therefore out of reach of the role whose screens they are.

## 2. Decision

1. **Access Admin is on the QuviBot floor** — the console, the MCP management surface and the screen door alike.
2. **Alone, it loads only its own screens' tools.** A person holding Access Admin and no curation reader's role gets
   the permission setting areas and the reads of the screens Access Admin opens (Users, Audit Log, Resources Version),
   not the reads and words other rows give to curation readers.
3. No new gate is added: each card runs with the confirming person's roles, as ADR pcz014 decided.

## 3. Why

With a person confirming every write, there is nothing QuviBot cannot do that the same person could do on the screen
(CTO, 2026-12-04). Keeping Access Admin off QuviBot protected nothing its screens do not already decide. Loading only
its own screens' tools keeps AR-I1's split between who gives a role and who works with it: a conversation does not give
an Access Admin a read of the Semantic Layer or the Issues that its screens never gave.

## 4. Consequences

- **`quvibot.md`** — BOT-I13 row 1 admits Access Admin; a new row 2 limits a person holding only Access Admin to its own
  screens' tools.
- **`tui.md`** — TUI-I6-S row 1 includes Access Admin.
- **`mcp_server_forward.md`** — MSF-I5b's floor includes Access Admin.
- **`auth_and_roles.md`** — AR-C5, AR-C11 and AR-C13 name the QuviBot floor as curation readers and Access Admin.

## Appendix

### Changelog
- **2026-12-04** — Written (daquv-core/quvi#9046).
