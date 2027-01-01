# CMOMgen: Complex multi-ontology alignment via pattern-guided in-context learning

**Source** OpenAlex preprint · 2026-07-08 · [original](https://doi.org/10.1016/j.websem.2026.100884) · Marta Contreiras Silva, Daniel Faria, Cátia Pesquita (LASIGE, Faculdade de Ciências, Universidade de Lisboa)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: abstract only — the pattern-template ablation recorded below is not corroborated by it.

## Abstract
Constructing comprehensive knowledge graphs requires multiple ontologies "to fully contextualize data into a domain." Ontology matching interconnects ontologies to create "a cohesive **semantic layer**" — but while "the simple equivalence pairwise state of the art is well established, these simple mappings **cannot provide full semantic integration of related but disjoint ontologies**."

The paper names the task **CMOM — Complex Multi-Ontology Matching**: aligning **three or more** ontologies "using composite logical expressions or transformations, establishing more nuanced connections and provenance along the ontological hierarchy." **CMOMgen** is claimed as "**the first end-to-end CMOM strategy**" generating "complete and semantically sound **1:n** multi-ontology complex equivalence mappings, **without establishing any restrictions on the number of target ontologies or entities**."

The mechanism is **Retrieval-Augmented Generation feeding In-Context Learning**, with retrieval doing two distinct jobs: it "selects relevant classes to compose the mapping" *and* "filters reference mappings to serve as examples to guide In-Context Learning in generating complex **OWL expressions**."

Evaluation: "three biomedical tasks with partial reference alignments, demonstrating consistent performance across settings, with a **minimum F1-score of 63%**." Additionally, "a manual evaluation of non-reference mappings showed that **46% of the mappings achieve the maximum score**."

## Progression
- **next** [Constraining ontology mappings using metaphysical choices](260808_Paper_Constraining_Ontology_Mappings_Using_Metaphysical_Choices.md) · 260808 — Supplies the a-priori validation CMOMgen concedes composed correspondences lack
- **next** [Consistency Is Not Coherence: Orientation Search for Certified Alignments Between 4D Defence Upper Ontologies](260822_Paper_Consistency_Is_Not_Coherence_Orientation_Search_For_Certified_Alignments_Between_4D_Defence_Upper_Ontologies.md) · 260822 — ON(paper)-Align: generating complex composed correspondences vs certifying a produced alignment by coherence over the merged ontologies
- **rival** [Open Ontologies: Tool-Augmented Ontology Engineering with Stable Matching Alignment](260509_Open_Ontologies_Tool_Augmented_Engineering_Stable_Matching.md) · 260509 — stable 1:1 matching vs generation of logically composed 1-to-many correspondences
- **peer** [Demonstrating Online Schema Alignment in Decentralized Knowledge Graphs Querying](260421_Online_Schema_Alignment_Decentralized_Knowledge_Graphs.md) · 260421 · [OntoExtend: A Framework for Requirement-driven and Scalable Ontology Extension with LLMs](260720_Paper_OntoExtend_Requirement_Driven_Scalable_Ontology_Extension_With_LLMs.md) · 260720 · [AgentMap: Joint Equivalence and Subsumption Discovery for Ontology Matching](260729_Paper_AgentMap_Joint_Equivalence_And_Subsumption_Discovery_For_Ontology_Matching.md) · 260729
