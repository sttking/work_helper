# DAGverse: Building Document-Grounded Semantic DAGs from Scientific Papers

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.25293) · Shu Wan, Saketh Vishnubhatla, Iskander Kushbay, Huan Liu (Arizona State University) · Tom Heffernan, Aaron Belikoff, Raha Moraffah (Worcester Polytechnic Institute)
**Difficulty** L2 · **Verdict** CORE
- **Artifact**: dataset public on HuggingFace — `textual-causal-reasoning/dagverse-example`

## Abstract
Directed Acyclic Graphs (DAGs) are widely used to represent structured knowledge in scientific and technical domains, yet real DAG datasets remain scarce because their construction requires domain experts' interpretation. This paper studies the Doc2SemDAG construction problem — recovering a preferred semantic DAG from a document together with its evidence and context. The problem is challenging because a single document admits several valid abstractions, the intended structure is often implicit, and the evidence is scattered across prose, equations, captions, and figures. To address this, the authors leverage scientific papers that contain explicit DAG figures as a natural supervision source — a setting where the DAG figure provides the graph structure and the accompanying text provides context and explanation. They propose the DAGverse framework, whose core component, the DAGverse-Pipeline, is a semi-automatic system that generates high-precision semantic DAG examples through figure classification, graph reconstruction, semantic grounding, and validation. As a case study on causal DAGs, they release the DAGverse-1 dataset containing 108 expert-validated semantic DAGs.

## Progression
- **next** [IDEA2: Expert-in-the-loop competency question elicitation for collaborative ontology engineering](260401_IDEA2_Expert_In_The_Loop_Competency_Question_Ontology_Engineering.md) · 260401
- **next** [GROUNDEDKG-RAG: Grounded Knowledge Graph Index for Long-document Question Answering](260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md) · 260406
