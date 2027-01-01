# DTS-SQL: Decomposed Text-to-SQL with Small Large Language Models

**Source** arXiv · 2024-02-02 · [original](https://arxiv.org/abs/2402.01117) · Mohammadreza Pourreza, Davood Rafiei (University of Alberta)
**Difficulty** L2 · **Verdict** CORE

## Abstract

To address the privacy concerns of relying on proprietary LLMs, the paper proposes a 2-stage fine-tuning approach that decomposes the text-to-SQL task into two simpler sub-tasks.
**Building on [Blar-SQL(240104)](240104_Blar_SQL_Faster_Stronger_Smaller_NL2SQL.md), which trained a 2-model decomposition cheaply with QLoRA, it separates schema linking from SQL generation and focuses fine-tuning on each, achieving Spider dev 85.5% with a 7B model — on par with GPT-4.**
Separating schema linking and SQL generation and training each with focused supervision achieves a **+3~7pp execution-accuracy** gain on 7B open-source models, showing performance comparable to the proprietary model (GPT-4). With DeepSeek 7B it records Spider dev 85.5% and test 84.4%.

## Progression
- **prev** [SQLCoder 2: Technical Insights for Fine-Tuning and Dataset Generation](240201_blog_defog_sqlcoder2_technical_details.md) · 240201
- **prev** [Blar-SQL: Faster, Stronger, Smaller NL2SQL](240104_Blar_SQL_Faster_Stronger_Smaller_NL2SQL.md) · 240104
- **next** [CodeS: Towards Building Open-source Language Models for Text-to-SQL](240226_CodeS_Open_Source_Language_Models_Text_to_SQL.md) · 240226
- **next** [SLM-SQL: An Exploration of Small Language Models for Text-to-SQL](250730_SLM_SQL_Exploration_Small_Language_Models_Text_to_SQL.md) · 250730 — NL-10: 7B two-stage decomposition FT -> 0.5-1.5B SFT+GRPO+corrective self-consistency
- **next** [DataGpt-SQL-7B: An Open-Source Language Model for Text-to-SQL](240924_DataGpt_SQL_7B_Open_Source_Language_Model_Text_to_SQL.md) · 240924 — differentiation: DTS-SQL decomposed small-model path vs DataGpt end-to-end SFT + preference learning
