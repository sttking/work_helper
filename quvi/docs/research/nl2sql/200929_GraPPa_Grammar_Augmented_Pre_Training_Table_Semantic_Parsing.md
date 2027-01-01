# GraPPa: Grammar-Augmented Pre-Training for Table Semantic Parsing

**Source** ICLR 2021 · 2020-09-29 · [original](https://arxiv.org/abs/2009.13845) · Tao Yu, Chien-Sheng Wu, Xi Victoria Lin, Bailin Wang, Yi Chern Tan, Xinyi Yang, Dragomir Radev, Richard Socher, Caiming Xiong (Yale University, Salesforce Research)
**Difficulty** L3 · **Verdict** CORE
- **Weights**: https://huggingface.co/Salesforce/grappa_large_jnt

## Abstract

Proposes a grammar-augmented pre-training method for table semantic parsing. To learn a compositional inductive bias in the joint representation of text and table data, it generates synthetic question-SQL pairs with a synchronous context-free grammar (SCFG) and pre-trains with a text-schema linking objective that predicts the grammatical role of table fields within SQL. It achieves "new state-of-the-art results on **four popular fully supervised and weakly supervised table semantic parsing tasks**", outperforming RoBERTa-large. The abstract's other claim is the one worth carrying: "our proposed pre-training strategy is **much data-efficient**" — the gain is largest where labelled data is scarce.

⚠️ Note the objective is **SSP (SQL semantic prediction)**, and MLM is included as a *regularizer* "to maintain the model's ability to represent real-world data", not as a co-equal contribution.

## Progression
- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405
- **prev** [TaBERT: Pretraining for Joint Understanding of Textual and Tabular Data](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) · 200517
- **next** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628
