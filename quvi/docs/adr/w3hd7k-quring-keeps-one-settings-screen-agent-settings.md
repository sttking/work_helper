# w3hd7k. quring keeps one settings screen, Agent settings — Decision Record

> Date: 2026-12-25
> Decision: quring's settings screen is renamed Agent settings (에이전트 설정) and holds only what a conversation needs before it can work: LLM providers and models, the Claude and Codex accounts, and each adapter's model. Everything else is changed by talking with the agent. What only a person can do stands as a card in the conversation.
> Rejected: keeping the screen for every setting beside the conversation — a second way to do each thing that must be learned and carried across versions; no screen at all — with no working model there is no conversation to set one up in; moving own-account writes behind the agent's confirmation card — it would put passwords and sign-in changes within reach of the agent's token (PID-I19); a separate "my account" screen — one more screen beyond the basic ones.
> 영향 도메인: quring, quring_identity, orchestrator_adapter, announcement, messages, trace, ui_glossary

## 1. Context

- Everything the settings screen set could, or could nearly, be set in a conversation (AGH-I35). The exceptions were the person's own account, which only a browser sign-in session changes, the browser's notification permission, the MCP connection guide, the update history and a few fields.
- The default chat needs a model or an account before it can answer anything.

## 2. Decision

1. **One screen, Agent settings**, offered to those who may change something on it.
2. **Only what makes a conversation work** is on it. Loop limits, call policy, dictation, call parameters, moving conversations between accounts and every other setting are asked of the agent.
3. **Own-account and browser items are cards** the agent puts up in the conversation (QRG-I9).

## 3. Why

- Going to another screen is work for the person, and an agent can read, explain and propose a setting (QRG-I8).
- Bootstrapping and recovery are the one place a conversation cannot do the work, so that is what the screen is for.

## 4. Consequences

- **`quring.md`** — QRG-I8 says what the screen holds; QRG-I9 is new.
- **`quring_identity.md`** — PID-I19 stands unchanged: the card uses the browser's sign-in session.
- **`orchestrator_adapter.md`** (AGH-I36, AGH-I38), **`announcement.md`** (ANN-C3), **`messages.md`**, **`trace.md`** — no longer name a settings screen for what only the conversation sets.

## 5. Intended asymmetries / exceptions

- The Servers and Audit Log screens are not settings screens of this decision and stay.

## Appendix

### Changelog
- **2026-12-25** — Written.
