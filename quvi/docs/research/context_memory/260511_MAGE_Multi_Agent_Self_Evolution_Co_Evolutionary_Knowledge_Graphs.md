# MAGE: Multi-Agent Self-Evolution with Co-Evolutionary Knowledge Graphs

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.10064) · Ruiyi Yang, Zechen Li, Hao Xue, Imran Razzak, Flora D. Salim — **University of New South Wales**; also HKUST (Guangzhou) and **MBZUAI**
**Difficulty** L3 · **Verdict** CORE
- **Code**: `anonymous.4open.science/r/mage-anonymous`

## Abstract

**MAGE = Multi-Agent *Graph-guided* Evolution** (the paper's own expansion). The core unsolved problems of self-evolving language-model agents are (a) **what to prioritize for learning**, (b) **how to preserve knowledge across iterations**, and (c) whether evolution can be supported on a **frozen *weak* backbone** — the paper's qualifier, and the whole point: the execution tier is an 8B open-weight model. Existing natural-language feedback, flat episodic memory, or implicit reinforcement signals do not satisfy these three conditions simultaneously. **MAGE** introduces a **co-evolutionary knowledge graph** composed of four sub-graphs, of which the experience sub-graph stores both teacher-written failure corrections and the learner's own past correct reasoning traces. During evolution, the KG is updated together with task-level/skill-level **bandits**, while the backbone is left unchanged. It shows strong performance across 9 benchmarks including mathematical reasoning, QA, spatio-temporal, financial, medical, game navigation, and web interaction, and through ablation shows that **self-harvested success traces** and **corrective memory** work complementarily depending on task complexity.

## Progression
- **prev** [The Darwin Gödel Machine](../agent_engineering/250530_Darwin_Godel_Machine.md) · 250530
