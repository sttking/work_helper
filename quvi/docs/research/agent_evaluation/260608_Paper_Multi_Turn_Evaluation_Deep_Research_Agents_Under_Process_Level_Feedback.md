# Multi-Turn Evaluation of Deep Research Agents Under Process-Level Feedback

**Source** SCALE Workshop @ ICML 2026 · 2026-06-08 · [original](https://arxiv.org/abs/2606.09748) · Rishabh Sabharwal, Hongru Wang, Amos Storkey, Jeff Z. Pan (affiliation not listed)
**Difficulty** L3 · **Verdict** CORE
---

## Abstract

Existing deep research agent (DRA) benchmarks only score single-shot output, sidestepping the core question of "given feedback, can the report be improved?" **Where 「EpiBench (260407)」 only went as far as *diagnosing* multi-turn research workflows at the process level, this paper reduces that diagnostic signal back into feedback (RGI) to add an evaluation axis of "improvement capability under feedback," and quantifies even the negative result that a single round of process-level feedback yields a normalized score of +8–15 points but does not accumulate across turns.** This paper evaluates DRAs in a multi-turn setting under two feedback regimes — **self-reflection** (self-correcting without an external diagnostic signal) and **process-level feedback** (providing guidance targeted at gaps in the research strategy). To enable process-level feedback, we designed **Research Gap Inference (RGI)**, which analyzes the pattern of met/unmet rubric criteria to infer gaps in the research *process*. Three findings: (i) under self-reflection, the rate of newly meeting criteria and the rate of losing (regressing) previously met criteria are nearly equal, so net improvement is marginal; (ii) a single round of process-level feedback lifts the normalized score by roughly 8–15 points and yields an incorporation rate of 35–40%; (iii) this gain does not accumulate into subsequent turns — because rewriting the entire report to fill remaining gaps loses up to 24% of already-met criteria. In conclusion, even with targeted guidance, reliable multi-turn improvement remains out of reach for the evaluated DRA architectures.

---

## Progression
- **prev** [DeepResearch Bench: A Comprehensive Benchmark for Deep Research Agents](250613_Paper_DeepResearch_Bench_Comprehensive_Benchmark_For_Deep_Research_Agents.md) · 250613 — the single-shot final-report scoring paradigm that the multi-turn process-level work critiques by name
- **peer** [Catching One in Five: LLM-as-Judge Blind Spots in Production Multi-Turn Transaction Agents](260609_Paper_Catching_One_In_Five_LLM_As_Judge_Blind_Spots_Production_Multi_Turn_Transaction_Agents.md) · 260609
