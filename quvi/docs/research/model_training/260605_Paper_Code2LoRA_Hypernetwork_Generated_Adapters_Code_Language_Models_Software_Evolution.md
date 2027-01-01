# Code2LoRA: Hypernetwork-Generated Adapters for Code Language Models under Software Evolution

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06492) · Liliana Hotsko, Yinxi Li, Yuntian Deng, Pengyu Nie (affiliations not stated)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Code language models need repository-level context to resolve imports·APIs·project conventions. Existing methods inject this knowledge either (a) as long inputs retrieved via RAG·dependency analysis, or (b) via per-repository fine-tuning / LoRA — the former incurs large inference-time token overhead, and the latter is costly at repository scale and **brittle to an evolving codebase**. This paper proposes **Code2LoRA**, a framework in which a **hypernetwork** *generates* a repository-specific LoRA adapter. It injects repository knowledge directly into the adapter weights, driving inference-time token overhead to 0, and replaces the cost of training a LoRA directly for each repository with a hypernetwork forward pass. It presents two variants — **Code2LoRA-Static** for a static snapshot, and **Code2LoRA-Evo**, which keeps the adapter up to date by updating a GRU hidden state at each code diff — and evaluates them on **RepoPeftBench**, composed of 604 Python repos. On the static track Code2LoRA-Static **matches the per-repository LoRA upper bound** it is meant to replace (63.8% cross-repo / 66.2% in-repo EM against that bound's 64.0 in-repo), and on the evolution track Code2LoRA-Evo reaches 60.3% cross-repo (+5.2 pp over a single shared LoRA) while **also exceeding the per-repo upper bound in-repo without per-repository training**.

## Progression
- **peer** [Compress then Merge: From Multiple LoRAs into One Low-Rank Adapter](260602_Compress_Then_Merge_From_Multiple_LoRAs_Into_One_Low_Rank_Adapter.md) · 260602
- **see also** [Fine-Tuning Regimes Define Distinct Continual Learning Problems](260423_Fine_Tuning_Regimes_Define_Distinct_Continual_Learning_Problems.md) · 260423
