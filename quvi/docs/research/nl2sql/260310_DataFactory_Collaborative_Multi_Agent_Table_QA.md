# DataFactory: Collaborative Multi-Agent Framework for Advanced Table Question Answering

**Source** arXiv · 2026-03-10 · [original](https://arxiv.org/abs/2603.09152) · Tong Wang (**Institute of Systems Engineering, Academy of Military Sciences**, Beijing) · Chi Jin (**School of Information Resource Management, Renmin University of China**) · Yongkang Chen, Huan Deng, Xiaohui Kuang, Gang Zhao
**Difficulty** L2 · **Verdict** CORE

## Abstract

To overcome the limitations of existing language-model-based Table Question Answering (Table QA) approaches, this paper proposes a multi-agent framework called **DataFactory**. **Where [MAC-SQL (231218)](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) established the multi-agent NL2SQL paradigm with a Selector+Decomposer+Refiner pipeline specialized for SQL generation, DataFactory carries multi-agent collaboration into cross-domain Table QA, pairing a Database team with a Knowledge Graph team.** The system is built around a Data Leader that orchestrates reasoning via the **ReAct paradigm**, composed of a dedicated Database team and a Knowledge Graph team. Instead of a fixed workflow, it realizes flexible inter-agent negotiation and adaptive planning through **natural-language-based consultation**. It minimizes hallucination via automated data-to-knowledge-graph conversion and context engineering, and—tested with 8 language models on the three benchmarks TabFact, [WikiTableQuestions (150800)](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md), and FeTaQA—reports improvements of **20.2% on TabFact and 23.9% on WikiTQ, measured against the average of ten baseline methods** (Cohen's d > 1). Absolute scores are TabFact **84.0%** and WikiTQ **72.8%**; against the *strongest* baseline in each case the margin is **+2.0pp** and **+3.2pp**.

## Progression
- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803
- **prev** [JT-DA: Enhancing Data Analysis with Tool-Integrated Table Reasoning Large Language Models](251207_Paper_JT_DA_Enhancing_Data_Analysis_With_Tool_Integrated_Table_Reasoning_Large_Language_Models.md) · 251207
- **prev** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218
