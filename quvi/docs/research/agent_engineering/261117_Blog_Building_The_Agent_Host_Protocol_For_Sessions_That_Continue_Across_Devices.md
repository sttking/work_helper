# Building the Agent Host Protocol for sessions that continue across devices

**Source** GitHub · 2026-11-17 · [original](https://github.blog/engineering/engineering-principles/building-the-agent-host-protocol-for-sessions-that-continue-across-devices/) · Connor Peet, Rob Lourens
**Difficulty** L3 · **Verdict** KEEP

## Summary
- Agent sessions need an open protocol, not one integration per client: AHP stays out of agent behavior and only standardizes how many clients (editor, app, phone) interact with the same agents.
- Each URI-addressed channel holds a reducer-based state the server owns; clients send actions and, after a reconnect, resend queued ones and wait for the server to reconcile them.
- Two independent hosts (VS Code in TypeScript, GitHub in Rust) diverged three ways: justified extensions, real protocol gaps, and bad client assumptions; only a second implementation made AHP portable.
