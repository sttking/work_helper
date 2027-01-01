# GSM-Symbolic: Understanding the Limitations of Mathematical Reasoning in Large Language Models

**Source** arXiv preprint (Apple) · 2024-10-07 · [original](https://arxiv.org/abs/2410.05229) · Iman Mirzadeh, Keivan Alizadeh, Hooman Shahrokhi, Oncel Tuzel, Samy Bengio, Mehrdad Farajtabar (Apple)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper systematically tests whether LLMs' improving performance on the GSM8K math benchmark reflects genuine progress in mathematical reasoning. **Whereas [Chain-of-Thought Prompting (220128)](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) and [Let's Verify Step by Step (230531)](230531_Lets_Verify_Step_By_Step.md) sought to improve LLM reasoning ability, this paper uses symbolic templating of GSM8K to demonstrate empirically that SOTA LLMs' mathematical reasoning relies on pattern matching, with performance collapsing by up to 65% from a single irrelevant sentence.** It converts GSM8K's fixed problem set into **symbolic templates**, yielding the **GSM-Symbolic benchmark** that can generate unlimited variant problems that share the same logical structure but change only the numeric values, names, and context. The experiments show that all recent LLMs (1) exhibit **noticeable performance variance even when only the numbers change in a structurally identical problem**, (2) **degrade sharply as problem complexity increases**, and (3) suffer **up to a 65% performance drop from merely adding one sentence of irrelevant information**. This suggests that LLMs rely on **reproducing patterns from training data (pattern matching)** rather than genuine logical reasoning.

## Progression
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) · 230531
- **prev** [AI achieves silver-medal standard solving International Mathematical Olympiad problems](240725_blog_ai_solves_imo_problems_silver_medal_deepmind.md) · 240725
- **next** [Why Language Models Hallucinate](250904_Why_Language_Models_Hallucinate.md) · 250904
