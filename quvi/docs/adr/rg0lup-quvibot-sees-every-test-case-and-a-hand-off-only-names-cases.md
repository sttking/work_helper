# rg0lup. QuviBot sees every Test Case, and a hand-off only names cases — Decision Record

> Date: 2026-10-27
> Decision: Remove the QuviBot session's test-run scope. The agent sees and runs every Test Case of its Version and narrows with its own `testIds`; the Agent Test hand-off opens QuviBot with a draft naming the picked cases by display_no; the page's run button runs the page selection directly.
> Rejected: keep the scope and fix the hand-off that lands on another session — it fixes a fence that now hides what the agent needs; keep the scope behind the page's run button only — the page selection is already the run target, and a session adds nothing there.
> 영향 도메인: test_infrastructure (TI-I47, TI-C5, TI-C6, TI-C7, TI-C8, TI-I20, TI-A6, TI-A29; TI-A7–TI-A10 vacated), quvibot (BOT-A14, BOT-A19, BOT-A21, BOT-A22; BOT-A16 vacated), agent_custom_context (ACC-I19)

## 1. Context

The Agent Test page handed a selection to QuviBot by issuing a new QuviBot session bound to the selected Test Cases
and opening it. The session's scope then fenced the agent: `RunTest` skipped numbers outside it and refused when none
remained, `GetTestStatus` answered only inside it, and the edit tools' affectedTests were cut to it. A rail at the top
of QuviBot showed the scope, fed by a `scope_info` push on every session switch. The page's own run button went through
the same mechanism: it issued a scope session and the server ran that session's scope.

The fence came from a time of small models: a model that read cases it did not need ran out of context and lost its
way. Three things changed.

- The fence now hides what the agent needs. `RunTest` asks for every affectedTests number after a Semantic Layer edit,
  and the fence skipped those outside it without a word, so a regression there went unseen. A case the person named
  but the fence hid came back as not found, which the agent cannot tell from a missing case.
- The tools no longer flood the context: `GetTestStatus` carries counts and numbers until cases are chosen, and
  `RunTest` takes `testIds`. An MCP agent has always worked this way, with no scope.
- The work has moved to MCP, where there is no page to pick from, and the web hand-off was broken: the QuviBot page
  could land on a session other than the one issued, and the rail stayed empty.

## 2. Decision

1. **No selection fences the agent.** `RunTest`, `GetTestStatus` and affectedTests cover every case of the
   conversation's Version. The session stores no scope, the `scope_info` push and the rail are removed, and so is the
   endpoint that issued a scoped session.
2. **The hand-off names cases.** "Open in QuviBot" on the Agent Test list and on a run's results opens QuviBot with a
   draft naming the picked cases in the tools' argument form (`testIds: [3, 7, 15]`, display_no), so the agent copies
   them into the call as written; the same way other screens hand over (Issue, Suggestion).
   The person reads, edits and sends it. The button on a single case's detail is removed: one case is quicker typed.
3. **The page's run button runs the page selection.** It sends the selected cases with the request and involves no
   QuviBot session. The server still labels page runs as their own series.
4. **No guard against running every case.** `RunTest`'s description already asks for affectedTests; MCP runs this way.

## 3. Why

A fence trades the agent's judgment for the person's. With a weak model that trade paid; with a capable one it costs
correctness — the fence silently removes the regression check the tool asks for. Narrowing belongs in the call, where
it shows (`testIds`), not in an attribute the agent cannot see.

The person's intent survives in the draft: the numbers they picked are the first thing the agent reads, and display_no
is the same number on the page and in QuviBot, so nothing is translated. The scope had been a session attribute so
that tabs of one browser would not overwrite each other's selection; with no scope there is nothing to overwrite.

## 4. Consequences

- **`test_infrastructure.md`** — TI-I47: the page's run button runs the selection it sends; no session. TI-A29 (new):
  QuviBot sees every case, and a hand-off only names cases. TI-C7 and TI-C8: `GetTestStatus` without a run coordinate
  answers for every case of the Version. TI-C5, TI-C6, TI-I20, TI-A6 and the case_key vocabulary drop their scope
  mentions. TI-A7, TI-A8, TI-A9 and TI-A10 are deleted; their numbers are not reused.
- **`quvibot.md`** — BOT-A16 is deleted (its number is not reused). Restore, the session body (BOT-A14), reattach
  (BOT-A19), the session list (BOT-A21) and the address rule (BOT-A22) no longer mention scope or the scope hand-off.
- **`agent_custom_context.md`** — ACC-I19's list of session attributes drops the test-run scope.
- **Stored data** — sessions saved before this keep a `scope` field in the text store. Nothing reads it; deleting a
  session still deletes it.

## Appendix

### Changelog
- **2026-10-27** — Written.
