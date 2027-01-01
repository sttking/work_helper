# QuaQue: Design and SQL Implementation of Condensed Algebra for Concurrent Versioning of Knowledge Graphs

**Source** arXiv · 2026-03-19 · [original](https://arxiv.org/abs/2603.18654) · Jey Puget Gil, Emmanuel Coquery, John Samuel, Gilles Gesquière (Université Claude Bernard Lyon 1 / CNRS / INSA Lyon / Université Lumière Lyon 2 / École Centrale de Lyon / CPE Lyon — **LIRIS UMR 5205**, Villeurbanne, France)
**Difficulty** L4 · **Verdict** CORE

## Abstract

This paper proposes a **condensed algebra** and its SQL implementation for querying across multiple versions of a versioned knowledge graph. **QuaQue**, a key component of the **ConVer-G** system, translates SPARQL into SQL over a relational model where versioning information is compactly stored as **bitstrings** — each quad carries a validity bitstring whose *i*-th bit indicates presence in version *i*. This pushes version-filtering logic down to the RDBMS as **bitwise operations**, reducing the I/O overhead typical of multi-version queries. The paper presents the algebra's key concepts, details the SPARQL-algebra → SQL translation, and benchmarks against a native RDF triple store (Apache Jena TDB2).

### Motivation — why linear history is insufficient
- As KGs move "from static repositories to dynamic assets," there is a need for **concurrent** versioning: in domains such as **urban planning**, where datasets undergo parallel modification by multiple stakeholders, "a linear history is insufficient." Systems must support **branching, merging, and analysis of concurrent states without excessive data redundancy."
- RDF and SPARQL "were primarily designed for static or monotonically increasing datasets," so native versioning support remains a challenge.
- The standard workaround — **Named Graphs** to isolate versions — is efficient for reading *one* version but "leads to significant data duplication and increased query latency when querying **across** multiple versions."
- ConVer-G's bet: bridge graph-versioning requirements to "the mature optimization capabilities of RDBMSs" rather than build a new engine.

### The four stated contributions
1. A novel **condensed relational model** using bitstrings to store concurrent KG versions
2. Implementation of a **condensed algebra** and the **QuaQue translator** mapping SPARQL algebra to SQL
3. A comparative benchmark showing QuaQue **outperforms Apache Jena** in multi-version query scenarios
4. A **fully reproducible** approach — ConVer-G and the benchmark framework released as open-source, with a containerized (Docker) setup automating database setup, dataset loading, and query execution

> ⚠️ **Read contribution 3 against §V-C3.** The measured margin is 6–14%, purchased with ~6.8× the storage, and the authors themselves conclude the value is interoperability rather than speed.
