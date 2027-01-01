# Data Analysis in the Wild: Benchmarking Large Language Models Against Real-World Data Complexities

**Source** arXiv preprint · 2026-07-07 · [original](https://arxiv.org/abs/2607.06482) · So Hasegawa, Shailaja Keyur Sampat, Lei Liu, Wei-Peng Chen (**Fujitsu Research of America**, Santa Clara CA)
**Difficulty** L3 · **Verdict** KEEP
- **Code**: https://github.com/SoHasegawa/datagovbench · License CC BY 4.0

## Abstract
Current benchmarks for LLM-driven data analysis "typically focus on fact retrieval from small tables and overlook the challenges of large multi-tabular datasets, external knowledge integration, and exploratory insight discovery." **DataGovBench** is built from **governmental open data** and folds all three gaps into one corpus, with two evaluation tasks: **Table QA** (answering decomposable questions with textual *or visual* outputs) and **Table Insight** (whether a model can produce expert-level findings through exploratory analysis, where no single gold answer exists). Testing state-of-the-art models reveals "significant performance gaps across both tasks," indicating current systems fall short of practical data-analytics requirements. Code and sample data are released. **In the collection this sits on [NL-6](AGENTS.md) (benchmark evolution → post-Spider-2.0 axis diversification) with cross-ties to [NL-EntEval](AGENTS.md) and [NL-15](AGENTS.md); its delta is the *joint* corpus rather than a new axis — each of the three gaps it names is already covered separately by [IndicDB (260415)](260415_IndicDB_Benchmarking_Multilingual_Text_to_SQL_Indian_Languages.md), [AvalancheBench (260522)](260522_Paper_AvalancheBench_Evaluating_Enterprise_Data_Agents_Latent_World_Recovery.md) and [ADE-bench (260415)](260415_Blog_Building_A_Better_Data_Agent_Benchmark.md).**

## Progression
- **prev** [AvalancheBench: Evaluating Enterprise Data Agents Through Latent World Recovery](260522_Paper_AvalancheBench_Evaluating_Enterprise_Data_Agents_Latent_World_Recovery.md) · 260522 — promotes SQL-correct-but-insight-missing to a first-class scored task (Table Insight)
- **prev** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112
- **prev** [Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge](250917_Paper_Text_To_SQL_Benchmarks_Enterprise_Realities_DRAG.md) · 250917
- **prev** [EntSQL: A Benchmark for Grounding Text-to-SQL in Long-Context Enterprise Knowledge](260602_EntSQL_Grounding_Text_to_SQL_Long_Context_Enterprise_Knowledge.md) · 260602
