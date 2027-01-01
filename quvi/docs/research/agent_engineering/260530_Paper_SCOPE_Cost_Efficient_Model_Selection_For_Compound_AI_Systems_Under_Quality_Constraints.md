# SCOPE: Cost-Efficient Model Selection for Compound AI Systems under Quality Constraints

**Source** KDD 2026 · 2026-05-30 · [original](https://arxiv.org/abs/2606.00774) · Yiqian Huang, Shiqi Zhang, Tianyuan Jin, Xiaokui Xiao (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** KEEP
- **Source access**: arXiv abstract page only. The search algorithm's exact confidence-bound construction, the proofs of the quality/near-optimality guarantees, the identity of the 7 baselines, and the per-task result tables are unverified.

## Abstract

"A compound AI system consists of multiple LLM modules, together handling complex and multi-step tasks that exceed the capabilities of a single model." The paper's starting observation is an economic one: such systems typically run **one expensive LLM across all modules** to protect end-to-end quality, and "this configuration incurs prohibitive costs, particularly for data management and analytics tasks at scale, such as data manipulation." It therefore **formalizes constrained LLM selection for compound AI systems** — given a query dataset and a user-specified quality threshold, assign an LLM to each module so as to **minimize the system's average cost subject to overall quality meeting the threshold**. SCOPE is the proposed optimization algorithm: unlike prior approaches that "rely on expensive dataset-level evaluations," it **exploits per-query results to rapidly estimate the system's cost and quality, and constructs confidence bounds to guide the search** toward promising LLM combinations, with **theoretical guarantees** both for meeting the quality threshold and for achieving near-optimal average cost. Against **7 baselines on three data processing tasks** it outperforms all of them: under the same search budget and quality constraint it finds solutions with **up to 20× lower cost than the best competitor during the search**, and **up to 6× lower final cost** in the returned solution.

## Progression
