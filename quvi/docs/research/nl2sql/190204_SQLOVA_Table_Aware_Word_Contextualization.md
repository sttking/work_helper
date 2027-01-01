# A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)

**Source** arXiv · 2019-02-04 · [original](https://arxiv.org/abs/1902.01069) · Wonseok Hwang, Jinyeung Yim, Seunghyun Park, Minjoon Seo (Clova AI / NAVER; KAIST)
**Difficulty** L2 · **Verdict** CORE

## Abstract

The first work to apply BERT to Text-to-SQL, proposing **table-aware word contextualization** as its core technique. Whereas prior [WikiSQL (170831)](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) models relied on static word embeddings such as [GloVe (141025)](../foundations/141025_GloVe_Global_Vectors_For_Word_Representation.md) and failed to accurately capture the semantic connection between the question and the table schema, SQLOVA concatenates the question and table headers into a single sequence and feeds it to BERT, so that **question tokens and column names cross-reference one another in the same contextualized space**.

The approach is simple yet dramatically effective, achieving **test logical-form accuracy 83.6%, execution accuracy 89.6%** on WikiSQL (when [Execution-Guided Decoding (180709)](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) is applied; without EG, 80.7 / 86.2). This was the **first** result to surpass human performance at the time (execution accuracy 88.3%, i.e. by 1.3pp) — though the authors' own error analysis attributes much of the remaining gap to WikiSQL annotation errors rather than model failure. A turning-point study that demonstrated BERT's deep contextualization can fundamentally alleviate the schema linking problem in NL2SQL, it became the catalyst for BERT-based encoding becoming a standard building block in all subsequent models, including X-SQL, HydraNet, and RAT-SQL+BERT.

## Progression

This paper is the *opening of the BERT era* stage in the **NL-PreSpider-Seq** progression. Same-line peers:
- [Execution-Guided Decoding (180709)](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) — origin
- [EditSQL (190900)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) — editing paradigm
- [ValueNet (200601)](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) — using DB values
- [NatSQL (210911)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) — simplifying the intermediate representation

- **prev** [SQLNet: Generating Structured Queries From Natural Language Without Reinforcement Learning](171104_SQLNet_Generating_Structured_Queries_Without_RL.md) · 171113
- **prev** [Robust Text-to-SQL Generation with Execution-Guided Decoding](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) · 180709
- **prev** [GloVe: Global Vectors for Word Representation](../foundations/141025_GloVe_Global_Vectors_For_Word_Representation.md) · 141025
- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **next** [X-SQL: Reinforce Schema Representation with Context](190821_X_SQL_Reinforce_Schema_Representation_With_Context.md) · 190821
- **next** [Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions (EditSQL)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) · 190902
- **next** [ValueNet: A Natural Language-to-SQL System that Learns from Database Information](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) · 200601
- **next** [HydraNet: Attention-Based Access to Multiple Heterogeneous Encoders for Text-to-SQL](200811_HydraNet_Hybrid_Ranking_Network_Text_to_SQL.md) · 200811
- **next** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911
- **see also** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
