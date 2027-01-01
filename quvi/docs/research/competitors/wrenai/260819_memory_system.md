# Memory system — recall, retrieval backends, and the grep default

## Overview
- **Vendor**: Wren AI
- **Product**: Wren AI OSS
- **Subsystem**: memory
- **Doc URL**: https://docs.getwren.ai/oss/concepts/memory_system
- **Captured at**: 2026-08-19
- **Topics**: LanceDB optional extra, grep default, lexical fallback, embedding similarity, knowledge/sql, derived index, wren memory recall/fetch/store, disposable index

## Summary
Memory is the retrieval layer over the durable `knowledge/` corpus. The durable source of truth is markdown — `knowledge/sql/*.md` (NL→SQL pairs) and `knowledge/rules/` — and the index over it is **"disposable."** Two backends ship:

- **With the `memory` extra — LanceDB**: a persistent embedding index under `.wren/memory/` (gitignored, rebuildable). Retrieval is **"semantic — embedding similarity, so paraphrases match (store *'monthly revenue'*, recall *'sales per month'*)"**, and schema search by embedding is available.
- **Without the extra — grep, and this is the default**: **"lexical — token overlap + substring over `knowledge/sql/*.md`, read directly at query time."** Zero dependencies. Paraphrases lacking shared words won't match, and **schema search is unavailable**.

Pipeline participation: `wren memory recall` (similar accepted questions/SQL) → `wren memory fetch` (relevant schema items) → agent writes and executes → `wren memory store` (persist the confirmed pair). Switching backends requires no change to the markdown.

## Snapshot context
The retrieval half of [Agent learning](260819_agent_learning.md), and **a correction to [Architecture](260814_architecture.md)**, captured five days earlier, which recorded retrieval as running on a LanceDB vector store without noting that the vector store is an optional extra and the shipped default is lexical.

## Key Insights

### The two backends, side by side
| | LanceDB (`memory` extra) | Grep (default) |
|---|---|---|
| Method | embedding similarity | token overlap + substring |
| Paraphrase recall | yes | no — needs shared words |
| Schema search | available | **unavailable** |
| Dependency | vector store + embeddings | none |
| Index | persistent, `.wren/memory/`, rebuildable | none — files read at query time |

### The invariant that makes this work
`knowledge/` is durable; the index is derived and disposable. The product must be correct with the index switched off, which is precisely what the grep path is.

## Practical Takeaways
- A product can ship a serious retrieval story with **no vector store in the default path** and treat embeddings as an opt-in upgrade.
- Making the index disposable and the corpus durable is the discipline that makes a backend swap a non-event.
- Read-the-files-at-query-time is viable because the corpus is one markdown file per pair and small; it would not survive at catalog scale.

## Related Posts
- [Agent learning](260819_agent_learning.md)
- [Architecture](260814_architecture.md)
- [Correctness](260819_correctness.md)

## Competitive read

⭐ **This document exists mainly to correct the archive's own prior capture, which is this directory's highest-value output — and the correction bears directly on the no-vector-DB question held at `docs/spec/semantic_layer_retrieval.md`.**

(1) **Archive correction (rule 4).** [Architecture (260814)](260814_architecture.md) states retrieval "runs on a **LanceDB vector store** holding two collections," and its Competitive read built a real argument on that — that an open-source, embeddable product carrying an embedded vector store shows such a store is not obviously an air-gap problem or an operational burden. **The current docs do not support that reading.** LanceDB is an **optional extra**; the default backend is grep — lexical token overlap and substring over markdown, zero dependencies. Either the product moved between 2026-08-14 and 2026-08-19, or the original capture generalized from the extra to the default. The inline correction has been marked on that file.

(2) **The consequence: the evidence now points the other way on the vector-store question.** The nearest peer product, unconstrained by air-gap and free to depend on anything, **ships lexical retrieval as its default** and treats embeddings as an upgrade for one specific failure — paraphrase recall. The question this bears on: whether a vector store is justified at the operating cardinality, and what kind of recall miss would justify adding one. → `docs/spec/semantic_layer_retrieval.md`, `docs/spec/code_mapping.md`.

(3) **But the experiment gets sharper, not cancelled.** Wren has now localized *where* embeddings earn their cost: paraphrase matching over stored NL→SQL pairs, plus schema search, which the lexical path cannot do at all. So the question the archive filed as "does embedding retrieval beat a tuned lexical retriever at the operating K" should be **split**: (a) **semantic-layer element retrieval**, and (b) **stored-question recall**, where Wren says plainly that lexical fails on paraphrase and where a gold corpus is the analogous asset. On Wren's own localization, (b) is the likelier place to find a real gap. `Q?: does a measured recall@K miss on gold SQL appear at (a), at (b), or at neither?` → `docs/spec/semantic_layer_retrieval.md`, `docs/spec/code_mapping.md`, `docs/spec/suggestion.md`.

(4) **The disposability discipline, made concrete.** Wren's index is "disposable, `knowledge/` is durable," and the grep backend is what makes that concrete rather than aspirational: Wren can *run with the index deleted*, which is the only real proof that a derived layer is derived. The question this decides: which layers are framed as derived and evictable — the data substrate, the retriever index, both — and whether each is shown to be regenerable by running without it. → `docs/spec/data_layer.md`, `docs/spec/semantic_layer_retrieval.md`.
