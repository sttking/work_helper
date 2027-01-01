# 5qbm2x. A quvi link is a base address, and 알케미스트 is gone — Decision Record

> ⚠️ **Partially superseded by ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)** (2026-12-07) — §2 (1)–(4) as far as a link is an MCP entity: a link no longer carries the two MCP surfaces — each is a registered server at its own address, `<base>/mcp/quvibot` and `<base>/mcp/data`. The link row keeps its base address for the quvi UI 점검 registration, and 알케미스트's removal stands.

> ⚠️ **Partially superseded** (2026-12-06) — "a name, a base address, an API key and an optional quvi version": a quvi link has no API key. The fixed surface paths and 알케미스트's removal stand.

> ⚠️ **Partially superseded by ADR [670ft8](670ft8-a-quvi-link-no-longer-selects-a-memory-by-its-version.md)** (2026-12-07) — "an optional quvi version": a quvi link has no version. The fixed surface paths and 알케미스트's removal stand.

> Date: 2026-11-08
> Affects: `../spec/quvi_link.md` (I2, I7, I17, the registration screen and the relay) · `../spec/ui_glossary.md` (창구) · `server/src/db/entities/quvi-link.ts` · `server/src/modules/quvi/QuviLinkService.ts` · `web/src/quvilink/QuviLink.tsx` · `web/src/chat/setup.tsx` · `web/src/mcp/McpTab.tsx`

## 0. Summary / TL;DR

A quvi link is a name, a base address, an API key and an optional quvi version. Nobody enters a surface path any more:
큐비봇 is the base address + `/mcp` and NL2SQL the base address + `/mcp/data`, both fixed in q-play. The 알케미스트
surface, which no quvi line has any longer, is dropped everywhere — form, setup panel, MCP config and relay.

## 1. Context

Each link had three trailing-path fields pre-filled with main's defaults, so that a person could empty
the surfaces a quvi lacks. Read against quvi's code on 2026-11-08:

| line | 큐비봇 | NL2SQL | 알케미스트 |
|---|---|---|---|
| release/v3.0 | `/mcp` (its only surface) | none | none |
| release/v3.1 | `/mcp/quvibot`, with `/mcp` kept as its alias | `/mcp/data` | none |
| main | as v3.1 | `/mcp/data` | none |

So the 알케미스트 default pointed at a surface no line has, and a form saved as pre-filled attached it anyway. The paths
also left every stored link behind each time quvi moved one — a migration had to move `/mcp/nl2sql` to `/mcp/data`. The
fields made a person re-type defaults and still put the knowledge of quvi's paths in q-play.

## 2. Decision

1. **A link has no path fields.** 큐비봇 = base + `/mcp`, NL2SQL = base + `/mcp/data`, as constants. A prefixed
   deployment (a customer-variant) writes the base address up to the prefix, as before.
2. **큐비봇 uses `/mcp`, not `/mcp/quvibot`** — it is the one path that answers 큐비봇 on v3.0, v3.1 and main.
3. **Both surfaces attach to every link.** On a quvi without NL2SQL (v3.0) only that MCP server fails to connect and its
   tools are absent — decided by the owner on 2026-11-08 over detecting it at registration or a "no data surface" box.
4. **알케미스트 is gone**: no `quvi-alchemist` server, no `alchemist` relay window (a request to it is a 401 like any
   window q-play does not have), no field or label on any screen.
5. **The three path columns stay this deploy.** Nothing reads them; new and edited rows are written with the fixed paths
   so a draining older slot still attaches both surfaces. Dropping them is a later migration (`deploy_runtime.md` I12).

## 3. Alternatives

- **Keep the fields, collapsed behind "경로 직접 지정".** Smaller, but keeps the per-link copy of quvi's paths that went
  stale twice.
- **Probe the surfaces at registration and store what answered.** An unauthenticated probe cannot tell: v3.0 answers
  `/mcp/data` with a 401, not a 404. An authenticated one goes stale when the quvi is upgraded, until someone saves the
  link again.
- **A "no data surface" checkbox.** One more thing to know and get wrong, for one old line.
- **Ask quvi for its surface list.** The right end state, but quvi publishes no such list today (`/mcp-connection` names
  the data surface only, to a signed-in user), and q-play does not change quvi.

## 4. Consequences

- **A stored link whose paths were not the defaults now uses the fixed ones.** A hand-typed `/mcp/nl2sql` (a quvi older
  than quvi#2300) or a prefix written into a path instead of the base address breaks until the base address is fixed.
- **A v3.0 link carries an NL2SQL server that never connects**, and the hint line still calls it attached.
- **If quvi retires the `/mcp` alias**, 큐비봇 moves to `/mcp/quvibot` with one constant — and v3.0 links lose it.
