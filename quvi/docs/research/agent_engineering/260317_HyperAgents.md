# HyperAgents

**Source** Meta FAIR · 2026-03-17 · [original](https://arxiv.org/abs/2603.19461) · Jenny Zhang (UBC, Vector Institute), Bingchen Zhao (U of Edinburgh), Wannan Yang (NYU), Jakob Foerster (FAIR at Meta), Jeff Clune (UBC, Vector Institute, CIFAR), Minqi Jiang (Meta), Sam Devlin (Meta Superintelligence Labs), Tatiana Shavrina (FAIR at Meta) (code: https://github.com/facebookresearch/Hyperagents)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Existing self-improving AI systems rely on fixed, hand-crafted meta-level mechanisms, imposing a fundamental limit on the rate of improvement. The Darwin Gödel Machine (DGM) demonstrated open-ended self-improvement in the coding domain, but was bound to a fixed instruction-generation mechanism and the domain-alignment assumption that "coding performance ≈ self-modification ability." This paper proposes the **hyperagent**, which unifies the task agent (task execution) and the meta agent (self-modification) into a single editable program. Because the meta-level modification procedure itself is editable, **metacognitive self-modification** — improving not only task execution but the improvement mechanism itself — becomes possible. DGM-Hyperagents (DGM-H) surpasses both baselines and the original DGM across diverse domains including coding, paper review, robotics reward design, and Olympiad math grading, with meta-level improvements transferring across domains and accumulating across runs.

## Progression
- **prev** [The Darwin Gödel Machine](250530_Darwin_Godel_Machine.md) · 250530
- **prev** [Eval awareness in Claude Opus 4.6's BrowseComp performance](../agent_evaluation/260306_blog_eval_awareness_browsecomp_anthropic.md) · 260306
- **next** [Polaris: A Godel Agent Framework for Small Language Models through Experience-Abstracted Policy Repair](260324_Polaris_Godel_Agent_Framework_Small_Language_Models.md) · 260324
