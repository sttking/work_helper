# Rewriting Ontology-Mediated Property Graph Queries into GQL

**Source** CIKM 2026 · 2026-08-20 · [original](https://arxiv.org/abs/2608.20092) · Bianca Löhnert, Nikolaus Augsten (**University of Salzburg**, Austria) · Cem Okulmus (**Paderborn University**, Germany) · Magdalena Ortiz (**TU Wien**, Austria)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: the arXiv HTML carries an unstripped `todo` block of **reviewer comments** (R1.1, R1.3, R1.4, R3.2, R3.4) inside §5. Those are quoted below where they name a real weakness, and marked as reviewers' words rather than the authors'.

## Abstract

Ontology-based data access (OBDA) was conceived for graph data, but every deployed system targets SQL-like languages that lack the navigational and path-matching features that make graph querying graph querying. Theoretical rewriting algorithms for navigational queries have existed for over a decade and **not one has ever been implemented** — partly because practical graph query languages fell short of their theoretical counterparts and could not express the rewritings that common ontology languages require. The ISO standardisation of **GQL and SQL/PGQ** removes that barrier, and this paper presents the first practical query-rewriting technique for ontology-mediated *navigational* graph queries. Ontologies are written in **DL-Lite_PG**, a DL-Lite variant tuned to property graphs (it adds tests over property values on the left-hand side of both concept and role inclusions); queries are a GQL fragment with nested two-way regular path queries (N2RPQs) that is evaluable in **Cypher**. A proof-of-concept prototype (**ARCO**, in Java) is evaluated on DBpedia and a French municipal sewer-system ontology over Neo4j.

## Progression
- **prev** [A Hybrid Framework for Natural Language Querying of IFC Models with Relational and Graph Representations](260513_Hybrid_NL_Query_Relational_Graph_IfcLLM.md) · 260513
- **peer** 「Fitting Horn DL Ontologies to ABox and Query Examples: A Tale of Simulation Quantifiers and Finite Models」 · 260428 · [Abstractions of Queries in Ontology-Based Data Access](260623_Paper_Abstractions_Of_Queries_In_Ontology_Based_Data_Access.md) · 260623
- **theoretical_motivation** [Knowledge Graphs](200304_Knowledge_Graphs.md) · 200304
