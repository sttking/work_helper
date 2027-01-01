# Agentic CLEAR: Automating Multi-Level Evaluation of LLM Agents

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.22608) · Asaf Yehudai, Lilach Eden (equal contribution), Michal Shmueli-Scheuer — all **IBM Research** (*the earlier "affiliations not specified" note came from reading the abstract page only*)
**Difficulty** L2 · **Verdict** CORE
- **Code**: `ibm.biz/ACLEAR-Code` — a **PyPI package, Apache 2.0**, run by a single CLI command configured via YAML; results land as a ZIP that the interactive app loads

## Abstract
Agentic systems define their own strategies, act, and interact with diverse environments, so monitoring and evaluating their behavior is a serious challenge. Existing tools are mostly observability-centric with limited evaluation, or impose a hand-crafted error taxonomy that cannot adapt to new domains. Agentic CLEAR is an automatic, dynamic, and easy-to-use evaluation framework that produces textual insights at 3 granularities — system/trace/node. It operates atop the observability layer for easy integration and high accessibility via an intuitive UI. In experiments across 4 benchmarks, 7 agentic settings, and tens of thousands of LLM calls, it produced high-quality data-driven feedback, showed strong alignment with human-annotated errors, and even predicted task success rate.

## Progression
- **peer** [Signals: Trajectory Sampling and Triage for Agentic Interactions](260401_Signals_Trajectory_Sampling_Triage_Agentic_Interactions.md) · 260401
