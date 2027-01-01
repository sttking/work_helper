# Fine-tuning vs. In-context Learning in Large Language Models: A Formal Language Learning Perspective

**Source** arXiv preprint · 2026-04-25 · [original](https://arxiv.org/abs/2604.23267) · Bishwamittra Ghosh, Soumi Das, Till Speicher, Qinyuan Wu, Mohammad Aflah Khan, Deepak Garg, Krishna P. Gummadi (Max Planck Institute for Software Systems, Germany), Evimaria Terzi (Boston University, USA)
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLMs operate in two fundamental learning modes — fine-tuning (FT) and in-context learning (ICL) — and key questions remain about which gives greater language proficiency and whether their inductive biases differ.
**Where [Why Fine-Tuning Encourages Hallucinations(260416)](260416_Why_Fine_Tuning_Encourages_Hallucinations_And_How_To_Fix_It.md) diagnosed the failure mechanism of FT alone (interference-based hallucination), this paper designs a formal-language testbed that can compare FT head-to-head with ICL, and under contamination-free control quantifies that FT is superior in in-distribution proficiency but equal to ICL on OOD.**
Prior comparisons were mixed and inconclusive because their settings were inconsistent. The authors propose a **formal language learning task** to secure a precise language boundary, controlled string sampling, and the absence of data contamination, and introduce a discriminative test that counts success when a higher generation probability is assigned to in-language strings. Results: (a) FT shows higher proficiency than ICL in in-distribution generalization, but the two are equal out-of-distribution. (b) Inductive bias is similar at partial-learning points but diverges at high proficiency. (c) ICL is strongly sensitive to model size, family, and token vocabulary, whereas FT is not.

**Scale of the study (from the paper, not the abstract):** **18 open-source LLMs across 6 families** (Mistral, Llama, Qwen, Gemma, Pythia, OPT), **0.5B–13B parameters**, on **6 formal languages L₁–L₆** generated from **hierarchical probabilistic context-free grammars (HPCFGs)** — two distinct HPCFGs × three distinct alphabet sets. All experiments use **non-instruction-tuned base models** and **full fine-tuning**.

## Progression
- **prev** [Why Fine-Tuning Encourages Hallucinations and How to Fix It](260416_Why_Fine_Tuning_Encourages_Hallucinations_And_How_To_Fix_It.md) · 260416
- **next** [A Close Look At World Model Recovery In Supervised Fine-Tuned LLM Planners](260602_A_Close_Look_At_World_Model_Recovery_In_Supervised_Fine_Tuned_LLM_Planners.md) · 260602
- **next** [Supervised Fine-Tuning vs. In-Context Learning: An Equilibrium Analysis of LLM Personalization under Congestion](260715_Paper_Supervised_Fine_Tuning_Vs_In_Context_Learning_An_Equilibrium_Analysis.md) · 260715 — 260425 measures the ICL-vs-SFT boundary empirically on a formal-language testbed; this derives it analytically from coverage and null-space SNR, making the formal-language OOD tie a special case
- **next** [Weightless Fine-Tuning: Personalizing LLMs via Logit-Space Transport](260811_Paper_Weightless_Fine_Tuning_Personalizing_LLMs_Via_Logit_Space_Transport.md) · 260811 — formal characterization of the two modes; logit-space transport is a third the formalism does not cover
- **see also** [Where Should Learning Live? Regret Analysis for Text, Parameter, and Joint Adaptation](261106_Paper_Where_Should_Learning_Live_Regret_Analysis_For_Text_Parameter_And_Joint_Adaptation.md) · 261106
