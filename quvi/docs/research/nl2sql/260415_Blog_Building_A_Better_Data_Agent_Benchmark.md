# Building a better data agent benchmark

**Source** dbt Labs · 2026-04-15 · [original](https://docs.getdbt.com/blog/building-a-better-data-agent-benchmark) · **Benn Stancil, Founder at Mode** — built *"with support from dbt Labs and Macro, an automatic context optimizer for analytical agents"*
**Difficulty** L3 · **Verdict** CORE

## Summary

- Benn Stancil introduces ADE-bench (Analytical Data Engineering Benchmark), a dbt-native data-agent benchmark built on the claim that better context beats a better model.
- Tasks run inside a real environment — a full dbt project plus database in a Docker sandbox — so what is compared is architecture and context strategy, not which LLM writes SQL best.
- Ambiguous analytical questions become gradeable as select-all-that-apply multiple choice, and the harness is built for data teams to re-run it on their own data and repos.

## Progression
In the data agent benchmark progression, where [Can AI Agents Answer Your Data Questions? A Benchmark for Data Agents](260321_Data_Agent_Benchmark_DAB.md) presented an academic benchmark evaluating multi-database/cross-system query ability, this post shifts the very axis of evaluation from model comparison to **context/architecture comparison**. Furthermore, where [Semantic Layer vs. Text-to-SQL: 2026 Benchmark Update](260407_Blog_Semantic_Layer_Vs_Text_To_Sql_2026_Benchmark_Update.md) showed the quantitative result that "data modeling has more leverage than the model," ADE-bench lifts that conclusion into a benchmark *design principle* — treating context as a first-class evaluation target and proposing a methodology for data teams to self-serve reproduce it with their own data.

- **prev** [Can AI Agents Answer Your Data Questions? A Benchmark for Data Agents](260321_Data_Agent_Benchmark_DAB.md) · 260321
- **next** [Evals Are Broken, Use Them Anyway](../agent_evaluation/260606_Blog_Evals_Are_Broken_Use_Them_Anyway_Cline.md) · 260606
