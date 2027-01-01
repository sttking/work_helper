# AttnLink: Turning Attention into Schema Links for Text-to-SQL

**Source** arXiv preprint · 2026-08-01 · [original](https://arxiv.org/abs/2608.00693) · Jinwang Song, Tao Liu, Haowen Zheng, Xiangheng Li, Yifan Li, Hongying Zan (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The body below was reconstructed from the abstract; per-variant ablations, the exact attention layer/head selection, and the generator matrix behind "seven of nine settings" are unverified.

## Abstract

Schema linking is a critical component of Text-to-SQL, but existing approaches trade off three properties that are hard to hold together: contextual modeling capacity, score-based controllability, and inference efficiency. **AttnLink** converts an LLM's **internal attention** into continuous relevance scores for schema items — it reads the attention from the **generation-start position** to candidate schema spans, so **all candidates are ranked in a single prefill pass with no autoregressive decoding**. Two variants: **AttnLink-U** probes pretrained attention with no parameter updates; **AttnLink-S** supervises the attention distribution against gold schema items, combining a **set-mass objective** with an **adaptive probability-floor regularizer** to keep coverage when several schema items are relevant. Because the output is a continuous score, precision/recall is controlled **post-hoc** via temperature scaling and cumulative-mass selection. Reported: mAP **99.22 / 95.95 / 83.29** on Spider / BIRD / Spider2-SQLite at **millisecond-scale** linking latency, and best-or-tied-best downstream execution accuracy in **7 of 9** generator × dataset settings.

## Progression
- **prev** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628 — reads attention directly instead of training a probe over representations
- **rival** [IBM Text-to-SQL Generator Tops Leaderboard](240711_IBM_Granite_Text2SQL.md) · 240711 — same precision/recall knob without ExSL's trained classifier head
- **peer** [CHS-SQL: A Text-to-SQL approach based on Confidence-Guided Heuristic Search Schema Linking process](260617_Paper_CHS_SQL_Confidence_Guided_Heuristic_Search_Schema_Linking.md) · 260617
