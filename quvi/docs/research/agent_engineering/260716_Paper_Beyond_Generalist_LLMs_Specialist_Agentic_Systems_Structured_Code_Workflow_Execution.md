# Beyond Generalist LLMs: Specialist Agentic Systems for Structured Code Workflow Execution

**Source** arXiv preprint · 2026-07-16 · [original](https://arxiv.org/abs/2607.14456) · Harris Borman, Herman Wandabwa, Fusun Yu, Sandeepa Kannangara, Justin Liu, Anna Leontjeva, Ritchie Ng (affiliations not stated on the arXiv page)
**Difficulty** L2 · **Verdict** KEEP

## Abstract
The paper asks whether **specialist agents justify their additional development effort** relative to general-purpose LLM agents in business-process automation. The concrete task is converting **BPMN diagrams into executable agentic workflows** — a *deterministic, structured code-generation* problem where explicit control-flow semantics must produce a fixed outcome. The authors build a **specialist workflow agent** for this narrow domain and benchmark it against generalist coding agents (Roo, Cline). The specialist wins on every metric: **9–20 percentage-point** higher **tool-use exactness**, **>95% lower** generation token cost, **~3× fewer** tool-call errors, **2–4× faster** penalty-adjusted latency, and **zero repair iterations**, while the generalist agents produced code inconsistent in both functionality and quality.

⚠️ **The abstract reports only deltas, and the absolute levels change the reading substantially.** The specialist system's tool-use exactness is **57.69%** (Cline 48.62%, Roo 38.11%) and its process adherence is **54.68%** (Cline 51.57%) — so the "decisive win" is 58% against 49% on a narrow, deterministic, fully-specified task. Both are far from reliable. And on *generation* success the specialist and Cline are **identical at 85.5%**.

The paper's thesis is that for structured, deterministic code-workflow execution, **specialization at the *system/scaffold* layer** — not a bigger or fine-tuned model — buys large reliability and cost gains.

## Progression
