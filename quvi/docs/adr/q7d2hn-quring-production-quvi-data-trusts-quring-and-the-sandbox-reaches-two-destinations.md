# q7d2hn. quring's production box runs quvi-data that trusts quring's issuer, and its sandbox reaches two destinations — Decision Record

> Date: 2026-12-19
> Decision: (1) In a deployment without web_quvi, quvi-data accepts quring as its trusted issuer and the front routes quvi-data's MCP paths apart from quring's. (2) A sandbox on its own box reaches a closed list of two internal destinations, the relay and the package mirror, each one address and one port; the relay is a listener of its own. (3) Every image the deployment pulls is annotated with the digest its build pushed, and the agent image carries a docker client and an ssh client.
> Rejected: running web_quvi in the quring box so that quvi-data keeps its own consent screen — it is a fifth unit that is going away; quvi-data on a host of its own — the boxes were not sized for it; opening the agent's API port to the sandbox — it carries the issuer and admin doors; public egress from the sandbox for the model providers — no code needs it yet and the providers' addresses move
> 영향 도메인: `deployment` · `sandbox` · `github_relay`

## 1. Context

control-plane deploys quring on three boxes by its own Ansible, by image digest (control-plane `adr/fadcrk`). Its deploy asked quvi five things, and three of them are decisions, not edits:

- **quvi-data's place in a quring box.** quring-agent runs on quvi-data's meta database and does not start without quvi-data's tables, so the app box runs the database, quvi-data, quring-agent and quring-web. The reference compose for quring registers quvi-data on quring as an MCP Server whose grant a person gives at quvi-data's own authorization server. That server's consent screen is web_quvi's, and this box has no web_quvi. Nothing says either who routes `/mcp/*` or how it avoids quring's own `/oauth/*`.
- **What a sandbox may reach.** control-plane's wall on the sandbox box is a default deny with no exception, because the sandbox spec said only "no network" and left the relay's path "not decided". An exception is an address and a port, internal, and never one of the app's own listeners (the wall refuses 22, 2375, 2376, 5432, 8020 and 8199 by construction).
- **The agent image could not drive a remote docker**: no docker client, no ssh client.

## 2. Decision

1. **quvi-data trusts quring.** In a quring deployment without web_quvi, quvi-data's trusted external issuer is quring's public address (keys from quring's key document, the person is the token's subject `sub`, RS256, no provisioning). The registration of quvi-data on quring then reads metadata that names quring and is called with a token quring mints (PID-I36 row 7). The front sends `/mcp/*` and the protected-resource metadata of the surface to quvi-data and every other path to quring-web; it never sends quvi-data its own `/oauth/*`. The at-rest key is the same on both from the first start. (DEP-D25)
2. **The sandbox's list is closed at two.** The relay and the package mirror, each an internal address and a port, kept in the agent's settings and in the sandbox box's wall, and admitted on the destination's box. The relay gets a listener of its own, TLS, serving only the `gh` and `git` paths, so the one port the wall opens carries no other door of the agent. The model providers are not on the list; the self-run loop calls them from the agent, and an orchestrator inside the container adds its provider's path with the change that brings it in. (SBX-I14)
   - the values for the first deployment, for control-plane to declare in its wall: the relay on `quring-app` at `10.178.0.93`, port `8443`; the package mirror on `pkg-mirror` at `10.178.0.44`, port `8080`. A port is the deployment's to move so long as it is not one the wall forbids.
3. **The agent image carries the docker client and an ssh client**, and the home of its user is `/home/appuser`, where the key and the known hosts are mounted. Every image of a main build — `quvi-data`, `quring-agent`, `quring-web`, `quring-agent-sandbox` and `web-quvi` — ends its job with a `release-digest` notice naming the digest that job's own push reported.

## 3. Why

- Identity in quvi-data was moved into quring's one sign-in; a second consent screen for the same person in a box that has no screen for it is a path that cannot be used. quvi-data already reads roles at every call and trusts no claim of a token but the person, so trusting an issuer costs it nothing it does not already guard (PID-C1).
- The wall exists because the container runs code the model wrote. The shortest list that makes `gh` and `git` work is the relay and, for dependencies, the mirror. A relay on the agent's API port cannot be an exception (the wall forbids it) and should not be: that port answers the issuer, the admin screens and the people's API.
- The digest the job's own push printed is the only record a branch push cannot overwrite. Re-reading it from the registry after the push would reopen the race that annotating it closes.

## 4. Consequences

- **`deployment.md`** — DEP-D25 is the shape; DEP-D21's reference compose now passes the sandbox settings and mounts the ssh directory.
- **`sandbox.md`** — SBX-I14 is the list; the open question is narrowed to the provider's path.
- **`github_relay.md`** — GHR-I8 points at SBX-I14; the relay's own listener is what SBX-I14 requires and what the code does not yet have. Until it does, the exception cannot be declared (the relay stays on the agent's API port) and a sandbox on its own box has no way to GitHub.
- Every person who may use quvi-data's tools through quring needs the registered scope's Permission through a Custom Role; nobody has it before an Access Admin grants it.
- The package mirror admits only the other sandbox box today; admitting `quring-sandbox` is a change in control-plane's Terraform.
- Not measured: the whole path from a person's first message to a quvi-data tool call under this trust has not been run on a server. The first start of the box is that test.

## Appendix

### Changelog
- **2026-12-19** — Written.
