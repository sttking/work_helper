# Why Fine-Tuning Encourages Hallucinations and How to Fix It

**Source** arXiv preprint · 2026-04-16 · [original](https://arxiv.org/abs/2604.15574) · Guy Kaplan (Hebrew University of Jerusalem), Zorik Gekhman (Technion), Zhen Zhu (UIUC), Lotem Rozner (Hebrew University), Yuval Reif (Hebrew University), Swabha Swayamdipta (USC), Derek Hoiem (UIUC), Roy Schwartz (Hebrew University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Large language models tend to hallucinate factually incorrect statements ([Why Language Models Hallucinate (250904)](../foundations/250904_Why_Language_Models_Hallucinate.md) proves the statistical inevitability from a computational-learning-theory standpoint), and one of the core causes of such errors is exposure to new factual information through supervised fine-tuning (SFT).
**Whereas [Why SFT Fails (260411)](260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md) diagnosed SFT's failure as incomplete learning that "fails to reproduce the training data," this paper identifies the opposite-direction failure — the mechanism by which SFT, while exposing new facts, *encourages* hallucination — as localized interference between overlapping semantic representations, and mitigates it with a self-distillation SFT that suppresses output drift.** This work explores whether SFT-induced hallucination can be mitigated with tools from the continual learning literature. It proposes a **self-distillation-based SFT method** that, by regularizing output distribution drift, enables effective factual learning while minimizing hallucination over existing knowledge. It also shows that in settings where acquiring new knowledge is unnecessary, **parameter group freezing** can suppress factual plasticity, reducing hallucination while maintaining task performance. Finally, it analyzes the mechanism of SFT-induced hallucination through three hypotheses (capacity limitations, behavior cloning, localized interference), reveals that **interference between overlapping semantic representations** is the main cause, and shows that self-distillation succeeds by mitigating this interference.

## Progression
- **prev** [Grow, Don't Overwrite: Fine-tuning Without Forgetting](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · 260309
- **prev** [Supervised Fine-Tuning versus Reinforcement Learning: A Study of Post-Training Methods for Large Language Models](260314_SFT_Vs_RL_Study_Post_Training_Methods.md) · 260314
- **prev** [Why Supervised Fine-Tuning Fails to Learn: A Systematic Study of Incomplete Learning in Large Language Models](260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md) · 260411
- **prev** [Why Language Models Hallucinate](../foundations/250904_Why_Language_Models_Hallucinate.md) · 250904
- **next** [Fine-tuning vs. In-context Learning in Large Language Models: A Formal Language Learning Perspective](260425_Fine_tuning_vs_In_context_Learning_Formal_Language_Perspective.md) · 260425
- **peer** [Attention Amnesia in Hybrid LLMs: When CoT Fine-Tuning Breaks Long-Range Recall, and How to Fix It](260609_Paper_Attention_Amnesia_In_Hybrid_LLMs_When_CoT_Fine_Tuning_Breaks_Long_Range_Recall.md) · 260609
