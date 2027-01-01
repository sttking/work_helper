# Effective context engineering for AI agents

**Source** Anthropic · 2025-09-29 · [original](https://www.anthropic.com/engineering/effective-context-engineering-for-ai-agents) · Prithvi Rajasekaran, Ethan Dixon, Carly Ryan, Jeremy Hadfield (Anthropic)
**Difficulty** L2 · **Verdict** STAR

## Summary
- Context engineering supersedes prompt engineering: the unit of care is every token present at inference, curated as a finite attention budget.
- Retrieval should be a hybrid — a small upfront prefetch plus just-in-time loading through tools — rather than committing to either pole.
- Three techniques carry long-horizon tasks: compaction, structured note-taking, and sub-agents working in clean context windows.

## Progression
Building on the foundation where LangChain's [Context Engineering](250702_Context_Engineering_LangChain.md) laid out a conceptual framework via the four strategies write/select/compress/isolate, and Manus's [Context Engineering for AI Agents](250718_Context_Engineering_Manus.md) demonstrated it in production through KV-cache optimization and filesystem memory, Anthropic systematizes it into an official guide that adds the hybrid strategy and long-horizon-task techniques.

- **prev** [Context Engineering for AI Agents: Lessons from Building Manus](250718_Context_Engineering_Manus.md) · 250718
- **prev** [Context Engineering for Agents](250702_Context_Engineering_LangChain.md) · 250702
- **prev** [Beyond Chunks: Why Context Engineering is the Future of RAG](250827_Facets_Context_Engineering.md) · 250827
- **next** [Rebuilding Chat LangChain](251105_Rebuilding_Chat_LangChain.md) · 251105
- **next** [What 1,200 Production Deployments Reveal About LLMOps in 2025](../agent_engineering/251219_What_1200_Production_Deployments_Reveal_About_LLMOps.md) · 251219
- **next** [Context Management for Deep Agents](260128_Context_Management_For_DeepAgents.md) · 260128
- **next** [Context Engineering: A Practitioner Methodology for Structured Human-AI Collaboration](260405_Context_Engineering_Practitioner_Methodology_Structured_Human_AI_Collaboration.md) · 260405
- **empirical_backup** [Your Fine-Tuned Model Is Tech Debt: A 50x ROI House of Cards](../model_training/260820_Blog_Your_Fine_Tuned_Model_Is_Tech_Debt_A_50x_ROI_House_Of_Cards.md) · 260820
- **see also** [Context Rot: How Increasing Input Tokens Impacts LLM Performance](250714_context_rot.md) · 250714
