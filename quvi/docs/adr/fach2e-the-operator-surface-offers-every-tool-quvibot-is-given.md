# fach2e. The operator surface offers every tool QuviBot is given; a deployment keeps tools off with Tool Policy — Decision Record

> **Partially superseded** by ADR [q0o6ui](q0o6ui-on-mcp-a-person-decides-through-the-client-by-a-round-trip-not-a-stream.md):
> a tool whose effect is a card now asks the person through the client instead of raising no card. The rest stands.

> Date: 2026-11-26
> Decision: the MCP operator surface (`quvi-bot`) offers every tool the operator's QuviBot is wired with, external MCP
>   Servers' tools included. No list in code narrows it; a deployment hides or conditions a tool with its surface Tool
>   Policy. A tool that needs a screen works through the calling agent or says it cannot act here.
> Rejected: a list in code for this surface — every new QuviBot tool became an MCP decision by whoever wrote the code, and
>   a deployment could not change it; keeping external MCP Servers' tools off — the same person calls them under the same
>   grant in the console, so the boundary does not change, and 0077's concern was a tool leaking unseen, which a visible,
>   hideable row answers; taking `AskUserQuestion` and `CreateBranch` off — the calling agent can put the question to the
>   person, and an agent that opens a Branch is as in the browser.
> 영향 도메인: mcp_server_forward · mcp_fuse · ui_ux
> 관계: partially supersedes ADR [0077](0077-mcp-forward-surfaces-per-path-and-alchemist-exposure.md) §3 (the
>   allow-list closing the reverse pass-through on the operator surface). The per-path surface split stands.

## 1. Context

`McpServerToolService` held the operator surface's read and write lists in code. `Skill`, the Suggestion, Issue, Branch and
Pull Request tools never reached MCP, and the Decision Training tools of #7980 were about to miss it too. Whether a tool goes
out was decided by whoever added it, and a deployment had no way to change that. ADR 0077 had put the list there to stop the
handler that passes calls on to external MCP Servers from leaking onto the surface unseen.

## 2. Decision

- The operator surface is QuviBot's seat: its catalog is the QUVI_BOT node's wiring narrowed by the operator's role, as in
  the console, external MCP Servers' tools included under that person's grant.
- A deployment keeps a tool off by hiding or conditioning `quvi:<tool>` in MCP Gateway; every tool QuviBot can be wired with
  has a row there.
- A tool that talks to the person returns to the calling agent, which talks to them (`AskUserQuestion`). A tool whose effect
  is a card a person presses raises no card and says so. `CreateBranch` on a main pin opens the Branch and moves the
  session's pin to it; moving to another Branch stays the person's `branch` prompt.

## 3. Why

The permission boundary is the person's, and it does not change with the door: the console and MCP run the same tools for the
same person under the same grants. What 0077 guarded against was a tool reaching outside agents without anyone choosing it;
listing every tool in MCP Gateway, where a deployment sees and hides it, answers that without a list in code. mcp-fuse is an
optional server a solution may put in front, not a reason for QUVI to narrow its own surface.

## 4. Consequences

- **`mcp_server_forward.md`** — MSF-C2 (the catalog), MSF-I9 (`CreateBranch` opens, the prompt moves), MSF-I10 (each surface
  from its own node), MSF-I11 (the list can change; read again at connect), MSF-ID13 (operator-surface tools can be hidden),
  MSF-A2 (no scoped responses; a whole tool can be kept off).
- **`mcp_fuse.md`** — the reasons it is a separate server no longer lean on 0077's ban.
- **`ui_ux.md`** — UX-I4: the product decides candidates on the data surface only.

## Appendix

### Changelog
- **2026-11-26** — Written with #7981.
