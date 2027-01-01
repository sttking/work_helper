# Stop AI Agent Hallucinations: 5 Techniques + Production Patterns — Elizabeth Fuentes, AWS

**Source** AI Engineer (AWS / Elizabeth Fuentes) · 2026-07-11 · [original](https://www.youtube.com/watch?v=vJukHCIv7Ck) · Elizabeth Fuentes (AWS — developer advocate / AI engineer) — AI Engineer Conference workshop
**Difficulty** L3 · **Verdict** KEEP
- **Code**: https://github.com/elizabethfuentes12/why-agents-fail-sample-for-amazon-agentcore

## Summary
- Agent hallucinations are **architectural limitations needing structural fixes**, not prompt-engineering failures — "each one is a code change, not a prompt change at all."
- Five techniques, each demonstrated before/after on the same Strands travel-booking agent with measured token and accuracy deltas.
- The governing line: prompts are suggestions, not constraints — "only code executes logic," so hard rules belong in lifecycle hooks.

## Progression
This is a **practitioner catalog** that operationalizes, in runnable Strands code, several threads the collection holds as separate arguments. On tool selection it is the compact demo companion to [「The 100-Tool Agent Is a Trap」](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md), which benchmarks the same "RAG for tools" semantic router at scale (78%→13.6% fat-agent accuracy as the catalog grows; ~127K→~1K tokens) — Fuentes shows the 29-tool version of the same 741-tool problem. Its Graph-RAG technique is the anti-hallucination framing of agent-generated Cypher over a graph — the aggregation/multi-hop retrieval that vector top-K cannot do. Its multi-agent validation is the applied form of 「「MARCH: Multi-Agent Reinforced Self-Check for LLM Hallucination」」. Its neurosymbolic-guardrails claim ("rules in the prompt are suggestions; rules in code cannot be escaped") is the concrete embodiment of the guardrails-beat-guidance finding, and the whole "each is a code change, not a prompt change" thesis turns "enforce, don't instruct" into five runnable instances.

- **peer** [The 100-Tool Agent Is a Trap](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md) · 260628 · 「MARCH: Multi-Agent Reinforced Self-Check for LLM Hallucination」 · 260325
