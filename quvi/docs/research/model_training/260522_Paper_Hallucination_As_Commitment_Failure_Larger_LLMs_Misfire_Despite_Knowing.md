# Hallucination as Commitment Failure: Larger LLMs Misfire Despite Knowing the Answer

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.22007) · Jewon Yeom, Jaewon Sok, Heejun Kim, Seonghyeon Park, Jeongjae Park, Taesup Kim (Graduate School of Data Science, Seoul National University, and others)
**Difficulty** L3 · **Verdict** CORE

## Abstract
The authors challenge the assumption that hallucination stems from missing knowledge. Using a semantic framework that tracks whether the correct answer exists within the generation-time distribution, they show that 16-47% of Instruct hallucinations occur when substantial probability mass is already placed on the correct concept. Across Qwen and Llama from 0.8B to 72B — **in both Instruct and Base variants, 18 models total** — **"the rate rises monotonically with scale."** That trend is the title's claim and the reason the 16–47% figure is a range.

The comparison is matched rather than raw: failures are compared "against correct generations **with matched semantic support**", and there "the distinguishing factor is not whether the correct concept is represented, but **how its probability is distributed**: correct generations concentrate mass on a single surface form, hallucinations disperse it across alternatives." This sharpening asymmetry "extends across multi-token generation and is detectable in **pre-generation hidden states**."

The mechanism claim, stated causally: **"instruction tuning sharpens answer commitment with scale, making helpfulness and confident hallucination two consequences of the same underlying disposition."**

## Progression
- **see also** [When Small Tool-Using Agents Flag a Corrupted Result Yet Act On It: A Knowledge–Action Gap on Tabular and SQL Tools](../agent_evaluation/261203_Paper_When_Small_Tool_Using_Agents_Flag_A_Corrupted_Result_Yet_Act_On_It_A_Knowledge_Action_Gap_On_Tabular_And_SQL_Tools.md) · 261203
