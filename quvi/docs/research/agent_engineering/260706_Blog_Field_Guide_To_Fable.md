# Field Guide to Fable

**Source** Anthropic (AI Engineer talk) · 2026-07-06 · [original](https://www.youtube.com/watch?v=9fubhllmsBU) · Thariq Shihipar (Anthropic — works on Claude Code; talk at AI Engineer conference, "AI Engineer" channel)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Models are grown, not designed, so what contains them is us — the harness and prompts encode our incomplete understanding, and every model jump reopens a capability overhang.
- Closing that overhang means handing the model the right arm rather than more recall, and deleting the examples and guardrails that now cap a model more imaginative than they are.
- Once the model traverses that much territory you become the bottleneck, so the leverage moves to surfacing your own unknowns rather than writing longer specs.

## Progression
This talk is an Anthropic-insider companion to the collection's harness-engineering cluster, read against two predecessors. It is the *model-vendor's* view of the harness lever (Agent = Model + Harness, with the system prompt as one of its components), where the harness must be **re-cut every model generation** because "what contains them is us." His headline move — cutting ~80% of Claude Code's system prompt because examples now constrain a smarter model — is the practitioner confirmation of [「In-Context Prompting Obsoletes Agent Orchestration for Procedural Tasks」](260430_In_Context_Prompting_Obsoletes_Agent_Orchestration_Procedural_Tasks.md), whose quantitative finding was that letting a capable model *self-orchestrate* from a lean prompt beats an elaborate external scaffold (LangGraph 4.17–4.84 vs in-context 4.53–5.00). And the "80%" is legible only against [「[AINews] The Claude Code Source Leak」](260401_blog_latent_space_claude_code_source_leak.md), which exposed exactly how *long and instruction-dense* that Claude Code system prompt had been — the mass now being removed.

- **next** [Anthropic Engineer on the Future of Coding with AI | Thariq Shihipar](260716_Blog_Anthropic_Engineer_On_The_Future_Of_Coding_With_AI_Thariq_Shihipar.md) · 260716 — Field Guide states harness re-cut per generation; this supplies the theory of why (overhang persists 6-12mo even if weights freeze)
- **empirical_backup** [In-Context Prompting Obsoletes Agent Orchestration for Procedural Tasks](260430_In_Context_Prompting_Obsoletes_Agent_Orchestration_Procedural_Tasks.md) · 260430
- **peer** [Simon Willison in conversation with Cat Wu & Thariq Shihipar, Anthropic](260715_Blog_Simon_Willison_In_Conversation_With_Cat_Wu_Thariq_Shihipar_Anthropic.md) · 260715 · [Deep Agents v0.7](260729_Blog_Deep_Agents_v0_7.md) · 260729
- **see also** [[AINews] The Claude Code Source Leak](260401_blog_latent_space_claude_code_source_leak.md) · 260401
