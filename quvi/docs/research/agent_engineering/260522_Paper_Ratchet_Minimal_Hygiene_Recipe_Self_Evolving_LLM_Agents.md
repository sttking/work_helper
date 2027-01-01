# Ratchet: A Minimal Hygiene Recipe for Self-Evolving LLM Agents

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.22148) · Xing Zhang, Yanwei Cui, Guanghui Wang, Peiyang He (corresponding, `peiyan@amazon.com`) — **AWS Generative AI Innovation Center**; Ziyuan Li, Wei Qiu, Bing Zhu — **HSBC Holdings Plc. / HSBC Technology Center, China**
**Difficulty** L3 · **Verdict** CORE

## Abstract
Voyager-style prior work let agents build a skill library, but it had a limitation: LLM-authored skills yield only a +0.0pp gain over the no-skill baseline, whereas human-curated skills give a +16.2pp benefit. The authors propose Ratchet, which introduces four mechanisms — outcome-driven retirement, bounded active-cap, meta-skill authoring guidance, and pattern canonicalisation. The thesis in one line: **"the bottleneck is not skill authoring but lifecycle management."** Ratchet is "a **single-agent** loop in which a **frozen LLM** writes, retrieves, curates, and retires its own **natural-language** skills" — no weight updates, and the skills are prose rather than code.

Tested on MBPP+ hard-100 with Claude Opus 4.7 over **100 rounds and 3 seeds**, it raised held-out pass@1 from a 0.258 ± 0.047 baseline to a late-window rolling mean of **0.584 (peak 0.658 ± 0.042)** — a **+0.328 ± 0.018** rolling-mean gain, against a **no-skill control that drifts at +0.002 ± 0.005**. **The recipe also transfers to a second benchmark**: an agentic solver on **SWE-bench Verified, +0.22 peak lift over 20 rounds**.

⚠️ **The non-divergence result is weaker than previously stated.** It does *not* guarantee performance never drops below baseline. Proposition 1 shows that bounded cap and retirement threshold together "keep expected performance from drifting below the no-skill floor **by more than a fixed margin** — **bounding library drift rather than guaranteeing improvement**." A bounded downside, not a floor.

⚠️ **And the four-mechanism framing overstates the recipe.** Eight ablations (A1–A8) "reveal that **the minimal working recipe is smaller than our design suggests**": retirement and the meta-skill authoring prior are load-bearing, while **explicit deduplication — canonicalisation and cover-guard — is *subsumed by the meta-skill itself***. Two of the four mechanisms are not carrying weight at this scale.

## Progression
- **prev** [Adapting the Interface, Not the Model: Runtime Harness Adaptation for Deterministic LLM Agents](260521_Paper_Life_Harness_Runtime_Harness_Adaptation.md) · 260521
- **peer** [Library Drift: Diagnosing and Fixing a Silent Failure Mode in Self-Evolving LLM Skill Libraries](260520_Paper_Library_Drift_Diagnosing_Fixing_Silent_Failure_Mode_Self_Evolving_LLM_Skill_Libraries.md) · 260520 · 260316
