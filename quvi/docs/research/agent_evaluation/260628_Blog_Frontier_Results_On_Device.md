# Frontier results, on device

**Source** AI Engineer (RL Nabors, Arize) · 2026-06-28 · [original](https://www.youtube.com/watch?v=fWXJM-J0ZB8) · RL Nabors (Rachel Lee Nabors) — Arize (developer experience; formerly React core team, Mozilla/MDN, Microsoft Edge, W3C; builds Mima; talk at AI Engineer World's Fair 2026, "AI Engineer" channel)
**Difficulty** L3 · **Verdict** KEEP

## Summary
- A measurement-driven case for replacing most frontier-model calls with small, local, on-device models — plus a repeatable framework for deciding *when* you safely can.
- Frontier-by-default carries four hidden bills: security, latency, cost and availability.
- The method is "prototype big, deploy small": prove it on the largest model, set criteria with a golden dataset, test small→large, then pick the **SAGE** model — Small And Good Enough.

## Progression
This is the practitioner, eval-in-hand instantiation of the collection's small-model line. Its authority is [「How Small Language Models Are Key to Scalable Agentic AI」](../agent_engineering/250829_blog_nvidia_slm_scalable_agentic_ai.md) — the NVIDIA piece Nabors explicitly cites, whose thesis (most agent subtasks are repetitive/specialized, so deploy SLMs as workers and reserve LLMs for hard reasoning; a Llama-class SLM runs 10–30× cheaper) is exactly what she operationalizes with a golden dataset and a latency budget. Methodologically it is an Arize/Phoenix workshop built on golden datasets, capability evals, and LLM-as-judge (with the warning to *open the traces and check the judge*), and Nabors points it at a single, high-value decision — small-and-local vs frontier. Her "test small→large, plot accuracy against latency, pick the SAGE model" is the individual-developer version of the model×task cost-quality frontier in 「Evaluating performance and efficiency of the GitHub Copilot agentic harness across models and tasks」 (variance-aware ±1σ ellipses, auto per-task model selection). Finally, her empirical result that a 3B open model reaches frontier-adjacent quality on a real task echoes 「Open Models have crossed a threshold」 (open models matching closed frontier on agent tasks at 8–10× lower cost, 4× lower latency) — measured, not asserted.

- **peer** [Agentic coding without the cloud: evaluating open-weight large language models on longitudinal data preparation tasks](260723_Paper_Agentic_Coding_Without_The_Cloud_Evaluating_Open_Weight_Large_Language_Models_On_Longitudinal_Data_Preparation_Tasks.md) · 260723
- **theoretical_motivation** [How Small Language Models Are Key to Scalable Agentic AI](../agent_engineering/250829_blog_nvidia_slm_scalable_agentic_ai.md) · 250829
