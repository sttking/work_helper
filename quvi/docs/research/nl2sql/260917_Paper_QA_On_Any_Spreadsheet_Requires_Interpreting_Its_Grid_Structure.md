# Q&A on Any Spreadsheet Requires Interpreting Its Grid Structure

**Source** arXiv preprint · 2026-09-17 · [original](https://arxiv.org/abs/2609.20732) · Zofia Smoleń
**Difficulty** L2 · **Verdict** CORE
**Source access** arXiv abstract page only; the chunking framework and its benchmark comparison are in the PDF and unread here.

## Abstract

A spreadsheet is not a table. It is two-dimensional unstructured data — merged cells, several regions on one sheet, rows that are headers, notes or totals rather than records — and a RAG system that flattens the grid and treats it as a relation loses exactly the structure the question depends on. The paper proposes splitting any spreadsheet into interpretable chunks via **cell role annotation**, semantically labelling each cell's function so that the chunk handed to the model carries its own interpretation. This beats the prior state of the art, and the more interesting result is *how* it helps: the gain arrives through **enriched context aiding answer generation, not through improved retrieval accuracy**. The paper then argues against its own mechanism. Cell roles are continuous and effectively unbounded, while a classifier is confined to a finite pre-defined label set, so discrete cell classification faces a hard ceiling that even human-level annotation cannot lift. The conclusion is a direction rather than a system: the spreadsheet-to-LLM bottleneck should be attacked with **dimensionality reduction that flattens 2D unstructured spreadsheets directly into 1D unstructured text**, on the premise that text chunks are what downstream RAG can actually interpret and generate from. No benchmark numbers appear in the abstract, so the size of the reported margin is unverified here.
