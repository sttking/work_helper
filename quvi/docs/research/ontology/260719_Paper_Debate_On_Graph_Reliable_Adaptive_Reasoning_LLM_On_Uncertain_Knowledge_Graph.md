# Debate-on-Graph: Reliable and Adaptive Reasoning of Large Language Model on Uncertain Knowledge Graph

**Source** ECML-PKDD 2026 · 2026-07-19 · [original](https://arxiv.org/abs/2607.17266) · Peiji Yu, Xin Chen, Tianxing Wu (Southeast University)
**Difficulty** L2 · **Verdict** CORE

## Abstract
LLMs suffer hallucination and missing knowledge in QA; knowledge graphs have been used to enhance their reasoning. **But KGs often contain noise and errors, and existing KG-enhanced LLM approaches are generally unable to identify and filter such content — which can instead amplify hallucinations** and undermine reliable reasoning. **Uncertain knowledge graphs (UKGs)**, associating each triple with a **confidence score**, offer a direction. **Debate-on-Graph (DoG)** lets LLMs and UKGs collaborate adaptively: first a **heuristic search algorithm tailored for UKGs** extracts **reliable and question-relevant subgraphs**, reducing noise in retrieved knowledge; then a **Multi-Agent Debate** mechanism produces reliable answers through **adaptive adversarial debate**, exploiting the UKG's knowledge while preserving the reliability of retrieved evidence. Experiments on **four benchmark QA datasets** show DoG achieves **state-of-the-art performance over existing LLM reasoning methods and KG-based baselines**. Code: https://github.com/seucoin/Debate-on-Graph

## Progression
