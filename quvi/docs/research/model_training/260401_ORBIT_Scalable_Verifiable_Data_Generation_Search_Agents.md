# ORBIT: Scalable and Verifiable Data Generation for Search Agents on a Tight Budget

**Source** arXiv preprint · 2026-04-01 · [original](https://arxiv.org/abs/2604.01195) · Nandan Thakur, Zijian Chen, Xueguang Ma, Jimmy Lin — **David R. Cheriton School of Computer Science, University of Waterloo** — note **no arXiv HTML rendering exists**; use the PDF
**Difficulty** L3 · **Verdict** CORE
- **Artifacts**: code `github.com/castorini/orbit`, dataset + agents `huggingface.co/orbit-ai`

## Abstract

**ORBIT = Open-Web Reasoning for Information Retrieval Tasks.** A 4-stage framework that generates **20,147** reasoning-intensive queries with short verifiable answers **without any paid API service**. Through seed creation, QA generation, self-verification, and external verification, it synthesizes narrative-style questions requiring 4–5 reasoning hops across 15 domains, with verification drawn from the open web rather than Wikipedia alone. Training Qwen3-4B on a mixture containing ORBIT with GRPO yields **ORBIT-4B**, which reaches **49.1 average EM** across seven Wikipedia QA benchmarks — **+9.0 over Search-R1-4B** and **+4.3 over InfoSeeker-4B**.

⚠️ **How the "no paid API" constraint is actually met is the paper's most distinctive fact, and it is not an API story at all**: stages 2 and 3 are run through **DeepSeek-V3.1 in the consumer chat GUI at `chat.deepseek.com`, with the DeepThink and Search buttons enabled** — the authors explicitly thank "DeepSeek for providing an accessible chat interface with integrated web search." The acknowledgments also thank "the old but resilient **Nandan's 2018 Linux laptop** used to construct the ORBIT dataset." The claim is literally "even with minimal cost and **a single laptop**." Dataset *generation* is laptop-scale; only the GRPO *training* uses 4×H100 for 1–2 days.

## Progression
- **peer** [SynAE: A Framework for Measuring the Quality of Synthetic Data for Tool-Calling Agent Evaluations](../agent_evaluation/260522_Paper_SynAE_Framework_Measuring_Quality_Synthetic_Data_Tool_Calling_Agents.md) · 260522 · [State-Grounded Multi-Agent Synthetic Data Generation for Tool-Augmented LLMs](260615_Paper_State_Grounded_Multi_Agent_Synthetic_Data_Generation_For_Tool_Augmented_LLMs.md) · 260615
