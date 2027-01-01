# km4vs2. There is no analysis mode — a question that depends on what the data shows is one SQL once the Semantic Layer gives its criteria — Decision Record

> Date: 2026-10-27
> Decision: "Analysis question" is not a kind of question, so there is no analysis mode: no lookup-vs-analysis sorting,
>   no drill procedure, no rules of its own. A next query that depends on an earlier result, by value or by shape, is
>   one SQL once its criteria are known. The criteria are Semantic Layer definitions; whether a missing one is asked
>   back or assumed is the deployment's Semantic Layer policy. Running a statement's parts as steps is an execution
>   strategy for any question. Computation SQL cannot do stays with the compute tools.
> Rejected: keep analysis mode with its drill — it sorts questions by a property that does not decide anything SQL
>   cannot already express, and its procedure hard-codes criteria (the axes, "most of the variation", depth) that are
>   business definitions; analysis-specific "ask or assume" rules — the same gap exists for every question that names
>   an undefined term, and a second policy for one kind of question would contradict the first.
> 영향 도메인: nl2sql_runtime, test_infrastructure, semantic_layer, ui_glossary
> Relation: supersedes ADR [0174](0174-analysis-mode-drills-down-on-what-it-saw.md); partially supersedes ADR
>   [p76ee9](p76ee9-semantic-context-replaces-the-analytic-layer.md) (decision 6: analysis topics as Semantic Context
>   skills and analysis mode keeping its drill). p76ee9's retirement of the Analytic Layer, Semantic Context, its
>   citations, write place and migration stand.

## 1. Context

ADR 0174 gave analysis mode a drill-down: a deployment-registered instruction told the SQL agent to sort a question
into lookup or analysis, and for an analysis to descend one `ExecuteSql` per step, each step choosing the next slice
from what the step before showed, and stop when no value explained most of the variation. ADR p76ee9 kept that drill
when it retired the Analytic Layer, moving its rules to NR-I19 and NR-C23 to NR-C26 and its topics into Semantic
Context skills.

What justified a mode was the claim that an analysis question is a different kind of question: one whose next query
depends on the last result, so it must be answered by several executions the agent chooses as it goes. Looking at the
questions deployments actually bring, that dependency splits in two, and neither needs a mode.

- **Value dependency** — the next query needs a value: "B 상품으로 어떤 고객이 유입되니?" needs B's launch date;
  "D 마케팅 한 달, C 상품 가입자수가 늘었어?" needs D's start. The value folds into a subquery or CTE.
- **Shape dependency** — which axis to cut by, which value to narrow to, when to stop: "왜 6월에 개인고객수가
  급증할까?". Once the criteria are known, subqueries, CTEs, GROUPING SETS, window functions and `CASE` express even
  a greedy drill-down of bounded depth as one statement. That is exactly why TI-I88's gold is one conditional SQL.

What a drill needs and the mode did not have is the criteria: the baseline period, the measure, the candidate axes and
their order, what share counts as "most of the variation", the smallest change worth judging, the depth. Those are
business definitions. And a question like "VIP 수수료 감면 혜택이 어필이 될까?" is not an analysis at all but a
missing definition: rephrased as "혜택 이후 VIP 등급 고객 수가 늘었나" it is a lookup.

## 2. Decision

1. **There is no analysis mode.** No turn is sorted into lookup or analysis. NR-I19 and NR-C23 to NR-C26 retire with
   their vocabulary (drill, narrow, stop, axis, slice, analysis mode instruction, topic skill); their IDs stay empty.
2. **Both dependencies are one SQL once the criteria are known.** A value dependency is a subquery or CTE; a shape
   dependency is a conditional statement (GROUPING SETS, window functions, `CASE`) of bounded depth.
3. **The criteria are Semantic Layer definitions.** Finding them is the Semantic Layer's job, as for any term a
   question uses.
4. **Ask or assume is the deployment's Semantic Layer policy.** When a criterion is missing, whether the agent asks
   the user back (`AskUserQuestion`, NR-C13) or assumes something close from the Semantic Layer is decided per
   deployment, for every question, not for analysis.
5. **Stepwise execution is an execution strategy.** Running a statement's parts as several steps (a subquery first,
   its value inlined into the next) is for result size or checking an intermediate, on any question, under the loop
   rules every turn has (NR-C3). It justifies no mode, no sorting step and no rules of its own.
6. **Computation SQL cannot do stays with the compute tools.** Regression, prediction and contribution breakdown are
   `BreakdownMeasure` and `PredictOutcome` (NR-I18), unchanged.
7. **The analysis instruction example is deleted** (`docs/context_examples/analysis.md`); nothing replaces it.

## 3. Why

**A mode needs a difference it acts on.** The mode sorted questions by whether the next query depends on what the
data shows. That property does not change what can be written: both of its forms fold into one statement, and the
evaluation side already accepted this when TI-I88 made the gold one conditional SQL. A sorting step whose two outcomes
end in the same SQL only adds a place to sort wrongly.

**The hard part was the criteria, and they had no owner.** The drill procedure fixed some criteria in prose (one
largest value, "most of the variation", the order a topic listed) and left the rest to the agent's judgment at run
time. Those are the deployment's business definitions: which period is the baseline for "June", which measure is
"개인고객수", which axes are worth cutting by. Where definitions live is the Semantic Layer; a second home for them in
an instruction would drift from the first.

**Asking back is not specific to analysis.** A question that names an undefined term — "어필이 될까", "급증" without
a baseline — has the same gap whether or not someone calls it analysis. Each deployment already decides how its agent
treats a missing definition; one policy, applied to every question, is the only consistent one.

**Several executions are a means, not a kind.** The agent may still run a subquery first to see its value, or split a
large statement to keep a result readable. Those are reasons of execution and apply to any question; under deep_think
the loop already allows them (NR-C3). Giving them rules of their own would recreate the mode by another name.

## 4. Consequences

- **`nl2sql_runtime.md`** — NR-I19 and NR-C23 to NR-C26 retired, their IDs empty; the actions drill, narrow and stop
  and the terms analysis mode instruction, topic skill, axis and slice leave the vocabulary. NR-I19's facts that hold
  for every turn were already NR-C3's (with deep_think off the loop ends at the first successful `ExecuteSql`;
  NO_EXECUTION and DRY_RUN end at the first passing check); NR-C3 now also says no prompt or custom context text
  changes those rows, and that exploration mode is an execution strategy, not a kind of question. NR-I19's paging
  advice is NR-I8's. NR-I18's lookup branch no longer names an analysis-mode drill. Out of scope states that there is
  no lookup-vs-analysis sorting and where the criteria live.
- **`test_infrastructure.md`** — TI-I88 keeps its mechanism (gold is conditional SQL computed from the data at run
  time; criteria written in the gold; same moment as pred) and now covers any turn whose answer depends on what the
  data shows, by value or by shape. Its Why says the criteria the gold fixes are the Semantic Layer's definitions the
  case author makes explicit.
- **`semantic_layer.md`** — SL-I32's sample Skill citation is a criteria-defining name.
- **`ui_glossary.md`** — the retired Analysis Context's note says where its items went, not that analysis topics are
  a kind of Skill.
- **`docs/context_examples/analysis.md`** — deleted; `docs/context_examples/README.md` drops its row.

Known consequences:
- **Deployments that registered the analysis instruction as a Semantic Context skill keep it** until an operator
  deletes it; nothing removes custom context. With deep_think on it still runs as an ordinary instruction; nothing in
  the product refers to it.
- **Semantic Context skills migrated from Analysis Contexts stay** (p76ee9's migration). Their axes and measures read
  as criteria the operator may move into Semantic Layer definitions.

## Appendix

### Changelog
- **2026-10-27** — Written.
