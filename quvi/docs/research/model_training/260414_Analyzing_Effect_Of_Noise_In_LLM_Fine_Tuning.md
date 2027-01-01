# Analyzing the Effect of Noise in LLM Fine-tuning

**Source** arXiv preprint · 2026-04-14 · [original](https://arxiv.org/abs/2604.12469) · Lingfang Li, Procheta Sen
**Difficulty** L1 · **Verdict** KEEP

## Abstract

This paper systematically analyzes how various forms of noise in fine-tuning data (annotation errors, preprocessing artifacts, automatic-collection noise) affect an LLM's internal learning dynamics.
**Whereas 「Calibration Collapse Sycophancy(260412)」 diagnosed the FT failure where the *reward signal* (sycophancy GRPO) breaks calibration, this paper shifts to *data noise*, introducing three controlled perturbations — label/grammatical/typographical — and shows on GPT-2, Qwen2, and Llama-2 that label noise causes the largest degradation and that its impact is localized to task-specific layers.** Across 3 pretrained model families (GPT-2, Qwen2, Llama-2) and 3 NLP tasks, it introduces 3 controlled perturbations — label noise, grammatical noise, typographical noise — and analyzes not only task-level performance but also layer-wise representation changes and attention patterns. Label noise consistently causes the largest performance degradation, while grammatical noise and typographical noise sometimes show a mild regularization effect. It also finds that the noise impact is localized to task-specific layers, with the attention structure remaining relatively stable.

## Progression
- **prev** [LESS: Selecting Influential Data for Targeted Instruction Tuning](240206_LESS_Selecting_Influential_Data_For_Targeted_Instruction_Tuning.md) · 240206
- **see also** [A Risk Decomposition Framework for Pre-Hoc Fine-Tuning Prediction](260616_Paper_A_Risk_Decomposition_Framework_For_Pre_Hoc_Fine_Tuning_Prediction.md) · 260616
