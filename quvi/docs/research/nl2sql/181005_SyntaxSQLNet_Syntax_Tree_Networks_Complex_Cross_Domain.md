# SyntaxSQLNet: Syntax Tree Networks for Complex and Cross-Domain Text-to-SQL Task

**Source** EMNLP 2018 · 2018-10-05 · [original](https://arxiv.org/abs/1810.05237) · Tao Yu, Michihiro Yasunaga, Kai Yang, Rui Zhang, Dongxu Wang, Zifan Li, Dragomir Radev (Yale University)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/taoyds/syntaxsql
⚠️ **This paper has two arXiv versions with materially different numbers, and only v2 matches this document.** v1's Table 1 reports SyntaxSQLNet at **31.1% test / 28.7% dev** exact match with SQLNet at 14.7/14.3 and TypeSQL at 10.5/10.6; v2 revises these downward across the board to **27.2 / 24.8**, SQLNet 12.4/10.9, TypeSQL 8.2/8.0. The prose deltas moved with them (v1: "more than 16% absolute increase", "outperforms SQLNet by 8.3%" → v2: "about 15%", "by 7.3%"). **Cite v2**, and check the version before reconciling this document against any secondary source.

## Abstract

The first system to seriously study complex, cross-domain text-to-SQL generation. Unlike prior work ([Seq2SQL (170831)](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md), [SQLNet (171104)](171104_SQLNet_Generating_Structured_Queries_Without_RL.md), TypeSQL), which handled only simple single-table SQL, SyntaxSQLNet addresses the problem of generating complex SQL — multiple tables, nested subqueries, set operations — over unseen databases. It designs a syntax-tree-based decoder that reflects SQL grammar, in which 9 specialized modules share the prediction of SQL components, and introduces a table-aware column attention encoder and SQL generation path history. On the Spider benchmark it reaches **27.2% test exact match** — "about 15% absolute increase compared to the previous best models, SQLNet and TypeSQL" — and **19.7%** with data augmentation removed, still **+7.3pp over SQLNet**, the previous best.

, and a total +14.8%p when augmentation is applied". The 7.3 figure is the paper's, but it is measured **against SQLNet**, and it describes the configuration **without** augmentation rather than one preceding it. TypeSQL is not the previous best on Spider — it scores 8.2 test, below SQLNet's 12.4.)_

## Progression
- **prev** [TypeSQL: Knowledge-based Type-Aware Neural Text-to-SQL Generation](180425_TypeSQL_Knowledge_Based_Type_Aware_Text_to_SQL.md) · 180425
- **prev** [GloVe: Global Vectors for Word Representation](../foundations/141025_GloVe_Global_Vectors_For_Word_Representation.md) · 141025
- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **prev** [SQLNet: Generating Structured Queries From Natural Language Without Reinforcement Learning](171104_SQLNet_Generating_Structured_Queries_Without_RL.md) · 171113
