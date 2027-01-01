# Beyond Static Rules: Automated Discovery of Latent Vulnerabilities in Text-to-SQL

**Source** Findings of ACL 2026 · 2026-07-04 · [original](https://arxiv.org/abs/2607.03833) · Hanqing Wang, Yongdong Chi, Jian Yang, Lei Yang, Jiehui Zhao, Yun Chen, Guanhua Chen — Shanghai University of Finance and Economics; Beihang University; Deepexi Technology Co. Ltd.; Southern University of Science and Technology (academic + one industry lab)
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM Text-to-SQL deployment is hindered by latent reliability issues, yet current diagnostics rely on **static, expert-defined perturbation rules** that cannot systematically explore the failure space. **It turns the fixed-taxonomy robustness line — whose canonical entry [Dr.Spider (230121)](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) enumerates 17 hand-authored perturbation types across 3 axes — into an automated, self-evolving discovery loop.** The paper proposes **SAGE (Systematic Automated Guided Exploration)**: it generates vulnerability hypotheses per sample, references a continuously evolving **Vulnerability Codex** to design targeted perturbations, and iteratively verifies and documents defects. On state-of-the-art open-source LLMs SAGE uncovers substantially more failure cases than expert rule baselines, the discovered Codex transfers strongly across models (indicating *generalized structural weaknesses*, not model quirks), and lightweight fine-tuning on the generated adversarial samples yields promising remediation gains — a first sketch of a closed reliability loop.

## Progression
- **prev** [Dr.Spider: A Diagnostic Evaluation Benchmark towards Text-to-SQL Robustness](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) · 230121 — NL-Robustness: SAGE auto-discovery loop replaces Dr.Spider fixed 17-type perturbation taxonomy (Abstract lineage)
- **prev** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311 — static 10-type schema-evolution perturbations vs SAGE's adaptive schema-scope search
- **prev** [LLM NL2SQL Robustness: Surface Noise vs. Linguistic Variation in Traditional and Agentic Settings](260317_NL2SQL_Robustness_Surface_Noise_Vs_Linguistic_Variation.md) · 260317 — fixed perturbation taxonomy replaced by self-evolving automated discovery
