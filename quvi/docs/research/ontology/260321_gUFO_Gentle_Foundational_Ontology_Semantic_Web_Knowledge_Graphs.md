# gUFO: A Gentle Foundational Ontology for Semantic Web Knowledge Graphs

**Source** arXiv preprint · 2026-03-21 · [original](https://arxiv.org/abs/2603.20948) · João Paulo A. Almeida (Federal University of Espírito Santo, NEMO), Giancarlo Guizzardi, Tiago Prince Sales, Claudenir M. Fonseca (University of Twente, SCS)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**Carrying the foundational-ontology progression of [Gruber (930601)](930601_A_Translation_Approach_To_Portable_Ontology_Specifications.md)·[Construction Engineering (970905)](970905_Construction_Of_Engineering_Ontologies_For_Knowledge_Sharing_And_Reuse.md)·[Guarino (980601)](980601_Formal_Ontology_And_Information_Systems.md) into the LLM era, this work proposes a UFO-based ontology model.**

It presents gUFO, a lightweight OWL 2 DL implementation of the Unified Foundational Ontology (UFO). ⚠️ *Correction (2026-07-28)*: this doc previously said standardization was "in progress as ISO/IEC **CD** 21838-5" — that is the abstract's older wording. The paper body (§1, §9) states UFO has been **approved for registration as a Draft International Standard, ISO/IEC DIS 21838-5** (ISO 2025), and that ISO/IEC 21838-1 requires a top-level ontology standard to include an OWL formalization — **the gUFO formalization was included as an integral part of the standard**. Compared to existing foundational ontology implementations (BFO, DOLCE, etc.), gUFO's core differentiators are threefold: (1) a typology of types — operationalizing the OntoClean guidelines to explicitly model meta-properties of types such as rigid/anti-rigid/semi-rigid; (2) reification patterns for intrinsic/relational aspects — modeling quality, mode, relator, etc. as first-class objects, enabling the expression of n-ary relations and aspect change; (3) support for situations and high-order types — modeling states, events, types of types, etc. within the expressiveness range of OWL 2 DL. It provides well-founded patterns for modeling problems that recur in Semantic Web KG construction.

## Progression
- **prev** [Formal Ontology and Information Systems](980601_Formal_Ontology_And_Information_Systems.md) · 980601
- **prev** [Construction of Engineering Ontologies for Knowledge Sharing and Reuse](970905_Construction_Of_Engineering_Ontologies_For_Knowledge_Sharing_And_Reuse.md) · 970905
- **prev** [A Translation Approach to Portable Ontology Specifications](930601_A_Translation_Approach_To_Portable_Ontology_Specifications.md) · 930601 — Gruber's foundational ontology → gUFO (its successor in the LLM era)
- **next** [IDEA2: Expert-in-the-loop competency question elicitation for collaborative ontology engineering](260401_IDEA2_Expert_In_The_Loop_Competency_Question_Ontology_Engineering.md) · 260401
- **next** [From Subsumption to Satisfiability: LLM-Assisted Active Learning for OWL Ontologies](260417_From_Subsumption_To_Satisfiability_LLM_Assisted_Active_Learning_OWL.md) · 260417
- **next** [WiseOWL: A Methodology for Evaluating Ontological Descriptiveness and Semantic Correctness for Ontology Reuse and Ontology Recommendations](260413_WiseOWL_Evaluating_Ontological_Descriptiveness_Semantic_Correctness.md) · 260413
