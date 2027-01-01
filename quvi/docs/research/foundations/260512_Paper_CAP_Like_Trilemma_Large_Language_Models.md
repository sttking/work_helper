# A CAP-like Trilemma for Large Language Models: Correctness, Non-bias, and Utility under Semantic Underdetermination

**Source** arXiv preprint · 2026-05-12 · [original](https://arxiv.org/abs/2605.11672) · Vinu Ellampallil Venugopal
**Difficulty** L4 · **Verdict** CORE

## Abstract

The CAP theorem states that a distributed system cannot simultaneously guarantee consistency, availability, and partition tolerance under a network partition. Inspired by this, this paper presents a CAP-like trilemma for LLMs. It argues that under **semantic underdetermination** (a state in which a given premise does not determine a unique answer), an LLM cannot always simultaneously guarantee **strong correctness, strict non-bias, and high utility**. A useful, decisive response requires the model to introduce one of a selection criterion, preference, prior, or value ordering, and if this criterion is neither supplied by the user nor justified by the premise, the response becomes biased in the selection-theoretic sense. Conversely, if the model avoids an unsupported preference, correctness and non-bias are preserved but utility decreases through refusal, hedging, or clarification. The paper formulates the correctness–non-bias–utility trilemma and argues that some LLM failures come not from model limitations but from the structure of the underdetermined decision request. ⚠️ *Status correction — the abstract calls this a **"CAP-like conjecture,"** not a theorem. The doc previously said "formalizes"/"presents a trilemma", which reads as a proved impossibility result; the paper's own claim is weaker: it "formulates a CAP-like conjecture for Large Language Models," and hedges the conclusion as "certain LLM failures stem from this structural tension **rather than model inadequacy alone**."*

## Progression
- **next** [Interestingness as an Inductive Heuristic for Future Compression Progress](260514_Paper_Interestingness_Inductive_Heuristic_Future_Compression_Progress.md) · 260514
