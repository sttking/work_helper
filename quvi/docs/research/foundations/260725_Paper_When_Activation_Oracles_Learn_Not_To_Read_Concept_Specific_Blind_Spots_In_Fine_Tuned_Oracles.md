# When Activation Oracles Learn Not to Read: Concept-Specific Blind Spots in Fine-Tuned Oracles

**Source** arXiv preprint · 2026-07-25 · [original](https://arxiv.org/abs/2607.23379) · Tobias Bersia, Tatiana Gaintseva (affiliations not listed on the arXiv abs page)
**Difficulty** L3 · **Verdict** CORE

## Abstract
"Activation Oracles (AOs) are language models trained to answer natural-language questions about another model's internal activations" — the training-based branch of interpretability, where instead of hand-designing a probe you fine-tune a model to *report* on another model's internals. This paper documents a failure mode that undermines the branch's premise. When an AO is trained on a subject model that has been built to conceal certain concepts, the AO can "selectively fail to recover the concept persistently present during their own training" — it goes blind precisely to the thing it saw most. The authors then locate the failure: it is **not** an absence of information. The concept remains linearly decodable from the activations; what breaks is the AO's **readout**, its willingness or ability to verbalize what is there. The conclusion is a three-way dissociation: "behavioral leakage, representation-level decodability, and AO-verbalizability can come apart," which means an interpretability tool's silence is not evidence of absence, and learned reporters are unreliable as reliability instruments.

## Progression
- **empirical_backup** [Retrieval is Enough: Training-Free Interpretability with a Tool-Using Agent](260717_Paper_Retrieval_Is_Enough_Training_Free_Interpretability_With_A_Tool_Using_Agent.md) · 260717
- **see also** [Natural Language Autoencoders Produce Unsupervised Explanations of LLM Activations](260507_blog_natural_language_autoencoders_anthropic.md) · 260507 · [Understanding the inner thoughts of AI](260710_Blog_Understanding_The_Inner_Thoughts_Of_AI.md) · 260710
