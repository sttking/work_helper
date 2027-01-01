# LLM Evaluators Recognize and Favor Their Own Generations

**Source** ICML 2024 · 2024-04-15 · [original](https://arxiv.org/abs/2404.13076) · Arjun Panickssery (MATS), Samuel R. Bowman (NYU; Anthropic, PBC), Shi Feng (NYU — corresponding)
**Difficulty** L2 · **Verdict** CORE

## Abstract

The self-evaluation approach of using an LLM as an evaluator is actively used in many contexts — reward modeling, constitutional AI, self-refinement, and more. But when the same LLM acts as both evaluator and evaluatee, a new bias arises. One of these is **self-preference bias** — the phenomenon where an LLM evaluator gives higher scores to its own output even in situations where it judges on par with human annotators. This paper asks "is the LLM actually *recognizing* its own output and giving it a high score, or is it mere chance?" Experiments show that GPT-4 and Llama-2 exhibit a non-trivial level of self-recognition accuracy even without fine-tuning. Furthermore, the authors find that manipulating self-recognition ability via fine-tuning makes the strength of self-preference bias change linearly along with it, and that **"the causal explanation resists straightforward confounders."** Note the authors' own hedge: they state plainly that "the correlation doesn't by itself prove the causal hypothesis — validating the causal hypothesis would require mechanistic tools that do not exist for LLMs yet," so the contribution is *evidence toward* recognition→preference, not a demonstrated causal mechanism.

**Framing caveat the authors insist on**: they use "self" in the **prosaic, not intentional** sense — explicitly "without claiming that the LLMs have any notion or representation of itself." The two properties are defined so they can exist independently: an LLM can prefer texts it generated without recognizing that it generated them.

## Progression
- **prev** [Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena](230609_Paper_Judging_LLM_As_A_Judge_With_MT_Bench_And_Chatbot_Arena.md) · 230609 — Observing self-enhancement bias → identifying self-recognition as the cause
- **next** [Justice or Prejudice? Quantifying Biases in LLM-as-a-Judge](241003_Paper_Justice_Or_Prejudice_Quantifying_Biases_In_LLM_As_A_Judge.md) · 241003 — CALM's 12-type bias taxonomy vs this paper's single-bias causal mechanism (recognition -> preference)
- **empirical_backup** [G-Eval: NLG Evaluation using GPT-4 with Better Human Alignment](230329_Paper_G_Eval_NLG_Evaluation_GPT4_Better_Human_Alignment.md) · 230329
- **peer** [Self-Preference Bias in LLM-as-a-Judge](241029_Paper_Self_Preference_Bias_In_LLM_As_A_Judge.md) · 241029
- **see also** [A Diagnostic Framework and Multi-Evaluator Audit of Evaluator-Driven Preference Dynamics in Self-Adapting LLM Agents](260629_Paper_Diagnostic_Framework_Multi_Evaluator_Audit_Evaluator_Driven_Preference_Dynamics.md) · 260629
