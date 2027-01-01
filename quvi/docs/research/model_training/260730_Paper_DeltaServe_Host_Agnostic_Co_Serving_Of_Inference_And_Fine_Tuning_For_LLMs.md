# DeltaServe: Host-Agnostic Co-Serving of Inference and Fine-Tuning for LLMs

**Source** arXiv preprint · 2026-07-30 · [original](https://arxiv.org/abs/2607.28848) · Jiaxuan Chen, Ye Yuan, Xue Liu, Oana Balmau (McGill University); Jianshu She, Qirong Ho (MBZUAI); Rajat Ghosh, Karan Gupta (**Nutanix**) — the production trace comes from the industrial co-author
**Difficulty** L3 · **Verdict** STAR

## Abstract

LLM serving systems are provisioned for **peak load** to meet latency targets, so substantial GPU compute sits idle whenever traffic falls below peak. DeltaServe is a **host-agnostic co-serving design** that converts that idle inference capacity into **LoRA fine-tuning throughput** while preserving inference SLOs. It integrates with existing inference engines through a **compact hook interface requiring only multi-LoRA batching support**, exploits the shared execution structure between inference *prefill* and LoRA fine-tuning *forward passes*, and uses an **SLO-aware scheduler** that admits and executes fine-tuning only when sufficient inference headroom exists. The scheduler is driven by a **CUDA-graph-aware latency model** calibrated offline and refined online. DeltaServe is integrated with **vLLM, SGLang, and S-LoRA**. On a production trace, DeltaServe on vLLM delivers **2.9× higher fine-tuning throughput than LLMStation at 100% inference SLO compliance** (versus 85% for LLMStation), and **39% higher fine-tuning throughput than a vLLM+torchtune baseline**, using **no additional hardware** and maintaining full SLO compliance.

## Progression
