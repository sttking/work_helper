# r5dm9c. quring carries no company tool: the GitHub connection and relay are removed — Decision Record

> Date: 2026-12-19
> Decision: quring holds no GitHub connection and no GitHub relay. A company's own tool is a service beside quring that is attached as a registered MCP server with the person's server grant, and the container is started on the network and with the image and variables a sandbox profile names. quring keeps only the generic way to attach and run tools.
> Rejected: carrying q-play's relay into quring (ADRs nsdxth, k9vpt8, dczrbs) — quring is a solution delivered to customers, so a path that only one company's GitHub needs is not a customer's; keeping the connection tables and settings row "for later" — nothing would read them and a stored token with no way to revoke it is a liability.
> 영향 도메인: `sandbox` · `github_relay` (retired)

## 1. Context

Issue #11303 asked quring to take over q-play's GitHub relay (ADRs nsdxth, k9vpt8, dczrbs). The instruction was wrong: quring is delivered to customers and nothing that only one company needs belongs in its code. The relay now stands as an independent service of the quring-toolbox repository (its relay, its OAuth authorization server and MCP endpoint, and the `gh`/`git` configuration in the profile images).

## 2. Decision

- The connection (settings row, `/api/github/connection*`, `/api/github/connect/*`, the OAuth client), the relay (listener, door filter, merge guard, relay tokens) and the per-turn `gh`/`git` files are removed from quring-agent and quring-web, with the deployment keys `QUVI_AGENT_GITHUB_*`, `QUVI_AGENT_RELAY_*` and `QUVI_AGENT_SANDBOX_RELAY_CA`.
- The spec `github_relay.md` (prefix `GHR`) is retired and its numbers are not reused. SBX-I14 and SBX-I15 speak of tool servers and of what the agent itself sets, without a company's tool.
- The standard sandbox image no longer carries `gh`; a deployer's profile image does.
- What stays is general: the MCP server registry and the person's server grant, the sandbox profile, the network a container attaches to, and the label that names a container's conversation.

## 3. Why

A solution sold to many customers cannot hold one company's GitHub path: the next customer would inherit a connection screen, keys and tables it never asked for, and a relay that must be kept secure in every deployment.

## 4. Consequences

- **`sandbox.md`** — SBX-I14 (a closed list of internal destinations: tool servers the deployment names, and the package mirror), SBX-I15 (the names a profile may not take: the workspace, the docker client, the product's own).
- **`github_relay.md`** — retired.

## Appendix

### Changelog
- **2026-12-19** — Written (#11342).
