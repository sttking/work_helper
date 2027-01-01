# Wikidata: A Free Collaborative Knowledgebase

**Source** CACM · 2014-09-01 · [original](https://dl.acm.org/doi/10.1145/2629489) · Denny Vrandečić (Google), Markus Krötzsch (TU Dresden)
**Difficulty** L2 · **Verdict** CORE

## Abstract
Wikidata is a free and open collaborative knowledge base operated by the Wikimedia Foundation, serving as the central structured-data store for all Wikimedia projects including Wikipedia — the authors' own framing is a multilingual **"Wikipedia for data"**, and, formally, "a specific kind of curated database". It uses a data model composed of Items (Q-id), Properties (P-id), and Statements (property-value pair + qualifiers + references + rank), and is run by community-based governance where anyone can edit — **including the schema**: "contributors edit the population number of Rome but also decide whether there is such a number in the first place." As of **February 2014** it held approximately **14.5 million items**, more than **30 million statements** over more than **900 properties**, **45.6 million labels**, and had received input from more than **40,000 contributors**. This paper describes Wikidata's motivation, seven characterizing design decisions, data model, community process, applications, and prospects.

The problem it exists to solve is stated numerically: Wikipedia's data is "buried in **30 million Wikipedia articles in 287 languages** from which extraction is inherently very difficult", and Wikipedia offers no direct access to most of it through query services or data exports.
