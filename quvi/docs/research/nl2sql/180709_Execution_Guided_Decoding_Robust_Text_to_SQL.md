# Robust Text-to-SQL Generation with Execution-Guided Decoding

**Source** arXiv · 2018-07-09 · [original](https://arxiv.org/abs/1807.03100) · Chenglong Wang (University of Washington), Kedar Tatwawadi (Stanford University), Marc Brockschmidt, Po-Sen Huang, Yi Mao, Oleksandr Polozov, Rishabh Singh (Microsoft Research; **Google Brain**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper addresses a fundamental problem that arises when a neural semantic parsing model converts natural language questions into SQL: **even when the generated SQL is syntactically correct, executing it against the actual database frequently raises a runtime error or returns an empty result.** Prior approaches leveraged only the syntax of SQL, not its semantics -- i.e., the actual execution result -- during the decoding process.

This paper proposes a model-agnostic mechanism called **Execution-Guided Decoding (EG)**. The core idea is to **execute partially generated SQL against the actual database** at intermediate stages of SQL generation, and to immediately prune defective candidates based on the result. Applying this mechanism to four existing models (Seq2SQL, SQLNet, Coarse2Fine, PointSQL), the authors achieved consistent performance gains on the WikiSQL, ATIS, and GeoQuery datasets, recording **execution accuracy 83.8%** on WikiSQL, the SOTA at the time.

This paper is **pioneering work** on the concept of "leveraging SQL execution results at decoding time," and is the conceptual ancestor of the execution-aware paradigm in modern NL2SQL systems -- e.g., SQL-PaLM's execution-based consistency decoding, CHASE-SQL's candidate selection, and CSC-SQL's corrective self-consistency.

## Progression

This paper is the origin of the **NL-PreSpider-Seq (sequence-level SQL gen in the pre-Spider era)** progression — the first to introduce execution feedback into decoding. Same-line peer successors:
- [SQLOVA (190204)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) — table-aware contextualization, opening the BERT era
- [EditSQL (190900)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) — editing paradigm
- [ValueNet (200601)](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) — leveraging DB values
- [NatSQL (210911)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) — simplifying the intermediate representation

- **next** [A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) · 190204
- **next** [Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions (EditSQL)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) · 190902
- **next** [ValueNet: A Natural Language-to-SQL System that Learns from Database Information](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) · 200601
- **next** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911
- **next** [HydraNet: Attention-Based Access to Multiple Heterogeneous Encoders for Text-to-SQL](200811_HydraNet_Hybrid_Ranking_Network_Text_to_SQL.md) · 200811
- **next** [ReEx-SQL: Reasoning with Execution-Aware RL for Text-to-SQL](250512_ReEx_SQL_Execution_Aware_RL_For_Text_to_SQL.md) · 250512 — ReEx-SQL is the RL-internalized form of execution-guided decoding: 2018 executes partial SQL to prune beams, ReEx-SQL feeds execution results back as reasoning tokens the policy is trained on
- **next** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513 — EGD's abstract names CSC-SQL's corrective self-consistency as a modern descendant of decode-time execution
- **next** [BatchDAG: LLM-Planned Execution Graphs for Scalable Ad-Hoc Analysis Over Enterprise Data](260417_Paper_BatchDAG_LLM_Planned_Execution_Graphs_For_Scalable_Ad_Hoc_Analysis_Over_Enterprise_Data.md) · 260417
- **next** [Decode-Time Grammars: Constrained LLM Generation over a Refinement Order of Grammar Fragments](260720_Paper_Decode_Time_Grammars_Constrained_LLM_Generation_Over_A_Refinement_Order_Of_Grammar_Fragments.md) · 260720
- **peer** [GRID: Grammar-Railed Decoding for Enterprise SQL Generation](260711_Paper_GRID_Grammar_Railed_Decoding_For_Enterprise_SQL_Generation.md) · 260711
