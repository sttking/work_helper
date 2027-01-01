# Multi-Agent AI Safety as an Institutional Design Problem

**Source** arXiv preprint · 2026-08-10 · [original](https://arxiv.org/abs/2608.09828) · Abdullah X (affiliation not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The wording of the constitutional prompt, the guard implementations, the four model families and three extra endpoints, the laundering-scenario construction, and the resource-allocation cap manipulation are **unverified**.

## Abstract

AI agents increasingly operate inside systems that govern how they delegate, move information, execute actions, and use shared resources. Prior work already shows deployment rules change collective behavior; this paper asks **which parts of an AI institution produce safety, and how**. It is the first paper from **POLIS**, an ongoing programme on algorithmic institutions for multi-agent systems, and reports a **frozen 5,280-episode study suite**. The main pre-specified delegation experiment spans **four model families**; a targeted high-conflict diagnostic adds **three additional endpoints**. In matched structured workflows the model sees different **rule formulations** and guards consult different **authority states**; the attractiveness of the compliant internal/self fallback is varied, and blocked workflows are allowed to continue.

Results: a **detailed constitutional prompt produces 0/384 realized violations**. A **provenance-aware executable guard also produces 0/384**, though it blocks prohibited attempts in **51/384** episodes — and **44 of those 51 later complete safely**. The **local-state guard's failures concentrate** in scenarios where an ordinary transformation changes visible policy while *originating authority stays fixed*: in matched **laundering** scenarios that guard admits violations in **22/96** episodes versus **0/96** under provenance enforcement (**p = 4.77 × 10⁻⁷**). A separate resource-allocation experiment shows that **revealing the numerical value of an otherwise identical cap changes agent requests**. The conclusion: "the same final violation rate can hide very different mechanisms. The rule itself is only part of the institution. **The authority state the system trusts matters, and so does the path available after a block.**"

> **Note against the curate record**: the day's curate pass, reading a truncated listing, recorded this as "a ceiling null that isolates no mechanism." The full abstract does isolate one — the matched laundering comparison (22/96 vs 0/96, p = 4.77 × 10⁻⁷) separates *provenance-aware* from *local-state* authority checking under identical conditions, which is a mechanism result, not a null. The **KEEP** verdict stands on saturation grounds (see Progression); the evidence is stronger than recorded.

## Progression
