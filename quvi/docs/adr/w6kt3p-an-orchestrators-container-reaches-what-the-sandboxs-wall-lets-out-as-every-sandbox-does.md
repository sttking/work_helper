# w6kt3p. An orchestrator's container reaches what the sandbox's wall lets out, as every sandbox does — Decision Record

> Date: 2026-12-24
> Decision: what a conversation's container may reach is the sandbox's wall's to say, whichever orchestrator runs in it. The provider's proxy stays the way to the model provider and stops being the limit of everything else: a connection it does not carry goes the way it would from the standard container.
> Rejected: leaving the provider's proxy as the only way out — the same `curl` works in one conversation and fails in another on the same network; a setting for it — the wall already is that setting, and a second one could disagree with it; dropping the provider's proxy where the wall is open — a deployment with a closed wall has no other way to its provider, and the agent does not know which kind it is on.
> 영향 도메인: sandbox

## 1. Context

ADR by52v9 gave Claude Code and Codex one egress proxy that forwards only to their provider's hosts, and set it as the container's proxy. Every program in the container that honours the proxy variables went there and was refused for any other host. The self-run loop's container, on the same network and behind the same wall, goes out directly. Where a deployment's wall opens the public internet to its sandboxes, a person saw a download work or fail by the orchestrator they had picked (#12352).

The proxy was never the wall. A program that ignores the variables, or a shell that unsets them, already went directly and met only the wall.

## 2. Decision

- The image's local proxy asks the provider's proxy first and, when that does not carry a connection, judges it as it does in the standard container: to the PC, or directly.
- The local proxy is used whether or not the deployment has the network through the PC.
- The wall does not change. Nothing is opened that a container on that network could not already reach.

## 3. Why

A person should hardly notice which orchestrator runs their conversation, and what leaves the sandbox is a decision about the sandbox. One place that decides it can be read and audited; two can differ.

The provider is asked first because its names may not resolve inside a closed wall.

## 4. Consequences

- **`sandbox.md`** — SBX-I14 says the provider's proxy is no wall of its own.
- Where the wall is closed, a connection to a public host fails at the wall, after the refusal, and may wait for the connection limit first. The self-run loop's container behaves the same there.
- Where the wall is open, what the orchestrator sends on its own account to hosts other than its provider's (error reports, for example) gets out as well.

## Appendix

### Changelog
- **2026-12-24** — Written from #12352.
