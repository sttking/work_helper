# Semantic Evaluation for Text-to-SQL with Distilled Test Suites

**Source** EMNLP 2020 · 2020-10-06 · [original](https://arxiv.org/abs/2010.02840) · Ruiqi Zhong, Tao Yu, Dan Klein (UC Berkeley, Yale University)
**Difficulty** L4 · **Verdict** CORE

## Abstract

This paper proposes **test suite accuracy** for estimating the semantic accuracy of Text-to-SQL models. From a large number of randomly generated databases it distills a small test suite achieving high **code coverage of the gold query**, then computes the **denotation accuracy** of the predicted query on that suite — a tight, efficiently computable *upper bound* on semantic accuracy. Evaluating 21 Spider leaderboard submissions and manually verifying 100 disagreement cases (all of which the method judged correctly), the authors find the current Spider metric yields a **2.5% false negative rate on average and 8.1% in the worst case**. Distilled test suites are released for **eleven** Text-to-SQL datasets (Spider, CoSQL, SParC, Academic, Advising, ATIS, Geography, IMDB, Restaurants, Scholar, Yelp).

The formal chain the paper establishes: `exact match ⇒ semantic accuracy ⇒ test suite accuracy ⇒ single denotation accuracy` — exact match is too strict (false negatives), single-DB denotation is too loose (false positives), and test suite accuracy is the tightest computable bracket. The authors are explicit that they **do not** solve SQL equivalence in general: an adversarially constructed query differing from the gold only in extreme cases would fool the metric (they invoke Goodhart's law as a reason to revisit the metric later).

## Progression
- **next** [ROSE: An Intent-Centered Evaluation Metric for NL2SQL](260414_ROSE_Intent_Centered_Evaluation_Metric_NL2SQL.md) · 260414
- **next** [ParSEval: Plan-aware Test Database Generation for SQL Equivalence Evaluation](250701_Paper_ParSEval_Plan_Aware_Test_Database_Generation_For_SQL_Equivalence_Evaluation.md) · 250701 — extends the test-case line from neighbor-query fuzzing to branch coverage over the logical query plan
- **next** [Single-Database Rewards Are Hackable: Counterfactual Execution for Trustworthy Text-to-SQL RL](261125_Paper_Single_Database_Rewards_Are_Hackable_Counterfactual_Execution_For_Trustworthy_Text_To_SQL_RL.md) · 261125 — multi-database denotation oracle moved from evaluation (distilled test suites) into the RL reward (counterfactual copies)
- **see also** [PIVOT and UNPIVOT: Optimization and Execution Strategies in an RDBMS](040831_Paper_Pivot_And_Unpivot_Optimization_And_Execution_Strategies_In_An_RDBMS.md) · 040831 — formalizes the row/column exchange, one source of the shape-driven false negatives this paper measures
