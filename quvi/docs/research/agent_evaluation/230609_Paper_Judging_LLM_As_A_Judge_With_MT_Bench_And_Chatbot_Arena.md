# Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena

**Source** NeurIPS 2023 Datasets and Benchmarks Track · 2023-06-09 · [original](https://arxiv.org/abs/2306.05685) · Lianmin Zheng, Wei-Lin Chiang, Ying Sheng, Siyuan Zhuang, Zhanghao Wu, Yonghao Zhuang, Zi Lin, Zhuohan Li, Dacheng Li, Eric P. Xing, Hao Zhang, Joseph E. Gonzalez, Ion Stoica (UC Berkeley, UC San Diego, Carnegie Mellon University, Stanford, MBZUAI / LMSYS)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This is the first study to systematically validate the practicality and limitations of the LLM-as-a-Judge approach, which uses an LLM as an automated evaluator. By building two complementary benchmarks — MT-Bench (80 multi-turn questions) and Chatbot Arena (roughly 30,000 crowd-sourced votes) — the authors confirm that a GPT-4 judge **matches or exceeds human-human agreement** — 85% vs 81% on MT-Bench and 95% vs 87% on Chatbot Arena, with ties excluded (70–72% when ties are counted). This demonstrates that LLM-as-judge is a practical, scalable means of evaluating chat models. At the same time, the study identifies and quantifies concrete failure modes of the judge, including position bias, verbosity bias, self-enhancement bias, and limited grading ability in math and reasoning. This paper is a foundational reference that justifies the LLM-as-judge paradigm and provides the starting point for subsequent research on judge bias.

## Progression
- **next** [Justice or Prejudice? Quantifying Biases in LLM-as-a-Judge](241003_Paper_Justice_Or_Prejudice_Quantifying_Biases_In_LLM_As_A_Judge.md) · 241003 — CALM extends the judge bias MT-Bench first documented into a 12-type taxonomy
- **next** [Self-Preference Bias in LLM-as-a-Judge](241029_Paper_Self_Preference_Bias_In_LLM_As_A_Judge.md) · 241029 — The first documentation of self-enhancement bias → Self-Preference quantifies it across 8 LLMs
- **next** [LLM Evaluators Recognize and Favor Their Own Generations](240415_Paper_LLM_Evaluators_Recognize_And_Favor_Their_Own_Generations.md) · 240415 — Observing self-enhancement bias → identifying self-recognition as the cause
- **next** [Trust or Escalate: LLM Judges with Provable Guarantees for Human Agreement](240725_Paper_Trust_Or_Escalate_LLM_Judges_Provable_Guarantees_Human_Agreement.md) · 240725 — Refines MT-Bench's unconditional judge into selective TRUST/ESCALATE with a human-agreement guarantee
