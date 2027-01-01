# AgentAtlas: Beyond Outcome Leaderboards for LLM Agents

**Source** arXiv 2605.20530 · 2026-05-19 · [original](https://arxiv.org/abs/2605.20530) · Parsa Mazaheri (**University of California, Santa Cruz**), Kasra Mazaheri (**MIT**) — *affiliations are published; the earlier "not listed on arXiv abstract page" note was an artifact of reading the abstract page only*
**Difficulty** L3 · **Verdict** CORE

## Abstract
⚠️ **This is a taxonomy and measurement paper, not a benchmark.** The authors say so explicitly: "AgentAtlas does not aim to replace existing benchmarks or introduce a new leaderboard." It "reframes agent evaluation as a **diagnostic vocabulary and audit protocol** for separating outcome success from control-decision quality and trajectory quality."

Four contributions, of which the document previously recorded two:
1. A **six-state control-decision taxonomy** — Act / Ask / Refuse / Stop / Confirm / Recover.
2. A **trajectory-failure vocabulary** with `primary_error_source` and `impact` — an extension layered over **AgentRx's** nine-category taxonomy, which the paper **adopts rather than proposes**.
3. 🔑 A **0/1/2 benchmark-coverage audit over fifteen agent benchmarks** — absent from the earlier summary entirely.
4. An **illustrative protocol study** on a **synthetic 1,342-item set** evaluated with eight models under taxonomy-aware and taxonomy-blind prompt formats.

🔑 **The paper disclaims the reading the earlier summary gave it**, in the abstract itself: "The synthetic demonstration is **not a public benchmark release and should not be read as a definitive model comparison**. Instead, it illustrates two measurement risks: mapped label agreement can change substantially when the explicit label menu is removed, and axis choice can change apparent rankings." The 14–40 pp and 0.54–0.62 figures belong to the *first measurement risk* — they describe how a diagnosis-labeling protocol behaves, not how capable any agent is.

## Progression
- **next** [Insights Generator: Systematic Corpus-Level Trace Diagnostics for LLM Agents](260520_Paper_Insights_Generator_Systematic_Corpus_Level_Trace_Diagnostics_LLM_Agents.md) · 260520
