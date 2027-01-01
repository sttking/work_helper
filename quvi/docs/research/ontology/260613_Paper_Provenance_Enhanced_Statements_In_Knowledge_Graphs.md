# Provenance-Enhanced Statements in Knowledge Graphs

**Source** arXiv preprint · 2026-06-13 · [original](https://arxiv.org/abs/2606.15246) · Fabio Vitali (fabio.vitali@unibo.it), Valentina Pasqual — **University of Bologna** (digital-humanities / cultural-heritage KG group; cf. their *Semantic Web* 2024 paper on weaker logical status claims in Wikidata cultural-heritage records)
**Difficulty** L3 · **Verdict** KEEP
- **Keywords (author-supplied)**: modal logic, epistemic logic, doxastic logic, **weak Kleene logic**, description logic, **modal collapse**

## Abstract
The paper's central concern is how to handle **provenance-enhanced statements (PES)** — statements of the form "according to X, φ" — in a knowledge graph. The motivating framing is a distinction the previous version of this doc omitted: graphs in humanities/scholarly domains mostly hold **capta** (claims, interpretations, hypotheses) rather than **data** (observer-independent facts), yet current provenance models treat provenance as *semantically neutral*, leaving underspecified how an attributed claim relates to factual commitment, to other claims, and to reasoning.

The authors propose **DEC**, which interprets provenance *predicates* as indicators of epistemic stance and groups **provenance-homogeneous** sets of statements into **cognitive worlds**. Drawing on cognitive modal logics (doxastic, epistemic, conjectural), DEC characterizes **locality, rationality, and controlled permeation** between cognitive worlds and a distinguished factual core called **"reality"** (`dec:reality`) — enabling reasoning over attributed content *without collapsing disagreements into inconsistencies*. It formalizes a DEC interpretation for RDF datasets that is **conservative over RDF 1.2 semantics** (not RDF 1.1), clarifies intensionality and identity including the **Superman paradox**, and covers three Semantic Web representations: named graphs, quoted triples/RDF-star, **and classical reification**. The prototype reasoner is a **Fuseki *dataset* module** supporting controlled factualisation and explicit detection of **disagreements and delusions** — ⚠️ the previous version of this doc said "disagreement and inconsistency"; *delusion* is a defined technical term with a specific meaning (conflict with reality, not merely with another world).

Running examples are cultural-heritage attribution disputes: the *Salvator Mundi* attribution to Leonardo per Martin Kemp; Shakespeare vs. Edward de Vere as author of *Hamlet*; Archbishop Ussher's 4004 BC.

## Progression
- **see also** [Whose Facts Win? LLM Source Preferences under Knowledge Conflicts](../context_memory/260107_Paper_Whose_Facts_Win_LLM_Source_Preferences_Under_Knowledge_Conflicts.md) · 260107 · [Detecting Knowledge Inconsistencies Across Text, Tables, and Knowledge Graphs](260728_Paper_Detecting_Knowledge_Inconsistencies_Across_Text_Tables_And_Knowledge_Graphs.md) · 260728
