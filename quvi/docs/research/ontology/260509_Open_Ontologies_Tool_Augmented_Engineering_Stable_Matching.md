# Open Ontologies: Tool-Augmented Ontology Engineering with Stable Matching Alignment

**Source** arXiv preprint · 2026-05-09 · [original](https://arxiv.org/abs/2605.09184) · Fabio Rovai — **The Tesseract Academy**, London, UK (single author; affiliation *is* in the paper's institutetext) — code linked from the abstract page
**Difficulty** L3 · **Verdict** CORE

## Abstract

Open Ontologies is an open-source ontology engineering system written in Rust that integrates LLM-based ontology construction, formal OWL reasoning, and alignment through the **Model Context Protocol (MCP)**. The key finding is that *the dominant factor in ontology alignment quality is stable 1-to-1 matching*. On the OAEI Anatomy track it achieves F1=0.832 (P=0.963, R=0.733), "competitive with state-of-the-art systems and **exceeding all in precision**." 🔴 **On the Conference track the same method reaches only F1 = 0.438** (P 0.693, R 0.320) — a result the paper reports plainly and treats as an open challenge. Moreover, once stable matching is applied, signal weight tuning becomes almost meaningless (F1 variance < 0.004), and removing stable matching drops F1 to 0.728. When the LLM reads raw OWL files directly (F1=0.323), it is *actually worse* than giving it no file access at all (F1=0.431), whereas structured tool access via MCP achieves F1=0.717. In other words, "tool structure provides a **qualitatively different mode of access** that the LLM cannot replicate by reading raw syntax." Distributed as a single MIT-licensed binary.

The ablation is across **five weight configurations** with stable matching and **three without**; all LLM benchmarks use **Claude Opus 4** (`claude-opus-4-20250514`, default temperature, **single-run**), with non-LLM benchmarks deterministic and all scripts in the repo.

## Progression
- **prev** [Construct, Align, and Reason: Large Ontology Models for Enterprise Knowledge Management](260118_Construct_Align_Reason_Large_Ontology_Models_Enterprise_Knowledge_Management.md) · 260118
- **rival** [CMOMgen: Complex multi-ontology alignment via pattern-guided in-context learning](260708_Paper_CMOMgen_Complex_Multi_Ontology_Alignment_Via_Pattern_Guided_In_Context_Learning.md) · 260708 — stable 1:1 matching vs generation of logically composed 1-to-many correspondences
- **rival** [AgentMap: Joint Equivalence and Subsumption Discovery for Ontology Matching](260729_Paper_AgentMap_Joint_Equivalence_And_Subsumption_Discovery_For_Ontology_Matching.md) · 260729 — 1:1 equivalence pole made rigorous via stable matching; AgentMap rejects the 1:1 target
- **rival** [Constraining ontology mappings using metaphysical choices](260808_Paper_Constraining_Ontology_Mappings_Using_Metaphysical_Choices.md) · 260808 — Metaphysical admissibility vs stable matching as the selection criterion
- **peer** [Consistency Is Not Coherence: Orientation Search for Certified Alignments Between 4D Defence Upper Ontologies](260822_Paper_Consistency_Is_Not_Coherence_Orientation_Search_For_Certified_Alignments_Between_4D_Defence_Upper_Ontologies.md) · 260822
