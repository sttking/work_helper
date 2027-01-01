# SmBoP: Semi-autoregressive Bottom-up Semantic Parsing

**Source** NAACL 2021 · 2020-10-23 · [original](https://arxiv.org/abs/2010.12412) · Ohad Rubin, Jonathan Berant (Tel Aviv University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

As an alternative to top-down auto-regressive decoding — the standard approach to semantic parsing — this paper proposes a semi-autoregressive bottom-up parser (SmBoP). At decoding step t it simultaneously constructs the top-K subtrees of height ≤ t, achieving logarithmic rather than linear runtime complexity. On the Spider **test** set it records **71.1% denotation accuracy and 69.5% exact match** — a new state of the art in denotation accuracy, though 0.1 EM behind RAT-SQL+GraPPa, which shares its encoder. Decoding is **2.23× faster** (**1.55×** once the encoder is counted), and training takes "slightly more than one day" against 5–6 days for RAT-SQL.

## Progression
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **next** [KaggleDBQA: Realistic Evaluation of Text-to-SQL Parsers](210622_KaggleDBQA_Realistic_Evaluation_Text_to_SQL.md) · 210622
- **next** [PICARD: Parsing Incrementally for Constrained Auto-Regressive Decoding from Language Models](210910_PICARD_Constrained_Auto_Regressive_Decoding.md) · 210910
- **see also** [The Nuts and Bolts of Natural Language to SQL Translation: A Systematic Analysis of Model Pipeline Optimisation Approaches and their Interactions](260712_Paper_Nuts_And_Bolts_Of_NL2SQL_Systematic_Analysis_Pipeline_Optimisation_Interactions.md) · 260712
