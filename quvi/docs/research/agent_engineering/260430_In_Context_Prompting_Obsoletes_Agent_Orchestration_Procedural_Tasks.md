# In-Context Prompting Obsoletes Agent Orchestration for Procedural Tasks

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.27891) · Simon Dennis, Michael Diamond, Rivaan Patil, Kevin Shabahang, Hao Guo
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper compares agent orchestration frameworks against simple in-context prompting on procedural tasks. **As paper-side counter-evidence to the AA-2 blog progression — which from [Building Effective Agents (241219)](241219_Building_Effective_Agents.md) through 「Multi-Agent Workflows Often Fail (260224)」 established and then critiqued multi-agent patterns — it demonstrates the uselessness of orchestration in the procedural domain through a quantitative gap of LangGraph 4.17–4.84 vs in-context 4.53–5.00.** Across three domains — travel booking, Zoom technical support, and insurance claims workflows — embedding the procedure directly into the system prompt proves more effective, because the model self-orchestrates, than an external orchestrator. For the same model, the in-context approach scored 4.53–5.00 out of 5 while the LangGraph-based system scored 4.17–4.84, and in all three domains the error rate also favored the in-context side. The base model is **Claude Sonnet 4.5** (`claude-sonnet-4-5-20250929`); the scale is **200 conversations per condition per domain = 1,200 total**, judged by Claude Sonnet as LLM-as-judge with an independent **GPT-4.1** replication over all 1,200. **All 15 quality comparisons are significant at p<0.005** (Mann-Whitney U, Holm-Bonferroni corrected), effect sizes d=0.37–1.01. The one cost against the thesis, which the abstract does not carry: in-context is **1.3–1.4× more expensive per conversation**.

## Progression
- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **prev** [Read vs Write: The Multi-Agent Split Debate (4-post arc, 2025-06)](250616_blog_read_vs_write_multi_agent_split_debate.md) · 250616 — reversal of this post's framework half (four infra needs -> LangGraph/LangSmith) on procedural tasks
- **next** [How we made GitHub Copilot CLI more selective about delegation](260612_Blog_How_We_Made_GitHub_Copilot_CLI_More_Selective_About_Delegation.md) · 260612 — An academic delegate-less thesis — this piece is the production A/B that backs it
- **peer** [Declarative Skills for AI Agents in Knowledge-Grounded Tool-Use Workflows](260605_Paper_Declarative_Skills_For_AI_Agents_In_Knowledge_Grounded_Tool_Use_Workflows.md) · 260605
- **theoretical_motivation** [Field Guide to Fable](260706_Blog_Field_Guide_To_Fable.md) · 260706
