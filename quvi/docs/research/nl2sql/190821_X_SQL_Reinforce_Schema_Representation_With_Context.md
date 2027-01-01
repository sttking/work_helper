# X-SQL: Reinforce Schema Representation with Context

**Source** arXiv · 2019-08-21 · [original](https://arxiv.org/abs/1908.08113) · Pengcheng He, Yi Mao, Kaushik Chakrabarti, Weizhu Chen (Microsoft Research / Microsoft Dynamics 365 AI)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Right after [SQLOVA (190204)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) introduced BERT to Text-to-SQL, X-SQL proposes a context-enhanced schema representation built on **MT-DNN (Multi-Task Deep Neural Network)**, achieving a further performance gain on [WikiSQL (170831)](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md). The paper states **three** contributions, not two:

1. **Context-enhanced schema representation** — MT-DNN summarizes the highly variable question into a *global context representation* which then enhances the relatively stable schema representation. "To the best of our knowledge, this is the **first attempt to incorporate BERT-style contextual information into a problem-dependent structure**."
2. **Schema type information** — motivated by the observation that "aggregator `MIN` only appears with numerical column, and operator `>` doesn't pair with string typed column". Incorporated in **two** places: segment embeddings are replaced by **type embeddings over four types** (question / categorial column / numerical column / the special empty column), and certain sub-tasks get a **separately learned** type embedding.
3. **List-wise global ranking for W-COL** — previous work used independent binary classifiers per column, whose "outputs are not directly comparable"; X-SQL optimizes a **KL-divergence** objective "to bring all columns into a comparable space".

Whereas SQLOVA feeds question and columns jointly into BERT and lets self-attention cross-reference them, X-SQL adds a step that explicitly extracts the question's context to reinforce the schema representation. On the WikiSQL **test** set it reaches **83.3 lf / 88.7 ex without EG** and **86.0 lf / 91.8 ex with EG**, "achiev[ing] the new state-of-the-art on both dev and test set".

". That pair exists in no row — **83.3 is the no-EG test lf**, while **92.3 is X-SQL+EG's *dev* execution accuracy**. The figures were fused across both the EG boundary and the dev/test split, and nothing needed estimating: Table 1 prints all four.)_

## Progression
- **prev** [A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) · 190204
- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **prev** [TypeSQL: Knowledge-based Type-Aware Neural Text-to-SQL Generation](180425_TypeSQL_Knowledge_Based_Type_Aware_Text_to_SQL.md) · 180425
- **next** [HydraNet: Attention-Based Access to Multiple Heterogeneous Encoders for Text-to-SQL](200811_HydraNet_Hybrid_Ranking_Network_Text_to_SQL.md) · 200811
