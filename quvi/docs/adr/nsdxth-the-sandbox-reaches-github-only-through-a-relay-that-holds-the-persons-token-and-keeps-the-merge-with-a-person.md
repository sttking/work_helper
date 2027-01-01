# nsdxth. The sandbox reaches GitHub only through a relay that holds the person's token and keeps the merge with a person — Decision Record

⚠️ **Superseded by ADR [r5dm9c](r5dm9c-quring-carries-no-company-tool-the-github-connection-and-relay-are-removed.md)** (2026-12-19) — whole body; nothing of it remains in quring (the GitHub relay is an independent service of quring-toolbox).

> Date: 2026-12-19
> Decision: `gh` and `git` in a conversation's sandbox are pointed at a relay in the agent. The relay finds the person from a per-turn relay token (written to the sandbox as files, never as environment or arguments), swaps it for the person's own GitHub token and forwards the request. A deployment-wide merge block makes the relay refuse merges and default-branch writes before GitHub. The sandbox keeps no network except one the deployment names, which reaches the relay.
> Rejected: the person's token inside the sandbox (q-play ADR 0041 (1): one escaped container would reach everyone's GitHub); the relay token as an environment value (the Claude sidecar's session outlives a turn, so an environment fixed at open would carry a dead token — files are rewritten each turn); a per-conversation merge switch (a conversation would hold the key to its own block); a tool per GitHub need run by the agent (it ends by re-implementing `gh`).
> 영향 도메인: `github_relay` · `sandbox`

## 1. Context

Issue #11303 moves q-play's GitHub relay (q-play ADR 0041 (2), `github_pr.md` I1c·I18a). The connection and its token landed first (ADR k9vpt8). q-play starts a new sandbox process for every turn, so a turn's token and `GIT_CONFIG_*` go in the process's environment. quring's orchestrator sidecars hold a session across turns, and a Claude CLI environment is fixed when the session opens, so a per-turn token cannot ride in the environment. The native loop runs one script per `docker exec`, where an environment would work, but the same mechanism has to serve all three orchestrators.

The sandbox container has no network (SBX-I3), so `gh` inside it reaches nothing, the relay included, until the deployment gives it a way.

## 2. Decision

| Decision | Value |
|---|---|
| (1) Where `gh`/`git` point | `~/.gitconfig` rewrites `https://github.com/` and `git@github.com:` to the relay's address and carries the turn's token as an extra header; `~/.config/gh/hosts.yml` names the relay as a GitHub Enterprise host with the token. `HOME` is the container's writable `/tmp`. Both files are written with `docker exec` from stdin at the start of every turn the owner starts, mode 0600. |
| (2) What is in the container's environment | Only `GH_HOST` (the relay's host) and prompt-off flags, fixed when the container is made; a container made for another host is replaced and its volume kept. No token. The Claude sidecar's environment allow-list gains those names. |
| (3) The relay token | `qgh1.`-prefixed, hashed in the shared token table with owner and conversation, one live per conversation, ended when the turn completes (and in-flight requests are cut) or after 12 hours. It resolves in no other door. |
| (4) Merge block | A deployment setting, on by default, for every conversation; the guard is q-play's, ported (merge, merge API, default-branch writes, push command list read from the pack's head, GraphQL mutations), "every doubt refuses". |
| (5) The way out | `quvi.agent.sandbox.network` names a docker network (created `--internal`, with only the agent attached under the relay's address); empty keeps no network. Package mirror environment (`GOPROXY`, npm, pip) is optional and uses the same network. |
| (6) Image | `git`, `gh` (release pinned by sha256), `rg`, `jq`, a compiler, Python, Node, JDK 17. |

## 3. Why

- Files cost one `docker exec` per turn and work for the native loop, Claude and Codex alike; an environment would have worked for one of three.
- A token in a file the model's shell can read is no weaker than one in its environment, and it dies with the turn either way; what matters is that the person's own token is nowhere in the sandbox.
- A deployment-wide block keeps the merge with a person without a UI for a switch nobody asked for; `merge-block=false` is there for a deployment that decides otherwise.

## 4. Consequences

- **`github_relay.md`** — GHR-I7 to GHR-I9, GHR-A2. **`sandbox.md`** — SBX-I3 allows the one named network.
- The relay answers on the agent's own port at `/api/v3`, `/api/graphql`, `/api/uploads` and git's smart-HTTP paths, so the address the sandbox uses must reach the agent directly (not quring-web, which proxies `/api/**` only). `gh` speaks https to an Enterprise host, so that address must be https with a certificate the image trusts; git also works over http.
- Without the named network and the relay address, the relay does not stand and a conversation's `gh` fails as it has no network.
- go's checksum database is not reachable through the mirror, so a sandbox with a mirror sets `GONOSUMDB=*`.
- The branch a conversation pushed is not recorded (out of this issue's scope).
