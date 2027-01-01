# Arming Data Agents with Tribal Knowledge

**Source** arXiv · 2026-02-13 · [original](https://arxiv.org/abs/2602.13521) · Shubham Agarwal, Asim Biswal, Sepanta Zeighami, Alvin Cheung, Joseph Gonzalez, Aditya G. Parameswaran (UC Berkeley)
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM-based NL2SQL agents lose substantial accuracy on real databases due to **misconceptions about the data** and a **lack of domain knowledge**.
**Where [AgentSM (260122)](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) reused successful trajectories as semantic memory, this paper extracts misconception-correcting knowledge (tribal knowledge) from failure experience, achieving +16.9% improvement on Spider 2.0.**
Prior work augments context by providing DB metadata (facts) but fails to correct the wrong assumptions an agent already holds. **Tk-Boost** is a bolt-on framework that extracts **tribal knowledge** (corrective knowledge) from the error experience an agent accumulates while executing initial queries, and corrects misconceptions by injecting feedback at the CTE level on new queries. It achieves **+16.9%** accuracy improvement on Spider 2.0 and **+13.7%** on BIRD.

## Progression
- **prev** [ORANGE: Online Reflection and Generation with Domain Knowledge for Text-to-SQL](251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md) · 251102
- **prev** [DIVER: Robust Text-to-SQL with Dynamic Interactive Value Linking and Evidence Reasoning](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) · 260212
- **prev** [AgentSM: Semantic Memory for Agentic Text-to-SQL](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122
- **prev** [Companion Agents: A Table-Information Mining Paradigm for Text-to-SQL](251217_Companion_Agents_Table_Information_Mining.md) · 251217
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — bolt-on applied on top of Agentar-Scale-SQL-32B as base, BIRD 71.2 -> 74.8 (+3.6)
- **prev** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
- **next** [From Test-Time Scaling to Reusable Memory: Measuring Crystallization in Text-to-SQL](260807_Paper_From_Test_Time_Scaling_To_Reusable_Memory_Measuring_Crystallization_In_Text_To_SQL.md) · 260807
- **disambiguation** [Demand-Driven Context: A Methodology for Coherent Knowledge Bases Through Agent Failure](../context_memory/260505_Blog_Demand_Driven_Context_Coherent_Knowledge_Bases_Through_Agent_Failure.md) · 260505
- **peer** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606 · [TAHOE: Text-to-SQL with Automated Hint Optimization from Experience](260610_Paper_TAHOE_Text_To_SQL_With_Automated_Hint_Optimization_From_Experience.md) · 260610 · [MIRA: Evidence-Verified Repair Memory for Text-to-SQL Correction](260807_Paper_MIRA_Evidence_Verified_Repair_Memory_For_Text_To_SQL_Correction.md) · 260807
