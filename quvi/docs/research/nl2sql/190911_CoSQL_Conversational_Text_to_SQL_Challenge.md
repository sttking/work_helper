# CoSQL: A Conversational Text-to-SQL Challenge Towards Cross-Domain Natural Language Interfaces to Databases

**Source** EMNLP 2019 · 2019-09-11 · [original](https://arxiv.org/abs/1909.05378) · Tao Yu, Rui Zhang, Heyang Er, Suyi Li, Eric Xue, Bo Pang, Xi Victoria Lin, Yi Chern Tan, Tianze Shi, Zihan Li, Youxuan Jiang, Michihiro Yasunaga, Sungrok Shim, Tao Chen, Alexander Fabbri, Zifan Li, Luyao Chen, Yuwen Zhang, Shreya Dixit, Vincent Zhang, Caiming Xiong, Richard Socher, Walter Lasecki, Dragomir Radev (Yale, Salesforce Research, U of Michigan)
**Difficulty** L4 · **Verdict** CORE

## Abstract

A conversational text-to-SQL benchmark that **extends the sequential question sequences of [SParC(190605)](190605_SParC_Cross_Domain_Semantic_Parsing_in_Context.md) with dialog acts and clarification.** Collected via the Wizard-of-Oz methodology: **3,007 dialogues (2,164 train / 292 dev / 551 test), 31,148 turns, 11,039 SQL-convertible user utterances**, 200 complex DBs, 1,020 tables, 138 domains. Averages 5.2 question turns per dialogue and 11.2 tokens per question over a 9,585-token vocabulary. It includes the process in which a SQL expert responds to user questions by executing queries and clarifies ambiguous requests. A distinctive feature is that dialogue state is expressed as executable SQL rather than slot-value pairs.

## Progression
- **prev** [Spider: A Large-Scale Human-Labeled Dataset for Complex and Cross-Domain Semantic Parsing and Text-to-SQL Task](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md) · 180924 — CoSQL compares directly against Spider as its single-turn baseline
- **prev** [Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions (EditSQL)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) · 190902
- **prev** [SParC: Cross-Domain Semantic Parsing in Context](190605_SParC_Cross_Domain_Semantic_Parsing_in_Context.md) · 190605
- **next** [Can LLM Already Serve as A Database Interface? A Big Bench for Large-Scale Database Grounded Text-to-SQL (BIRD)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · 230504
- **next** [IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) · 201105
- **next** [ABISS: Evaluating Text-to-SQL Systems Through Agent Interaction](260725_Paper_ABISS_Evaluating_Text_To_SQL_Systems_Through_Agent_Interaction.md) · 260725 — Wizard-of-Oz human clarification replaced by model-simulated users
