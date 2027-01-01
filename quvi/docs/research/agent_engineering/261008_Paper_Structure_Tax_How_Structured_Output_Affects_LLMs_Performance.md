# Structure Tax: How Structured Output affects LLMs Performance

**Source** AACL-IJCNLP 2026 (Main) · 2026-10-08 · [original](https://arxiv.org/abs/2610.12056) · Vineet Kumar, Kanishka, Bhuvanesh Mandora (PayPal Artificial Intelligence)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Prior work treats the accuracy lost when an LLM is forced to answer in JSON or XML as an inherent "structure tax". This paper re-examines that claim across five models (GPT-4o, Gemini-Flash-2.0, Claude-Sonnet-4.5, Llama-3.1-8B, Gemma3-4B) and four datasets chosen along a continuum of intrinsic task structure (Spider at the high end, GSM8K in the middle, MMLU and LogicBench at the low end), measuring task accuracy, confidence calibration and hidden-state geometry. The tax turns out to depend on schema design, specifically field ordering, rather than on structure itself. Placing the reasoning field before the answer field matches or exceeds free-form accuracy, while answer-first ordering causes steep drops, worst in the small open models: on GSM8K, answer-first XML falls to about 11% for both small models against 83–87% reasoning-first. The ordering effect scales with the task's reasoning depth and is negligible on Spider, where SQL grammar already supplies the structure and free-form stays competitive for three of five models. Within reasoning-first, XML beats JSON by up to 12.2 points. Reasoning-first schemas also improve calibration, and CKA shows correct and incorrect answers more separable in middle layers. The authors conclude the question is how to structure output, not whether.
