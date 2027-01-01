# CodeS: Towards Building Open-source Language Models for Text-to-SQL

**Source** SIGMOD 2024 · 2024-02-26 · [original](https://arxiv.org/abs/2402.16347) · Haoyang Li, Jing Zhang, Hanbing Liu, Ju Fan, Xiaokang Zhang, Jun Zhu, Renjie Wei, Hongyan Pan, Cuiping Li, Hong Chen (Renmin University of China)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**In the context where [DTS-SQL(240202)](240202_DTS_SQL_Decomposed_Text_to_SQL_With_Small_LLMs.md) proved the decomposition approach with 7B fine-tuning,** a series of Text-to-SQL-specialized open-source models (1B–15B). Based on StarCoder, it performs **incremental pre-training** on a 21.5GB SQL corpus and constructs prompts with a schema filter + value retriever. With **bidirectional data augmentation** (Q→SQL + SQL→Q), it achieves domain adaptation from only 30 manual annotations. SFT CodeS-7B surpasses DIN-SQL+GPT-4 on Spider (85.4% vs 82.8%).

## Progression
- **prev** [SQLCoder 2: Technical Insights for Fine-Tuning and Dataset Generation](240201_blog_defog_sqlcoder2_technical_details.md) · 240201
- **prev** [DTS-SQL: Decomposed Text-to-SQL with Small Large Language Models](240202_DTS_SQL_Decomposed_Text_to_SQL_With_Small_LLMs.md) · 240202
- **next** [Synthesizing Text-to-SQL Data from Weak and Strong LLMs (SENSE)](240806_SENSE_Synthesizing_Text_to_SQL_Data_Weak_Strong_LLMs.md) · 240806
- **next** [DataGpt-SQL-7B: An Open-Source Language Model for Text-to-SQL](240924_DataGpt_SQL_7B_Open_Source_Language_Model_Text_to_SQL.md) · 240924
