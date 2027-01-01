# HybridDeepResearch: Enforcing Rigor Across SQL and Web Search for Enterprise Agents

**Source** Snowflake · 2026-06-03 · [original](https://www.snowflake.com/en/blog/engineering/hybrid-deep-research-benchmark/) · Yite Wang, Xiaodong Yu, Boyi Liu, Yuxiong He, Zhewei Yao (Snowflake AI Research); academic collaborators Ruofan Wu & Fan Shu (University of Houston), Peiran Xu (UCLA), Xiaolong Li (HKU), Soyoung Yoon (Seoul National University)
**Difficulty** L3 · **Verdict** CORE
> 🔴 **No scores are published, and the artifacts are not released.** The post shows results only as Figure 4 and states in the body: *"Benchmark methodology, evaluated task sets, scoring criteria and runtime configurations are documented internally and **available upon request**."* So "ArcticSwarm scored highest" is an **unverifiable first-party claim about a first-party system on a first-party benchmark** — no numbers, no task set, no reproduction path. Read the difficulty hierarchy and the orchestration thesis as Snowflake's reported observations, not as measured public results.

## Summary

- HybridDeepResearch tests whether an enterprise agent can hold a constraint across the SQL/web boundary — the seam Spider/BIRD and BrowseComp/GAIA each leave unmeasured on their own side.
- Three deliberately constructed task families — salience trap, dropping the anchor, skipping the intersection — make a failure say which transition broke rather than only that the run scored zero.
- The inversion worth carrying: search→SQL is hardest by a wide margin and parallel fusion the most tractable, since the DB shortlist filters the fuzzy side. No scores or task sets are published.

## Progression
This benchmark is the evaluation axis of Snowflake's **ArcticSwarm / Hybrid Deep Research series**. Whereas 「ArcticSwarm: Transforming Hybrid Deep Research for Enterprise Intelligence (260602)」, released the same week, covers the system side (multiple subagents + a Gated Bulletin Board), HybridDeepResearch is the diagnostic tool that measures that system and lets **evaluation reciprocally drive system design (a benchmark feedback loop)**. On the nl2sql side, it extends [Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL (260527)](260527_Blog_Arctic_Text2SQL_R2_Beat_Frontier_Models_Enterprise_SQL.md), in which the same Snowflake AI Research team addressed enterprise SQL generation itself — if R2 pushed "the accuracy of the single SQL modality" past frontier models, HybridDeepResearch measures **where that SQL accuracy breaks down when bundled with web search**. In the enterprise-benchmark lineage, [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows (2024-11-12)](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) is the immediate predecessor reference point that addressed SQL-only enterprise workflows, and HybridDeepResearch forcibly binds an **unstructured axis** onto it.

- **prev** [Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL](260527_Blog_Arctic_Text2SQL_R2_Beat_Frontier_Models_Enterprise_SQL.md) · 260527 — The Snowflake SQL-only enterprise accuracy line
- **next** [Training AI Agents Across SQL & Web Search](261026_Blog_Training_AI_Agents_Across_SQL_And_Web_Search.md) · 261026 — same Snowflake team: the benchmark diagnosed the SQL-web handoff failure, this trains the handoff with bridge-entity task synthesis
- **peer** [Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge](250917_Paper_Text_To_SQL_Benchmarks_Enterprise_Realities_DRAG.md) · 250917
- **see also** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112
