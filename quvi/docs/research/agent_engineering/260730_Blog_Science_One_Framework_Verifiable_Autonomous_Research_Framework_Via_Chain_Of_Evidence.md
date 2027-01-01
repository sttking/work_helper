# Science One Framework: A verifiable autonomous research framework via Chain-of-Evidence

**Source** Google Research · 2026-07-30 · [original](https://research.google/blog/science-one-framework-a-verifiable-autonomous-research-framework-via-chain-of-evidence/) · Rui Meng (Research Scientist, Google Cloud), Tomas Pfister (Director, Google Cloud) — Google Research
**Difficulty** L3 · **Verdict** CORE
- ⚠️ **Status note**: this post is a summary of an underlying paper, and it closes with a disclaimer the digest should carry — "The Science One Framework is an **experimental research prototype, not production-ready tools**."

## Summary
- Science One's contribution is a verification contract rather than a better research loop: every claim must carry an evidence chain, and each chain must genuinely support the claim it is attached to.
- The contract is constructed natively — API-grounded references, read-only evaluator records, structured claims with evidence tags — so verification reconciles data instead of fact-checking prose.
- It buys a measured fabrication rate rather than a formal guarantee: 0% phantom references against up to 21% in baselines, with no formal kernel anywhere in the design.

## Progression
The autonomous-research line in the collection has been converging on the same gap from two sides. 「Empirical Research Assistance (ERA): Nature Publication — Catalyzing Computational Discovery」 established the same organization's empirical-axis research agent — tree search over experimental hypotheses — but with no contract governing whether the written-up result faithfully reports what was run. 「CausalForge: A Formally Grounded, Self-Improving Agentic Framework for Automated Research in Causal Inference」 named the gap explicitly (asserting that LLM reviewers detect fabrication near chance) and answered it with a **formal kernel** — a route that buys soundness at the cost of applying only where the domain is formalizable. [「Evidence-Grounded Verified Agentic Reasoning: A Path Toward Eliminating LLM Hallucination in Empirical Inference via Tool-Attested Kernel Proofs」](260714_Paper_Evidence_Grounded_Verified_Agentic_Reasoning_Tool_Attested_Kernel_Proofs.md) pushed the same kernel-attestation idea down to individual inference steps. Science One takes the third route: a verification contract at the **whole-artifact** level with **no formal kernel** — completeness plus correctness over every claim, natively constructed rather than retro-linked — and supplies the cross-system quantitative hallucination measurement (0% vs. up to 21%) that CausalForge could only assert qualitatively.

- **rival** [Evidence-Grounded Verified Agentic Reasoning: A Path Toward Eliminating LLM Hallucination in Empirical Inference via Tool-Attested Kernel Proofs](260714_Paper_Evidence_Grounded_Verified_Agentic_Reasoning_Tool_Attested_Kernel_Proofs.md) · 260714 — Kernel-attested single inferences vs. completeness+correctness over every claim in the artifact
- **peer** [First Steps Toward Automated AI Research — Richard Socher, CEO Recursive AI](../foundations/260730_Blog_First_Steps_Toward_Automated_AI_Research_Richard_Socher.md) · 260730
- **see also** [Verifiable Environments for AI in Biology — Kenny Workman, LatchBio](../agent_evaluation/260731_Blog_Verifiable_Environments_For_AI_In_Biology_Kenny_Workman.md) · 260731
