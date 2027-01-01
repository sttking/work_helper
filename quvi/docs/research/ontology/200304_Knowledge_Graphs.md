# Knowledge Graphs

**Source** ACM Computing Surveys · 2020-03-04 · [original](https://arxiv.org/abs/2003.02320) · Aidan Hogan (IMFD, DCC, Universidad de Chile), Eva Blomqvist (Linköping), Michael Cochez (Vrije Universiteit **and Discovery Lab, Elsevier**), Claudia d'Amato (Bari), Gerard de Melo (**HPI, Germany** and Rutgers), Claudio Gutierrez (IMFD, DCC, Universidad de Chile), José Emilio Labra Gayo (Oviedo), Sabrina Kirrane · Sebastian Neumaier · Axel Polleres (WU Vienna), Roberto Navigli (Sapienza), Axel-Cyrille Ngonga Ngomo (DICE, Paderborn), Sabbir M. Rashid (Tetherless World Constellation, RPI), Anisa Rula (**University of Milano–Bicocca and University of Bonn**), Lukas Schmelzeisen (Stuttgart), Juan Sequeda (data.world), Steffen Staab (Stuttgart / Southampton), Antoine Zimmermann (École des mines de Saint-Étienne). Acknowledges the **Dagstuhl Seminar on "Knowledge Graphs"** as the origin of the discussions that shaped it
**Difficulty** L2 · **Verdict** CORE

## Abstract
The canonical modern reference on knowledge graphs — though the authors call it a **"tutorial paper"** whose "intended audience includes researchers and practitioners who are **new** to knowledge graphs," explicitly not assuming prior expertise.

**The gap it claims to fill**, stated directly: "we have yet to see a general unifying summary that describes how knowledge graphs are being used, what techniques they employ, and **how they relate to existing data management topics**."

It covers: graph-based data models and how they are queried; representations of **schema, identity, and context**; **deductive and inductive** ways to make knowledge explicit; techniques for **creation and enrichment**; how **quality** can be discerned and graphs **refined**; standards and best practices for **publication**; and an overview of KGs found in practice, split into **open** and **enterprise**. It closes with high-level future research directions.

### The paper's own definition — adopted, not assumed
"The definition of a 'knowledge graph' remains **contentious**, where a number of (sometimes conflicting) definitions have emerged, varying from specific technical proposals to more inclusive general proposals" (prior definitions are surveyed in **Appendix A**). The paper adopts an *inclusive* one:

> **"a graph of data intended to accumulate and convey knowledge of the real world, whose nodes represent entities of interest and whose edges represent relations between these entities."**

- The **data graph** conforms to some graph-based data model; **knowledge** is "something that is known," accumulated from external sources or extracted from the graph itself.
- **Simple vs. quantified statements** is the scaffold the whole paper rests on: *"Santiago is the capital of Chile"* is a **simple** statement that can be accumulated as an edge; *"all capitals are cities"* is a **quantified** statement requiring "a more expressive way to represent knowledge — such as **ontologies or rules**." **Deductive** methods then entail further knowledge (*"Santiago is a city"*); **inductive** methods extract additional knowledge from the graph.
- The three enhancements exist because KGs "are often assembled from numerous sources, and as a result, can be **highly diverse in terms of structure and granularity**": **schema** "defines a high-level structure," **identity** "denotes which nodes … refer to the same real-world entity," **context** "may indicate a specific setting in which some unit of knowledge is held true."
- Purpose, in one line: KGs "aim to serve as an **ever-evolving shared substrate of knowledge** within an organisation or community."

### Why the phrase, and why graphs
- **History**: "knowledge graph" appears in the literature **since at least 1972**, but "the modern incarnation of the phrase stems from the **2012 announcement of the Google Knowledge Graph**," followed by Airbnb, Amazon, eBay, Facebook, IBM, LinkedIn, Microsoft, and Uber — "the growing industrial uptake of the concept proved difficult for academia to ignore."
- **Four stated advantages over relational/NoSQL alternatives**: (1) graphs give "a concise and intuitive abstraction for a variety of domains" where edges capture potentially cyclical relations; (2) they "allow maintainers to **postpone the definition of a schema**, allowing the data — and its scope — to evolve in a more flexible manner … particularly for capturing **incomplete knowledge**"; (3) unlike other NoSQL models, graph query languages support "not only standard relational operators … but also **navigational operators** for recursively finding entities connected through arbitrary-length paths"; (4) standard KR formalisms (ontologies, rules), scalable graph analytics, and ML-over-graphs all apply directly.

## Progression
- **prev** [The Semantic Web](010501_blog_the_semantic_web_berners_lee.md) · 010501
- **prev** [Introducing the Knowledge Graph: things, not strings](120516_blog_introducing_knowledge_graph_things_not_strings.md) · 120516
- **empirical_backup** [Rewriting Ontology-Mediated Property Graph Queries into GQL](260820_Paper_Rewriting_Ontology_Mediated_Property_Graph_Queries_Into_GQL.md) · 260820
