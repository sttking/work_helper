# q8v3hn. An operator can hide a data-surface tool — Decision Record

> Date: 2026-11-11
> Decision: the operator can hide any candidate tool of the data surface (`quvi-data`). A hidden tool leaves `tools/list` and
> `tools/call` for it is refused for everyone. It is stored as a flag on the tool's surface policy in Tool Policy, set on the
> MCP Gateway's Tool Policy tab.
> Rejected: a per-node wiring switch on the Orchestrator — the Orchestrator is a client of the surface, so its wiring does not
> hold data tools (MSF-IO5) · a separate exposure store beside Tool Policy — a second place to version, restore and keep in
> step with surface policy names · a "deny all" switch on Tool Policy — it would be the same flag without the keep-conditions
> behaviour, and Tool Policy answers to whom, not whether · exposure per client (Orchestrator vs outside agent) — the token
> carries the person's attributes only, so it needs a new token claim and a policy axis; left for a later decision.
> 영향 도메인: mcp_server_forward

## 1. Context

The data surface offers a fixed set of candidate tools (MSF-ID8): `AskData`, the lookup tools, `ExecuteSql` and the Data
Endpoint and notification tools. The set is decided in code. An operator could decide *to whom* a tool is open (Tool Policy,
AR-I13) but not *whether* the surface offers it. "No one may call `ExecuteSql` directly, only `AskData`" was reachable only by
naming a role nobody holds, because a policy with no conditions means anyone.

chat's Orchestrator is a client of the same surface (MSF-IO1) and sees every tool the surface lists to that person (MSF-IO6),
so a deployment that wants its Orchestrator to hand questions to `AskData` and not write SQL itself had no way to say so.

## 2. Decision

- A candidate tool of the data surface can be hidden. Hidden means the surface does not list it and refuses a call to it, for
  everyone, including a person its Tool Policy names.
- Hiding is a flag on the tool's surface policy (`quvi-data:<tool>`). The conditions on that policy are kept while hidden and
  apply again when the tool is shown.
- Only the surface's own candidates can be hidden. The gateway refuses the flag on any other name.
- Hiding binds the surface and every client of it alike. quvi's own query agent, which uses a tool of the same name through its
  node, is not affected (a surface policy never applied there).
- The control sits on the MCP Gateway's Tool Policy tab as an "Exposed" switch on the surface's rows. The Orchestrator node's
  read-only row follows.

## 3. Why

Tool Policy is already the one place that judges a tool call and already keys a policy by surface, so exposure rides on it:
history, rollback and the audit of refused calls come with it, and nothing new is stored. Keeping the old conditions makes
hiding reversible. Splitting by client is the larger change (a token claim plus a policy axis) and one deployment's need does
not justify it before the surface-wide switch has been used.

## 4. Consequences

- **`mcp_server_forward.md`** — MSF-ID13 states the rule; MSF-ID8 and MSF-IO6 point to it.
- Tool Policy history records the flag with the rest of the policy; a restore brings it back.
- Tool Policy documents stored before this change read as nothing hidden.

## 5. Intended asymmetries / exceptions

- Hiding `AskData` is allowed and the screen warns: a surface with no way to hand off a question may read as broken.
- Hiding `ExecuteSql` on the surface does not stop the query agent from running `ExecuteSql` inside quvi.

## Appendix

### Changelog
- **2026-11-11** — Written.
