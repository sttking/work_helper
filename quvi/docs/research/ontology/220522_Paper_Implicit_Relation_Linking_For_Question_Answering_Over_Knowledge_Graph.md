# Implicit Relation Linking for Question Answering over Knowledge Graph

**Source** Findings of ACL 2022 · 2022-05-22 · [original](https://arxiv.org/abs/2611.36897) · Yao Zhao, Jiacheng Huang, Wei Hu (Nanjing University), Qijin Chen, Xiaoxia Qiu, Chengfu Huo, Weijun Ren (Alibaba Group)
**Difficulty** L1 · **Verdict** KEEP
⚠️ **Date**: arXiv v1 was posted 2026-11-27, but the paper is ACL 2022 Findings. It is dated here by the venue (ACL 2022 opened 2022-05-22), so it is a 2022 work and not a new 2026 result.

## Abstract

Relation linking (RL) maps the relations expressed in a natural-language question to the corresponding relations in a knowledge graph (KG). It is a core module of KBQA. Existing methods rely mainly on textual similarity. Because natural language is ambiguous and KGs are incomplete, many relations are expressed only implicitly and do not correspond to any single KG relation. ImRL links relation phrases to KG relation paths instead of single relations. Its path-ranking model aligns phrase and path in two spaces: textual (BERT word embeddings) and structural (RotatE KG embeddings over DBpedia). A gated attention mechanism injects prior knowledge from external paraphrase dictionaries for phrases with vague meaning. The authors evaluate on LC-QuAD and QALD-9 and on PathSQ, a new dataset made entirely of implicit-relation questions. ImRL reports state-of-the-art results on LC-QuAD and QALD-9. On QALD-9 it reaches F1 0.48 on explicit-relation questions (94%) and 0.47 on implicit ones (6%), and it leads on all three metrics on PathSQ, where the baselines score poorly. In the ablation, word embeddings matter more than KG embeddings (F1 −0.09 vs. −0.04 when removed).
