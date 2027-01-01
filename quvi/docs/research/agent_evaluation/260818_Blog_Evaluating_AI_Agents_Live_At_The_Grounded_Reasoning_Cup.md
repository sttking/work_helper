# Evaluating AI Agents Live at the Grounded Reasoning Cup

**Source** Databricks · 2026-08-18 · [original](https://www.databricks.com/blog/evaluating-ai-agents-live-grounded-reasoning-cup) · Krista Opsahl-Ong, Arnav Singhvi, Josh Joseph, Jasmine Collins, Ivan Zhou, Brooke Wenig, Denny Lee, Michael Bendersky, Erich Elsen, Xing Chen, Matei Zaharia (Databricks)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Eleven academic teams built agents on OfficeQA for two months, then ran them live against OfficeQA Pro V2 (U.S. Treasury documents) over six timed rounds.
- Stanford won at **63.3%** against a team average near **41%** and frontier-agent baselines below **30%**; **18.8%** of questions went unsolved by every team.
- The load-bearing number is a natural experiment on harness attribution: **30.4 points** separated the best and worst teams **running the same model**.

## Progression
This attaches to two lines. On harness attribution — [Measuring Harness-Induced Belief Divergence in Multi-Step LLM Agents](260705_Paper_Measuring_Harness_Induced_Belief_Divergence_Multi_Step_LLM_Agents.md) → [Rethinking the Evaluation of Harness Evolution for Agents](260714_Paper_Rethinking_The_Evaluation_Of_Harness_Evolution_For_Agents.md) — it is the first **in-the-wild natural experiment**, where the model is held constant not by an experimenter but by the competition's own rules. On the enterprise grounded-reasoning line its immediate predecessor is 「Introducing OfficeQA Pro V2: A New Benchmark for Enterprise Grounded Reasoning」, published thirteen days earlier, which already cited this Cup's headline numbers as its external calibration point.

The claim-level delta is the **30.4 pp same-model cross-team spread**, plus the V1→V2 non-transfer observation and a per-team harness inventory. That is real new data, but it is an incremental expansion of a number its own predecessor already quoted, landing on a nine-member attribution line — hence KEEP rather than CORE.

- **empirical_backup** [Measuring Harness-Induced Belief Divergence in Multi-Step LLM Agents](260705_Paper_Measuring_Harness_Induced_Belief_Divergence_Multi_Step_LLM_Agents.md) · 260705
- **peer** [Rethinking the Evaluation of Harness Evolution for Agents](260714_Paper_Rethinking_The_Evaluation_Of_Harness_Evolution_For_Agents.md) · 260714
- **see also** [Building Reliable Data Analytics Agents: Lessons from the KDD Cup](../nl2sql/261008_Blog_Building_Reliable_Data_Analytics_Agents_Lessons_From_The_KDD_Cup.md) · 261008
