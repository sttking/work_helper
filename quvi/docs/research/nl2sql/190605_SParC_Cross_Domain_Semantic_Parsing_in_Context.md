# SParC: Cross-Domain Semantic Parsing in Context

**Source** ACL 2019 · 2019-06-05 · [original](https://arxiv.org/abs/1906.02285) · Tao Yu, Rui Zhang, Michihiro Yasunaga, Yi Chern Tan, Xi Victoria Lin, Suyi Li, Heyang Er, Irene Li, Bo Pang, Tao Chen, Emily Ji, Shreya Dixit, David Proctor, Sungrok Shim, Jonathan Kraft, Vincent Zhang, Caiming Xiong, Richard Socher, Dragomir Radev (Yale, Salesforce Research)
**Difficulty** L4 · **Verdict** CORE

## Abstract

**Multi-turn** cross-domain text-to-SQL benchmark. **Building on the foundation laid by [Spider(180924)](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md), which established the standard for cross-domain single-query benchmarks, it reuses the same 200 DBs and extends the task to 4,298 sequences of consecutive questions that add multi-turn conversational context.** Maps **4,298 sequences of consecutive questions** (12K+ individual questions) to SQL across 200 DBs and 138 domains. It defines the problem of semantic parsing within conversational context rather than over a single question, and demonstrates the task's difficulty: the best baseline achieves only 20.2% accuracy on all questions and under 10% on full sequences.

## Progression
- **prev** [Spider: A Large-Scale Human-Labeled Dataset for Complex and Cross-Domain Semantic Parsing and Text-to-SQL Task](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md) · 180924
- **next** [Memory Architectures for Multi-Turn Text-to-SQL: A Benchmark and Empirical Study](260525_Memory_Architectures_For_Multi_Turn_Text_To_SQL_Benchmark_Empirical_Study.md) · 260525 — Predecessor multi-turn text-to-SQL benchmark
- **next** [CoSQL: A Conversational Text-to-SQL Challenge](190911_CoSQL_Conversational_Text_to_SQL_Challenge.md) · 190911
- **next** [Rose-SQL: Role-State Evolution Guided Structured Reasoning for Multi-Turn Text-to-SQL](260505_Rose_SQL_Role_State_Evolution_Guided_Structured_Reasoning_Multi_Turn_Text_to_SQL.md) · 260505
