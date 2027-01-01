# From Subsumption to Satisfiability: LLM-Assisted Active Learning for OWL Ontologies

**Source** arXiv preprint (cs.AI) · 2026-04-17 · [original](https://arxiv.org/abs/2604.16672) · Haoruo Zhao, Wenshuo Tang, Duncan Guthrie, Michele Sevegnani, David Flynn, Paul Harvey (all **University of Glasgow**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**As the next step in the LLM-era foundational ontology progression of [gUFO (260321)](260321_gUFO_Gentle_Foundational_Ontology_Semantic_Web_Knowledge_Graphs.md) · [IDEA2 (260401)](260401_IDEA2_Expert_In_The_Loop_Competency_Question_Ontology_Engineering.md) · [WiseOWL (260413)](260413_WiseOWL_Evaluating_Ontological_Descriptiveness_Semantic_Correctness.md), this paper introduces active-learning-based OWL ontology learning.**

In active learning, a membership query (MQ) is a scheme in which the learner asks the teacher a question such as "Is every apple a fruit?" and receives a yes/no answer; MQs can be seen as subsumption tests against the target ontology. Inspired by the standard DL reduction of subsumption to satisfiability, this paper reformulates each candidate axiom into its **counter-concept**, verbalizes it in **controlled natural language (CNL)**, and presents it to an LLM — which is asked to supply a **real-world example approximating an instance of the counter-concept**.

Crucially, the LLM is introduced as a **third component between the ontology engineer and the domain expert**, *not* as the teacher: the engineer↔expert interaction is unchanged, and the LLM only offers auxiliary guidance to improve interaction efficiency. This design property means only Type II errors can occur — in the worst case they *delay* ontology construction rather than introduce inconsistency. Experiments on 13 commercial LLMs and two long-maintained ontologies (GO, FMA) report recall as the frequency of Type II errors.

## Progression
- **prev** [gUFO: A Gentle Foundational Ontology for Semantic Web Knowledge Graphs](260321_gUFO_Gentle_Foundational_Ontology_Semantic_Web_Knowledge_Graphs.md) · 260321
- **prev** [IDEA2: Expert-in-the-loop competency question elicitation for collaborative ontology engineering](260401_IDEA2_Expert_In_The_Loop_Competency_Question_Ontology_Engineering.md) · 260401
- **prev** [WiseOWL: A Methodology for Evaluating Ontological Descriptiveness and Semantic Correctness for Ontology Reuse and Ontology Recommendations](260413_WiseOWL_Evaluating_Ontological_Descriptiveness_Semantic_Correctness.md) · 260413
- **rival** [OPINE-World: Programmatic World Modeling with Ontology-error-Prioritized Interactive Exploration](260701_Paper_OPINE_World_Programmatic_World_Modeling_Ontology_Error_Prioritized_Interactive_Exploration.md) · 260701 — active learning queries a human/LLM oracle for axioms; OPINE queries the environment, removing the oracle bottleneck
