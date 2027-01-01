# TuneAhead: Predicting Fine-tuning Performance Before Full Training Begins

**Source** arXiv preprint · 2026-06-16 · [original](https://arxiv.org/abs/2606.17660) · Yuxiang Luo, Haonan Long, Chen Wang, Qiqi Duan, Xiaotian Lin, Yanwei Xu, Yuyu Luo, Weikai Yang, Nan Tang (**HKUST (Guangzhou); Huawei Technologies**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM fine-tuning is compute-intensive and error-prone — performance depends sensitively on data quality and hyperparameter choices, and a naively launched run can even *worsen* the model. This raises a practical question: **can fine-tuning performance be predicted before committing resources to a full training run?** This paper proposes **TUNEAHEAD**, a lightweight framework for pre-hoc (ahead-of-time) prediction of fine-tuning performance. It encodes each candidate run as a meta-feature vector combining a *static dataset descriptor* with *dynamic probe features* extracted from a short standard *probe*, a predictor maps this to a performance estimate, and SHAP-based attribution interpretably diagnoses "which features drive the prediction." Validated with 1,300+ fine-tuning runs on Qwen2.5-7B-Instruct, it consistently surpasses strong baselines such as Early-Stop Extrapolation and ProxyLM. On 370 held-out test runs, RMSE is 1.47%p, and 95.1% of predictions fall within ±3%p of the actual score. This accurate continuous prediction practically supports a **go/no-go screening policy** that reduces unnecessary full fine-tuning while preserving most promising runs.

## Progression
- **next** [SFGA: A Statistics-First Gating Architecture with Adjudicative Escalation for Trustworthy SFT Data Procurement](260721_Paper_SFGA_A_Statistics_First_Gating_Architecture_With_Adjudicative_Escalation_For_Trustworthy_SFT_Data_Procurement.md) · 260721
- **peer** [A Risk Decomposition Framework for Pre-Hoc Fine-Tuning Prediction](260616_Paper_A_Risk_Decomposition_Framework_For_Pre_Hoc_Fine_Tuning_Prediction.md) · 260616
- **see also** [Data Difficulty and the Generalization-Extrapolation Tradeoff in LLM Fine-Tuning](260513_Paper_Data_Difficulty_Generalization_Extrapolation_Tradeoff_LLM_Fine_Tuning.md) · 260513
