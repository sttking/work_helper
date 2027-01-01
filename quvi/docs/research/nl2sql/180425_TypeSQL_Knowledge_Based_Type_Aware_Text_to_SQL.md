# TypeSQL: Knowledge-based Type-Aware Neural Text-to-SQL Generation

**Source** NAACL 2018 · 2018-04-25 · [original](https://arxiv.org/abs/1804.09769) · Tao Yu, Zifan Li, Zilin Zhang, Rui Zhang, Dragomir Radev (all Yale University)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/taoyds/typesql

## Abstract

A model that recasts the Text-to-SQL problem as a slot-filling task and leverages type information extracted from a knowledge graph (Freebase) to effectively handle rare entities and numbers in natural-language questions. Its core contribution is inheriting SQLNet's sketch-based slot-filling architecture while adding a type recognition module that assigns a type label (COLUMN, NUMBER subtypes, named-entity types) to each token of the question. Through this, type embeddings provide a complementary signal for rare entities (proper nouns like "mort drucker") and numbers (floats like "88.5") for which it is hard to obtain accurate representations from pretrained word embeddings.

It also simplifies the model structure relative to [SQLNet (171104)](171104_SQLNet_Generating_Structured_Queries_Without_RL.md): by grouping slots that share similar prediction procedures (merging SELECT_COL + COND_COL + COND#, and merging OP + COND_VAL), it improves parameter efficiency and reduces overfitting. As a result, it halves training time while achieving roughly 5.5% better performance than SQLNet on [WikiSQL (170831)](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md). In the content-sensitive setting that directly accesses database content, it records 82.6% execution accuracy, a 17.5pp absolute improvement over Wang et al. (2017a), the prior content-sensitive model.

⚠️ **The paper decomposes the 5.5% and types are the smaller half.** §1 states it explicitly: slot grouping plus the new column-name encoding alone beat SQLNet "by about **3.5%** in half of the original training time", and incorporating type information "further improves the state-of-the-art performance by about another **2%**… resulting in a final 5.5% improvement in total." The title feature contributes roughly a third of the headline; the architectural simplification carries the rest.

## Progression
- **prev** [Long Short-Term Memory](../foundations/971115_Long_Short_Term_Memory.md) · 971115
- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **prev** [SQLNet: Generating Structured Queries From Natural Language Without Reinforcement Learning](171104_SQLNet_Generating_Structured_Queries_Without_RL.md) · 171113
- **next** [Spider: A Large-Scale Human-Labeled Dataset for Complex and Cross-Domain Semantic Parsing and Text-to-SQL Task](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md) · 180924 — The TypeSQL→Spider→SyntaxSQLNet lineage (Tao Yu)
- **next** [SyntaxSQLNet: Syntax Tree Networks for Complex and Cross-Domain Text-to-SQL Task](181005_SyntaxSQLNet_Syntax_Tree_Networks_Complex_Cross_Domain.md) · 181005
- **next** [X-SQL: Reinforce Schema Representation with Context](190821_X_SQL_Reinforce_Schema_Representation_With_Context.md) · 190821
- **see also** [HydraNet: Attention-Based Access to Multiple Heterogeneous Encoders for Text-to-SQL](200811_HydraNet_Hybrid_Ranking_Network_Text_to_SQL.md) · 200811
