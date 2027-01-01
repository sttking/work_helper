# COntExt: Towards Context-Aware Ontology Extension from Operational Metrics

**Source** arXiv preprint · 2026-07-31 · [original](https://arxiv.org/abs/2607.29553) · Hussain Hussain, Stefan Schöberl, Angelika Schneider, Verena Geist (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Organizations increasingly define **operational metrics in structured, machine-readable formats** to monitor systems, processes, and compliance. Those metric definitions implicitly encode domain knowledge — referenced concepts, properties, and relationships — that often **extends what the formal ontology captures**, yet the connection between metric catalogues and ontological knowledge stays manual and ad hoc. COntExt takes structured metric definitions as input and suggests how the referenced concepts and properties should be integrated into an existing ontology, **using the metrics' own context** as signal. The extension problem is decomposed into three sub-tasks: **parent class prediction**, **relation type prediction**, and **data property assignment**. Across **four cybersecurity ontologies** the authors evaluate several algorithms per task and find that metric-derived context **improves suggestions over ontology-context baselines for relation type prediction and data property assignment**. The conclusion is that operational metric catalogues are a practical and underexploited source for ontology extension, enabling organizations to maintain ontologies at significantly lower cost than manual engineering.

## Progression
- **rival** [OntoExtend: A Framework for Requirement-driven and Scalable Ontology Extension with LLMs](260720_Paper_OntoExtend_Requirement_Driven_Scalable_Ontology_Extension_With_LLMs.md) · 260720 — extension driven by authored requirements vs by existing operational metric catalogues
- **rival** [IDEA2: Expert-in-the-loop competency question elicitation for collaborative ontology engineering](260401_IDEA2_Expert_In_The_Loop_Competency_Question_Ontology_Engineering.md) · 260401 — elicited competency questions vs mined metric definitions as the extension signal
- **peer** [Generative Ontology Induction: Domain-Agnostic Schema Discovery from Document Corpora Using Large Language Models](260501_Paper_Generative_Ontology_Induction_Domain_Agnostic_Schema_Discovery_From_Document_Corpora.md) · 260501
