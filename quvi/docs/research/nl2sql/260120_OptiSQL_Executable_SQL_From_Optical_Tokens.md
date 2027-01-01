# OptiSQL: Executable SQL Generation from Optical Tokens

**Source** arXiv · 2026-01-20 · [original](https://arxiv.org/abs/2601.13695) · Sifan Li^†‡, Hongkai Chen^‡, Yujun Cai^§, Liyang Chen^‡♭, Qingwen Ye^‡, Yiwei Wang^† (†University of California, Merced · ‡**vivo Mobile Communication Co., Ltd.** · §University of Queensland · ♭UCLA)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Existing Text-to-SQL presupposes that tables are provided as schema/content in **fully linearized text** form, yet in real-world scenarios tables often exist as **visual artifacts** in documents or web pages.
**Where [Semantic Caching (260116)](260116_Semantic_Caching_Intent_Driven_Context_NL2Code.md) cut tokens by 40-60% via query-semantic-level caching, OptiSQL changes the input representation itself, compressing tables into compact optical tokens to cut input tokens by more than 10x.**
OptiSQL is a vision-driven framework that directly generates executable SQL from a table image and natural-language question using **compact optical tokens**. An OCR-based visual encoder compresses the table structure and content into a small number of optical tokens, and a pretrained decoder generates SQL. On a visualized version of Spider 2.0-Snow, it cuts table input tokens by **more than 10x** while maintaining strong execution accuracy, and also demonstrates robustness to visual perturbations.

## Progression
- **prev** [Semantic Caching: Intent-Driven Context Engineering for NL2Code](260116_Semantic_Caching_Intent_Driven_Context_NL2Code.md) · 260116
- **prev** [TableCache: Primary Foreign Key Guided KV Cache Precomputation for Low Latency Text-to-SQL](260113_TableCache_PK_FK_Guided_KV_Cache.md) · 260113
- **see also** [ReFoRCE: A Text-to-SQL Agent with Self-Refinement, Consensus Enforcement, and Column Exploration](250202_Paper_ReFoRCE_A_Text_To_SQL_Agent_With_Self_Refinement_Consensus_Enforcement_And_Column_Exploration.md) · 250202 · [A Table Is Worth 64 Tokens: Pixel-level Compression for Multi-Table Document Question Answering](../context_memory/260827_Paper_A_Table_Is_Worth_64_Tokens_Pixel_Level_Compression_For_Multi_Table_Document_Question_Answering.md) · 260827
