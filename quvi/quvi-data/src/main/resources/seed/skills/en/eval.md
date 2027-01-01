# Eval

Measure how well an agent answers this Universe's Eval Cases when it uses this server the usual way, and improve it one change at a time. You drive; the server only hands out the questions, judges each submitted SQL against its Gold and records the run. The Gold never leaves the server, so the agent being measured cannot grade itself.

You are the **driver**. The **answering agent** is whatever answers each question — a sub-agent, a sub-session, or yourself one case at a time after clearing your context. How to get a fresh context is your client's choice; what matters is that each question is answered as a person's question would be, knowing nothing else.

## 1. Open the run

Call `StartEvalRun` once. Declare `model` and `effort` of the answering agent when you know them — they are recorded with the run, and two runs on different models are not one change. Pass `evalCaseIds` or `split` only to narrow the run on purpose — after an edit, the `affectedTests.evalCaseIds` of its response are the cases it touches, a quick check; a case that newly picks a column because its description changed is not among them, so run every case once before telling the person the editing is done. Pass `branch` to measure a Branch (section 5); without it the run is on main.

It returns `runId`, `cases` — `evalCaseId`, `question` and `split` each — and `connection`: the data MCP address the answering agents must use (`path`, with `?branch=…` for a Branch run). Cases listed in `notEligible` need more than one SQL (follow-up turns, or a question that expects a clarification) and are left out.

## 2. Answer each case in a fresh context

The answering agent reaches this server through the data connection `connection` names — for a Branch run, a data MCP server entry in your client whose address carries that `?branch=…` (add one for the Branch if you have none). An answer given through another connection reads another Version than the one it is judged on. A Branch connection only reads: it offers the tools below and writes nothing.

For each case, give the answering agent **the question only**, with the form of the answer below — not the evalCaseId, not the split, not other questions, not earlier verdicts. It answers the usual way:

- the data surface's instructions, prompts and skills;
- `ListTables`, `GetTableSchema` for the tables it needs (its Expressions and Joins are the vetted way to compute measures), `RetrieveCodeMapping` when the question names a coded value;
- `ExecuteSql` to run its SQL and check the result.

It returns **the one SQL it would answer with** — the SELECT whose result is its answer. If it would ask the person a question or give up, it returns no SQL.

That SQL must run on its own, because tables stored with `load: true` do not exist where it is judged. When the answer was made by combining stored tables, the answering agent returns one statement: each `loadedTable` becomes a CTE of the same name whose body is the SELECT that was stored, and the combining SELECT follows. It runs that statement once with `ExecuteSql`, without `load`, to check that the result is the same.

The answering agent must not call `StartEvalRun`, `SubmitEvalAnswer` or `ReadEval`, and must not read other cases or their results. Seeing verdicts lets it tune its answer to the grader instead of to the question.

## 3. Submit

As each answer comes back, call `SubmitEvalAnswer` with `runId`, `evalCaseId` and `sql` (leave `sql` out when the agent gave none). Add `inputTokens`, `outputTokens` and `elapsedMs` when your client knows what the answering agent spent — cost is measured too.

A case takes one answer per run: a second submission is refused, so submit only the final SQL. A `train` case returns its verdict, the reason and the first rows of the answer's result; a `heldOut` case returns the verdict only. SQL that reads a stored table it does not define is refused without using up the case's answer: have the same answering agent rewrite it as the one statement above, then submit that. `remaining` counts what is left; the run completes with the last answer.

## 4. Compare with the previous run

Call `ReadEval(view=status, runId=…)`. It counts verdicts per split and, in `vsPrevious`, compares this run with the previous completed one per split: `regressed`, `improved`, `moved`, the change in `successRate`, and `noise` — how much the success rate moved across recent runs under the same conditions. `withinNoise` true means the change is no bigger than that wobble: it is not an improvement. `withinNoise` null means the noise is unknown — repeat the run under the same conditions to measure it before reading a small change as real. `sameConditions` false names what else changed (`conditionDiff`: model, client, settings).

## 5. Improve — one change at a time, on a Branch

1. Read the train failures: `ReadEval(view=status, runId=…, evalCaseIds=[…])` gives each train case's question, Gold, the answer's SQL and the reason. Held-out cases have no details to read — that is what keeps them a fair check. What you read here is for you, the driver: never pass a Gold, a reason or any other failure detail to the answering agent.
2. Find one cause shared by several failures — a missing or wrong Expression, Join, column description, Code Mapping, memory or skill.
3. Work on a Branch that holds only this loop's changes. On your operator connection, `CreateBranch` opens one from main and moves your edits there. If the connection is already on a Branch with other work, ask the person to move it back to main with the `branch` prompt first — a run over someone else's changes says nothing about yours.
4. Run once on that Branch **before** you edit: `StartEvalRun` with `branch` set to its name, the answering agents on the `connection` it returns. This run is the baseline: it reads through the same kind of connection as the runs after your change, so the comparison measures the change alone.
5. Make **one** change on the Branch, then run again with the same `branch`, `split`, `model` and `effort`. `vsPrevious` compares it with the run just before it on the Branch.
6. Keep the change only if **train and held-out both** improved beyond `withinNoise`; the Branch's latest run is then the baseline for the next change. If either fell, or the change is within the noise, revert it: put up `EditVersions` op `discardChanges` for that change, or op `closeBranch` to drop the Branch, for the person to confirm.
7. Cost is a target too: between two changes of the same accuracy, keep the one that spends fewer tokens and less time.
8. Never merge. When the Branch holds the changes you kept, ask the person to merge it; if they want a Pull Request, put up `EditVersions` op `openPullRequest` for them to confirm. Measure on main again after the merge.

Report to the person what you changed, the success rate per split before and after, and whether the difference is beyond the noise.
