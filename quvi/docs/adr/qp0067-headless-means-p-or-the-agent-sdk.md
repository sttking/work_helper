# qp0067. Headless means `claude -p` **or** the Agent SDK — the constraint is interactivity, not the flag — Decision Record

> Date: 2026-09-29
> Affects: `../spec/claude_agent_harness.md` I14 · `orchestrator/chat.sh` · `src/main/…/OrchestratorTurnService` ·
> `server/src/modules/orchestrator/` · #618 · #624

## 0. Summary / TL;DR

`claude -p` and the Agent SDK are one surface with two front doors: Anthropic's own documentation says the headless
page *"covers using the Agent SDK via the CLI (`claude -p`)"*, and the TypeScript and Python packages drive the same
binary. So I14's rule — never put multi-user traffic on an interactive `claude` under one subscription — does not
distinguish between them, and the SDK is allowed. I14 is reworded to say **headless**, which is what it always meant.
Nothing about billing, accounts or the ToS changes in either direction.

## 1. Context

- I14 reads *"q-play calls claude only as headless `claude -p`"*, and gives as its reason a **transport swap that puts
  multi-user traffic onto interactive `claude` under a single subscription**: billing circumvention, a ToS violation
  pattern, enforcement measured. The legitimate multi-user path it names is an org API key, or Bedrock/Vertex.
- Read literally — "only `-p`" — the rule forbids the official Agent SDK, which is the reason this codebase is moving
  to TypeScript at all (#624: *"the official Agent SDK ships in lockstep with the CLI"*; its step 2 is an Agent-run
  session process inside the sandbox, #618 boxes 2–3).
- So the wording and the reason disagree, and the wording is what a reader follows.

## 2. Decision

**I14 constrains interactivity, not a flag.** Its rule is: q-play calls claude only **headless** — `claude -p` or the
Agent SDK — and never as an interactive session (a tmux multiplex, a pty driven as if a person were typing).

Read 2026-09-29, at code.claude.com:

- `/docs/en/headless`: *"This page covers using the Agent SDK via the CLI (`claude -p`). For the Python and
  TypeScript SDK packages with structured outputs, tool approval callbacks, and native message objects, see the full
  Agent SDK documentation."*
- The same page documents `-p`'s own options (`--output-format stream-json`, `--permission-prompt-tool`,
  `--resume`) as the SDK's CLI form.

The SDK's streaming-input mode keeps one process open for a conversation. **That is not an interactive session in
I14's sense**: nothing is being typed at a terminal, each turn is still a programmatic request from q-play on behalf
of one identified person, and the account it runs under is the same slot directory it is today. What I14 forbids is
pretending to be a human at a keyboard so that many people's traffic is billed as one person's subscription; a
kept-open programmatic session does not do that.

⚠ **What does not change.** The account question is untouched by this ADR. Slots stay subscription logins in
per-slot `CLAUDE_CONFIG_DIR` (ADR qp0003 §6), and if that model ever has to become an org API key or Bedrock/Vertex,
the reason will be a billing or a credential decision — not this one. Moving to the SDK neither creates that
question nor answers it.

## 3. Alternatives

- **Leave I14 as written and keep `-p` only.** Rejected: it forbids, on a wording accident, the thing #624 chose the
  language for. It would also freeze the workarounds the SDK removes — `AskUserQuestion` by deferral (ADR qp0058),
  a cancel that never reaches inside the container (#622), the bg-hook.
- **Delete I14's reason and allow whatever is convenient.** Rejected: the reason is the invariant. Enforcement has
  happened, and the next person needs to know why the door is where it is.
- **Read the SDK's kept-open session as "interactive" and forbid it.** Rejected on the documentation above: the SDK
  is the same non-interactive surface, and its session is an input stream, not a terminal.

## 4. Consequences

- The Agent SDK becomes available to the port (#624 chunk D), and with it `canUseTool`, `interrupt()` and hooks as
  callbacks — each of which retires a workaround rather than adding a feature.
- I14's wording changes; its rule does not. A reader who checked "is this `-p`?" now checks "is this headless?",
  which is the question that was always being asked.
- ⚠ **A risk this ADR exposes but does not fix.** The same documentation says `--bare` *"will become the default for
  `-p` in a future release"*, and that in bare mode Claude Code *"never reads OAuth credentials or the system
  keychain"*. `chat.sh` runs non-bare `-p` and depends on the slot's login; the sandbox mounts the host's binary,
  which updates itself. Control-plane pinned the three q-play boxes' CLI version on 2026-09-29 so that the change
  arrives as a decision rather than overnight. The SDK is the mitigation, because `settingSources` and `env` make
  every one of those implicit loads an argument — but the pin is what buys the time.
