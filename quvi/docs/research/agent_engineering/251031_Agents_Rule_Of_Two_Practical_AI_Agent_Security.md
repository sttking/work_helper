# Agents Rule of Two: A Practical Approach to AI Agent Security

**Source** Meta AI · 2025-10-31 · [original](https://ai.meta.com/blog/practical-ai-agent-security/) · Meta AI
**Difficulty** L2 · **Verdict** CORE

## Summary
- Prompt injection is treated as an unsolved, structural weakness of every LLM, so the defense is architectural blast-radius limitation rather than better filtering.
- The Rule of Two: within one session an agent may hold at most two of untrusted input, sensitive data access, and state change or external communication.
- Needing all three does not forbid the agent, it forces a human-supervision gate — and real designs instead drop the third property by sandboxing or by restricting data lineage.

## Progression
This post is the starting point of the PE-3 progression. It proposes the Rule of Two security framework to address the prompt-injection vulnerability of AI agents. Subsequently, «Evaluating Chain-of-Thought Monitorability» extends it to safety monitoring of CoT reasoning, and [«Securing Agents in Production: Agentic Runtime»](260122_Securing_Agents_In_Production_Agentic_Runtime.md) synthesizes it into five-dimensional production security.

- **next** [Securing Agents in Production: Agentic Runtime](260122_Securing_Agents_In_Production_Agentic_Runtime.md) · 260122
- **next** [What 1,200 Production Deployments Reveal About LLMOps in 2025](251219_What_1200_Production_Deployments_Reveal_About_LLMOps.md) · 251219
- **next** [When an AI agent makes a mistake in a database, what decides the damage?](../dba_agent/261123_Paper_When_An_AI_Agent_Makes_A_Mistake_In_A_Database_What_Decides_The_Damage.md) · 261123 — instructions injected in a support note drove a third to over half of the row loss: untrusted input plus state change, the pair the Rule of Two allows only behind a gate
- **see also** [Announcing the Agentic Resource Discovery Specification](260617_Blog_Announcing_The_Agentic_Resource_Discovery_Specification.md) · 260617 · 260730
