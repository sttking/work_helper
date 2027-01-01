# FERN: Cross-Benchmark Table Retrieval for Text-to-SQL with Frozen Retrievers and Learned Ranking

**Source** arXiv · 2026-11-10 · [original](https://arxiv.org/abs/2611.14477) · Arjun Rao, Nishant Gopinath
**Difficulty** L2 · **Verdict** KEEP
**Source access** Abstract page only; the full text was not read, so figures beyond the abstract are unverified.

## Abstract

Table retrieval over pooled catalogs (BIRD, Spider, Fiben) without a generative LLM. **FERN** fuses three frozen retrievers into 100 candidates, describes each with up to 120 features, and reorders them with LightGBM rankers fitted once on BIRD's training questions. It is compared against the published table recall of RASL, which uses Claude 3.5 models. On Spider, where the ranker was not fitted, the candidate pool alone reaches RASL's published recall at fifteen tables (98.0), and the ranker raises complete@5 (every gold table in the top five) from 83.9% to 95.6%. At five tables recall is within one point of RASL on Spider (96.7 vs 97.0) and on BIRD with evidence hints (96.6 vs 97.5), but 8.2 points below on BIRD without them (89.3). It falls far short on Fiben at fifteen tables (54.2 vs 69.2, different question sets) and its complete@15 on 121 real BEAVER questions is below both BEAVER-trained retrievers. Median latency on BIRD dev is 208 ms per question on one A100, with no hosted model calls.
