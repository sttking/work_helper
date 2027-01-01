# by52v9. An orchestrator with its own tools writes its whole volume, and only `outputs/` leaves — Decision Record

> Date: 2026-12-20
> Decision: inside the conversation's container wall, Claude Code or Codex works with its own file and shell tools on a volume that is writable throughout, as q-play's in-wall conversations do. What leaves the wall to the workspace, and to the person, is `outputs/` and nothing else. The wall's network is the closed list of SBX-I14, which gains the relay's tool path and one internal egress proxy in front of the orchestrator's model provider. The account's login state goes in and out as a tar, never as a host path.
> Rejected: keep SBX-I4 (writes only under `outputs/`) for the orchestrator's own tools — a file tool limited to one directory is not the tool the model was trained on, and the wall already holds what a write list would; bind-mount the account's slot directory as q-play does — quring's docker may be on another box and SBX-I12 gives docker no host path; a bridge carried over the channel to reach the provider — the channel would become a second network path outside the wall's list; giving the container the provider's own address — it would put the public internet on a list that is internal destinations only.
> 영향 도메인: sandbox, orchestrator_adapter

## 1. Context

The first decision (ADR zr4exp) put Claude Code and Codex inside the container wall with their own tools. Three things were left open: how far they may write, how they reach their account's login and their model provider, and how the wall's closed list of destinations (SBX-I14) grows to let them. q-play's own conversations answer the first the same way: the container is the permission list (its `claude_agent_harness` I19), the volume is the working directory and is writable, and the slot directory of the account is writable for its login state.

## 2. Decision

| Decision | Value |
|---|---|
| Write scope | the whole volume, for an orchestrator that brings its own tools. SBX-I4 stays for the self-run loop's shell |
| What leaves | `outputs/` only (SBX-I12) — the one way a file reaches the workspace and the person |
| Account login | the lease's directory goes into the volume as a tar before the channel opens, and its login files and the session's record come back as a tar when it closes. No host path reaches docker |
| Network | the relay's tool path on the relay's listener, and one internal egress proxy forwarding only to the orchestrator's provider hosts, set as the container's proxy; nothing else |
| Where the orchestrator's binaries are | in an image of their own, not the standard image (SBX-I15 keeps that one minimal) |

## 3. Why

- The volume is a copy of the workspace made for this conversation; what the model breaks there it breaks for itself, and the originals stay on the agent's side. The danger SBX-I4 guarded against — the model rewriting a person's upload — is met by the originals not living in the container.
- A wall that is a list of destinations needs the provider on it, and a provider is a public host. A proxy the deployment owns turns that into one internal address and port, which is the only shape the list takes, and lets the deployment's own egress policy say which provider hosts.

## 4. Consequences

- **`sandbox.md`** — SBX-I3 and SBX-I4 carry the exception, SBX-I12 carries the login tar, SBX-I14 gains the two destinations, SBX-C2 loses its open choice.
- **`orchestrator_adapter.md`** — AGH-I30 names what the orchestrator may write and how its login travels.

## Appendix

### Changelog
- **2026-12-20** — Written from daquv-core/quvi#11275.
