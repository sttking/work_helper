# Early-Token Confidence Predicts Reasoning Quality in Multi-Agent LLM Debate

**Source** arXiv · 2026-06-09 · [original](https://arxiv.org/abs/2606.10307) · Ali Keramati, Justin Cheok, Jacob Horne, Mark Warschauer — **University of California, Irvine**
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Evaluating the reasoning quality of a multi-agent LLM system on open-ended tasks that have no reference answer is hard. This paper investigates whether the token-level log-probability of the decoding process — i.e., the model's intrinsic confidence signal — can *predict* the reasoning quality scored by an LLM-as-judge. Using a debate-based essay scoring framework, it compares several confidence proxies against rubric-based judge scores across two ASAP essay sets. The key finding is that **early-token confidence** — confidence within the *first few tokens* of the generation — is consistently the strongest predictor of reasoning quality, more so than full-sequence statistics. Analysis of the log-probability trajectory shows that the opening phase of generation is the most heterogeneous and therefore the most informative. The paper also observes a systematic asymmetry across agent roles — confidence-quality alignment is stronger in supportive reasoning than in adversarial critique. These results suggest that early decoding dynamics are a **lightweight yet effective signal** for estimating reasoning reliability in multi-agent LLM systems.

## Progression
