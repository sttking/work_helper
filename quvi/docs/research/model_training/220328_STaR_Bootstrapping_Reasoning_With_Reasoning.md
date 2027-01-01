# STaR: Bootstrapping Reasoning With Reasoning

**Source** NeurIPS 2022 · 2022-03-28 · [original](https://arxiv.org/abs/2203.14465) · Eric Zelikman, Yuhuai Wu, Jesse Mu, Noah D. Goodman (Stanford University)
**Difficulty** L2 · **Verdict** STAR

## Abstract

In large language models, chain-of-thought reasoning can be elicited via few-shot prompting, but this ability is limited in smaller models. **STaR (Self-Taught Reasoner)** is a bootstrapping technique in which a model **improves itself through self-generated reasoning** by combining a few rationale examples with a large dataset that has answers. The core process repeats: (1) generate rationales with a few-shot prompt, (2) filter to keep only rationales that reach the correct answer, (3) for incorrect ones, provide the correct answer as a hint to regenerate the rationale (rationalization), and (4) fine-tune the model on the collected rationales. On CommonsenseQA a 6B GPT-J reaches **72.5%, on par with a directly fine-tuned GPT-3 175B (73.0%) — a model 30x larger** — progressively improving reasoning ability without external rationale annotations. Rationalized rationales are trained on **without the hint in the prompt**, so the model must learn to produce them unaided.

## Progression
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](../foundations/220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **next** [Large Language Models are Zero-Shot Reasoners](../foundations/220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) · 220524
- **next** [Reasoning Through Chess: How Reasoning Evolves from Data Through Fine-Tuning and Reinforcement Learning](260406_Reasoning_Through_Chess_How_Reasoning_Evolves.md) · 260406
- **next** [Learning to Reason with LLMs](../foundations/240912_blog_learning_to_reason_with_llms_openai.md) · 240912 — Self-generated rationale → the o1 training branch
- **next** [A Minimalist Approach to LLM Reasoning: from Rejection Sampling to Reinforce](250415_Minimalist_LLM_Reasoning_Rejection_Sampling_To_Reinforce.md) · 250415 — Reinforce-Rej shares STaR's rejection philosophy and adds difficulty filtering (named in diff table)
- **next** [Selective Left-Shift: Turning Test-Time Compute and Difficulty-based Curation into Training Data for Low-Resource Code Generation](260708_Paper_Selective_Left_Shift_Test_Time_Compute_And_Difficulty_Curation_Into_Training_Data.md) · 260708 — manufactures the correct solutions with compiler/test feedback because the model cannot bootstrap them in an LRPL
