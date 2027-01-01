# LLM Evals: Everything You Need to Know

**Source** 2026-01-15 · [original](https://hamel.dev/blog/posts/evals-faq/) · Hamel Husain, Shreya Shankar
**Difficulty** L3 · **Verdict** CORE
- ⚠️ **A living document**: published **2025-05-28**, last modified **2026-07-18**. The `260115` id is this archive's intake snapshot, not a source date — re-check before citing anything version-sensitive.

## Summary
- An FAQ distilling the authors' AI Evals course into one prescription: error analysis is the most important activity, worth 60-80% of development time.
- The minimal setup is one domain expert reading 20-50 outputs in 30 minutes, judging Pass/Fail rather than on a Likert scale, with failure modes discovered rather than predicted.
- Off-the-shelf metrics are rejected for application-specific ones, with separate strategies given for RAG, multi-turn conversation and agentic workflows.

## Progression
Where [Demystifying Evals for AI Agents](260109_Demystifying_Evals_For_AI_Agents.md) systematized grader types and the Pass@k metric, this FAQ provides an execution guide for eval design through the practical principles of error-analysis-first, binary evaluation, and domain specialization.

- **prev** [Demystifying evals for AI agents](260109_Demystifying_Evals_For_AI_Agents.md) · 260109
- **prev** [Is Fine-Tuning Still Valuable?](../model_training/240327_Is_Fine_Tuning_Still_Valuable.md) · 240327
- **prev** [10 Foot Guns in Fine-Tuning and Few-Shots](../model_training/250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md) · 250122
- **next** [Agent Observability Powers Agent Evaluation](260222_Agent_Observability_Powers_Evaluation.md) · 260222
