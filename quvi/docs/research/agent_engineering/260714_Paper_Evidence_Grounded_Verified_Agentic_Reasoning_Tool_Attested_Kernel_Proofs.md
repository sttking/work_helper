# Evidence-Grounded Verified Agentic Reasoning: A Path Toward Eliminating LLM Hallucination in Empirical Inference via Tool-Attested Kernel Proofs

**Source** arXiv preprint · 2026-07-14 · [original](https://arxiv.org/abs/2607.12650) · Junyu Ren (affiliation not stated on the arXiv page)
**Difficulty** L2 · **Verdict** KEEP

## Abstract
The paper argues that tool access alone does not make LLM empirical reasoning *governable*: an accepted output need not descend from attested evidence, and an accepted deduction need not survive formal scrutiny. It presents **EG-VAR (Evidence-Grounded Verified Agentic Reasoning)**, a Lean 4-based tool-calling architecture in which the **Lean kernel is the sole minter of "Verified" claims** — via *tool-attestation axioms* and *declared source lifts*. Every verified output structurally descends from an attested tool call (Thm. 3.1) and a kernel-checked chain of valid inference (Thm. 3.2); anything that cannot be so grounded becomes an **honest Abstain** with a replayable audit trail. On a TableBench numerical-reasoning subcollection (n=120) EG-VAR reports 120/120 versus a 95% same-tool baseline; on counterfactual stress tests (5 domains × 2 models) it stays 100% source-faithful while a same-tool baseline drops to 80–90% (no-tool 50–80%). With the LLM as a deployment-time formalizer, residual semantic-formalization error is 3.3% (Sonnet) / 1.7% (Opus). EG-VAR is positioned as a *technical-governance interface*: a formal "sidecar" makes the target proposition, source scope, evidence boundary, proof obligation, and abstention condition auditable.

## Progression
- **rival** [Science One Framework: A verifiable autonomous research framework via Chain-of-Evidence](260730_Blog_Science_One_Framework_Verifiable_Autonomous_Research_Framework_Via_Chain_Of_Evidence.md) · 260730 — Kernel-attested single inferences vs. completeness+correctness over every claim in the artifact
- **see also** [KiroLean: Lean-Checked Contracts for Context, Memory, and Tool Use in Agent Harnesses](../context_memory/261221_Paper_Kirolean_Lean_Checked_Contracts_For_Context_Memory_And_Tool.md) · 261221
