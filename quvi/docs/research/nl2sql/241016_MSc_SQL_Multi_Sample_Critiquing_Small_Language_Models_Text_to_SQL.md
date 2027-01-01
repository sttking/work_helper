# MSc-SQL: Multi-Sample Critiquing Small Language Models For Text-To-SQL Translation

**Source** arXiv preprint · 2024-10-16 · [original](https://arxiv.org/abs/2410.12916) · Satya Krishna Gorti, Ilan Gofman, Zhaoyan Liu, Jiapeng Wu, Noël Vouitsis, Guangwei Yu, Jesse C. Cresswell, Rasa Hosseinzadeh
**Difficulty** L2 · **Verdict** CORE

## Abstract

To solve the problems of depending on large closed models like GPT-4 in Text-to-SQL (accessibility, privacy, latency), this work proposes MSc-SQL, an approach based on **small open-source models**. **In the NL-8 candidate-selection progression, after [MCS-SQL(240513)](240513_MCS_SQL_Multiple_Prompts_Multiple_Choice_Selection.md) proposed a large candidate pool of 5 prompts × 20 responses, this work optimizes candidate selection with a trainable critique model in an SLM setting.** The core idea is to **sample multiple candidate SQLs** and then introduce a model that **critiques** them using relevant metadata. By having the critique model evaluate multiple outputs simultaneously to select the best SQL, it achieves SOTA performance relative to other open-source models while maintaining a level competitive with large models at far lower cost.

## Progression
- **prev** [MCS-SQL: Leveraging Multiple Prompts and Multiple-Choice Selection For Text-to-SQL](240513_MCS_SQL_Multiple_Prompts_Multiple_Choice_Selection.md) · 240513
- **next** [Residual Skill Optimization for Text-to-SQL Ensembles](260522_Residual_Skill_Optimization_Text_to_SQL_Ensembles.md) · 260522
- **next** [Knowledge Distillation for Low-Resource Open-source Text-to-SQL Model](260513_Knowledge_Distillation_LowResource_OpenSource_TextToSQL_Model.md) · 260513
- **next** [Data-aware candidate selection in NL2SQL translation via small separating instances](260512_Paper_Data_Aware_Candidate_Selection_NL2SQL_Small_Separating_Instances.md) · 260512
- **next** [KwaiSQL: Preference-Optimized Selection for Enhanced Text-to-SQL Generation](261127_Paper_KwaiSQL_Preference_Optimized_Selection_For_Enhanced_Text_To_SQL_Generation.md) · 261127 — MSc-SQL shares a backbone but keeps separate generator and critic checkpoints; KwaiSQL merges them into one
