# Polaris: A Godel Agent Framework for Small Language Models through Experience-Abstracted Policy Repair

**Source** arXiv · 2026-03-24 · [original](https://arxiv.org/abs/2603.23129) · Aditya Kakade, Vivek Srivastava, Shirish Karande (**TCS Research, India**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Gödel agents realize recursive self-improvement: an agent inspects its own policy and traces and modifies that policy within a tested loop. **Polaris** is a Gödel agent for compact models that performs **policy repair through experience abstraction**. It turns failures into policy updates through a structured cycle of analysis, strategy formation, abstraction, and minimal code patch repair with conservative checks. Unlike response-level self-correction or parameter tuning, Polaris makes **policy-level changes** as small, auditable patches; these patches persist in the policy and are reused on unseen instances within the same benchmark. As part of the loop, the agent engages in **meta-reasoning**: it explains its own errors, proposes a concrete policy revision, and then updates the policy. To enable cumulative policy refinement, it introduces **experience abstraction**, distilling failures into compact, reusable strategies and transferring them to unseen instances. On MGSM, DROP, GPQA, and LitBench (arithmetic reasoning, compositional reasoning, graduate-level problem solving, creative-writing evaluation), a 7B-parameter model equipped with Polaris achieves consistent performance gains over the base policy and competing baselines.

⚠️ **"Consistent gains" is the abstract's word and the run tables do not support it.** Across 10 independent runs per dataset, Polaris on Qwen2.5-7B-Instruct is **successful in 3–6 of 10** and **outright unsuccessful (OOM, infinite loops, hallucinated tool calls) in 2–6 of 10**. On DROP at N=5 the modal outcome is failure (6/10 unsuccessful, 3 successful). What is consistent is the *direction of improvement in the runs that work*, not the frequency of working. §5 is titled around this honestly: **"Self-evolution under constrained setting is challenging."**

Three further framings the earlier summary carried forward need qualifying:

- **This is not "a 7B model," it is *this* 7B model.** DeepSeek-Coder-6.7B-Instruct, Llama-3.1-8B-Instruct, and Mistral-7B-Instruct-v0.3 — comparable parameter counts — **"consistently failed"** due to limited tool-calling and meta-reasoning. Polaris's viability tracks a specific model's tool-use competence, not a parameter budget.
- **The paper's own scaling results argue *against* the SLM thesis.** Qwen3-8B gives more successful and more stable runs; **devstral-small-2 (24B, 4-bit)** shows "consistently stable evolution behavior, with very few unsuccessful runs, **none attributable to out-of-memory**," and the authors conclude that most low-budget failures were "attributable to resource constraints rather than fundamental limitations of the evolution process." The honest reading is that Polaris *survives* compression to 7B; it does not prefer it.
- **The guardrails were deliberately left out.** "We intentionally omitted guardrails such as rollbacks, stronger static validation, and long-term memory stabilization to observe the raw dynamics of experience-driven policy evolution." So the "conservative checks" in the loop are validation before patching — **there is no rollback and no checkpointing**, which the devstral section names as the fix for its one remaining failure mode.

## Progression
- **prev** [The Darwin Gödel Machine](250530_Darwin_Godel_Machine.md) · 250530
- **prev** [HyperAgents](260317_HyperAgents.md) · 260317
- **prev** [Eval awareness in Claude Opus 4.6's BrowseComp performance](../agent_evaluation/260306_blog_eval_awareness_browsecomp_anthropic.md) · 260306
- **peer** [Towards Persistent Case-Based Memory for Autonomous Data Science: A CBR-Augmented R&D-Agent with a Locally Deployable Small Language Model](../context_memory/260604_Towards_Persistent_Case_Based_Memory_For_Autonomous_Data_Science.md) · 260604
