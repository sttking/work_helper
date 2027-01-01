# From Test-Time Scaling to Reusable Memory: Measuring Crystallization in Text-to-SQL

**Source** arXiv preprint · 2026-08-07 · [original](https://arxiv.org/abs/2608.07213) · Jiaqian Wang, Yutao Qi, Wenjin Hou, Yuanxi Che (**Xidian University**); Muning Wen (**Shanghai Jiao Tong University**)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read; 18 pages, 6 figures, code at `github.com/ai-jiaqian/text-to-sql-memory-crystallization`). The body below was reconstructed from the abstract — the exact memory-item schema, retriever configurations, the intervention grid, and the split between the three measured axes are unverified.

## Abstract

Test-time scaling can correct difficult text-to-SQL queries, but the extra computation is normally **discarded after each answer**. Systems increasingly retain verified repair episodes, yet evaluations still report **one end-to-end score**, which cannot separate replay on recurring questions from genuine help on unseen questions, nor identify which memory choice is responsible. The authors name measuring this future value the **crystallization problem**. Their controlled evaluation holds the single-shot solver **fixed** and varies **one memory choice at a time**, measuring three axes separately: replay, cross-question retention, and held-out same-database transfer. On BIRD, storing verified corrected queries improves **held-out first-attempt accuracy by 4.34 percentage points**, capturing **44.4% of the accuracy headroom** that on-demand repair provides on the same questions. Controlled interventions identify **database-specific content** as the main operating ingredient; **reliable verification and broader retrieval coverage** yield supported gains, while **richer formats and elaborate retrievers do not**.

## Progression
- **prev** [AgentSM: Semantic Memory for Agentic Text-to-SQL](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122 — AgentSM builds trajectory-based semantic memory; this measures which memory choice produces the win
- **prev** [TAHOE: Text-to-SQL with Automated Hint Optimization from Experience](260610_Paper_TAHOE_Text_To_SQL_With_Automated_Hint_Optimization_From_Experience.md) · 260610 — TAHOE optimizes hint format; this finds format richness is not the load-bearing ingredient
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — scaling line: Agentar spends test-time compute, this asks what survives after the answer ships
- **prev** [ORANGE: Online Reflection and Generation with Domain Knowledge for Text-to-SQL](251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md) · 251102 — NL-3 experience-reuse origin; this isolates held-out same-database transfer from replay
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **prev** [Memo-SQL: Structured Decomposition and Experience-Driven Self-Correction for Training-Free NL2SQL](260115_Memo_SQL_Structured_Decomposition_And_Experience_Driven_Self_Correction.md) · 260115
- **prev** [IESR: Efficient MCTS-Based Modular Reasoning for Text-to-SQL](260205_IESR_Efficient_MCTS_Based_Modular_Reasoning.md) · 260205
- **prev** [Arming Data Agents with Tribal Knowledge](260213_Arming_Data_Agents_With_Tribal_Knowledge.md) · 260213
- **prev** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606
- **peer** [MIRA: Evidence-Verified Repair Memory for Text-to-SQL Correction](260807_Paper_MIRA_Evidence_Verified_Repair_Memory_For_Text_To_SQL_Correction.md) · 260807
