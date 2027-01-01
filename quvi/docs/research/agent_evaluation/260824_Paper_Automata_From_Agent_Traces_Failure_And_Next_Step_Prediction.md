# Automata from Agent Traces: Failure and Next-Step Prediction

**Source** arXiv preprint · 2026-08-24 · [original](https://arxiv.org/abs/2608.23670) · Seonglae Cho, Franklin Cardenoso Fernandez, Umar Mohammed, Zekun Wu, Kleyton Da Costa, Ilham Wicaksono, Adriano Koshiyama (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The abstract carries the construction, the compactness/fitness/build-time figures, both prediction results and the harness-over-model conclusion. The twelve datasets, the state-abstraction procedure and the per-state feature set are not visible.

## Abstract

LLM agents execute multi-step tasks, but their **behavioral structure remains opaque**: long unstructured traces resist the safety auditing and runtime monitoring deployment requires. Existing approaches operate **per-trace or success-only**, so they miss the **cross-run topology** linking next-step and failure prediction. The paper collapses **an entire trace corpus into a single compact finite-state machine (FSM)** that serves as a structural substrate for otherwise unpredictable agent behavior. Across **twelve public datasets**, the FSMs are **compact (7–43 states)**, **replay held-out data at ≥0.997 fitness with near-identical topology across splits**, and **build in milliseconds**. For **next-step prediction**, FSM-state context **outperforms Agent Workflow Memory on every ground-truth-matched dataset**. For **failure prediction**, per-state behavioral features reach **held-out AUROC up to 0.94**, and an **online monitor ranks failing runs above passing ones from a partial trace**, triggering **early stopping well before completion**. The conclusion: **behavioral topology appears shaped more by the deployment harness than by the LLM**, giving a **model-agnostic structural primitive** for safety auditing and runtime monitoring.

## Progression
- **prev** [AgentTrails: Towards Trust and Reuse for Agentic Tasks](260721_Paper_AgentTrails_Towards_Trust_And_Reuse_For_Agentic_Tasks.md) · 260721 — cross-run quotient-graph alignment, descriptive only; here the topology becomes predictive