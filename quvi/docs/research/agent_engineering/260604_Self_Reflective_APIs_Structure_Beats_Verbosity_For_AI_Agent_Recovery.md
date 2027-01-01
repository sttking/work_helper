# Self-Reflective APIs: Structure Beats Verbosity for AI Agent Recovery

**Source** arXiv preprint · 2026-06-04 · [original](https://arxiv.org/abs/2606.05037) · Arquimedes Canedo, Grama Chethan (Siemens Digital Industries Software, USA)
**Difficulty** L1 · **Verdict** KEEP

## Abstract
When an AI agent fails a tool/API call, what helps the agent recover on its own? Conventional wisdom says "a more detailed error message," but this paper argues that **structure beats verbosity**.
It proposes a self-reflective API that, when a validation error occurs, returns a **machine-readable recovery payload** (structured repair suggestions) instead of human-readable prose. In a pilot study of 3 LLMs × 10 adversarial tasks (N=30 per condition), structured suggestions improved task completion by +36.7~40.0pp **over the *Verbose* prose baseline** on Anthropic models, and improved per-success token efficiency by 1.8~2.2× (Fisher's exact p ≤ 0.0022). On gpt-4o-mini the Reflective-vs-Verbose gap was not significant (+13.3pp, p=0.435) — though Reflective vs *Traditional* was (p=0.0014). The result replicated on an "Acme" billing API. The authors identified **two previously undocumented classes of answer leakage** in LLM benchmarks and released the leak-audit infrastructure as reusable CI code.

## Progression
- **see also** [Don't Blindly Trust It: How Unreliable Feedback Breaks Tool-Using LLM Agents](260619_Paper_Dont_Blindly_Trust_It_How_Unreliable_Feedback_Breaks_Tool_Using_LLM_Agents.md) · 260619
- **see also** [Tell Only What You Know: An Empirical Study of How Coding-Agent Harnesses Report Interrupted Tool Calls](261229_Paper_Tell_Only_What_You_Know_How_Coding_Agent_Harnesses_Report_Interrupted_Tool_Calls.md) · 261229
