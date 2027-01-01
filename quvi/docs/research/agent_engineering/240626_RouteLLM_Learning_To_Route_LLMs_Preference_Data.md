# RouteLLM: Learning to Route LLMs with Preference Data

**Source** ICLR 2025 · 2024-06-26 · [original](https://arxiv.org/abs/2406.18665) · Isaac Ong, Amjad Almahairi, Vincent Wu, Wei-Lin Chiang, Tianhao Wu, Joseph E. Gonzalez, M Waleed Kadous, Ion Stoica (UC Berkeley LMSYS, Anyscale)
**Difficulty** L2 · **Verdict** CORE

## Abstract
To address the performance-cost trade-off in LLM deployment, it proposes an efficient router model that dynamically selects between a strong and a weak model at inference time. Through a training framework leveraging human preference data and data augmentation techniques, it achieves more than 50% cost savings without quality degradation. The router exhibits strong transfer learning properties even across different model pairs.

## Progression
This paper develops [FrugalGPT(230509)](230509_FrugalGPT_How_To_Use_LLMs_Reducing_Cost.md)'s "per-query model selection" idea into a learning-based router. Whereas FrugalGPT had to train a per-task scorer, RouteLLM trains a general-purpose router by leveraging Chatbot Arena's large-scale human preference data. The key finding is the router's transfer learning ability to maintain performance even when the underlying model pair changes. It achieves over 2× cost reduction (3.66× on MT Bench at 95% quality; 1.4-1.5× on MMLU/GSM8K), and presents a practical implementation path for per-node or per-query-complexity model routing in agent systems like QUVI.

- **prev** [FrugalGPT: How to Use Large Language Models While Reducing Cost and Improving Performance](230509_FrugalGPT_How_To_Use_LLMs_Reducing_Cost.md) · 230509
- **next** [RPRA: Predicting an LLM-Judge for Efficient but Performant Inference](../agent_evaluation/260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md) · 260414
- **next** [Making Fable Cheaper Than Opus](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) · 260713 — RouteLLM routes per-query by tier price; this holds routing constant and varies management style instead
- **next** [Introducing Cursor Router](260722_Blog_Introducing_Cursor_Router.md) · 260722
