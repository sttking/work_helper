# dyrhyv. Effort Presets are fixed levels: a person keeps a default, a run picks one, and Test Cases are judged per level — Decision Record

> Date: 2026-11-20
> Decision: Keep the Effort Preset as four fixed levels (none, low, medium, high). The level a question runs on is the
> request's pick, else the asking person's account default, else the version default; the chip's pick stays with its
> conversation and the API and MCP take it as an argument. Each turn records its level. A Test Run runs on one level it
> picks (never the runner's account default), records it, and compares only with runs on the same level. A Test Case
> may set a Pass level, and a run judges every case whose Pass level is at or below its own — cumulatively. QuviBot's
> RunTest takes a level and returns that verdict, and its Test Case Suggestions can set the Pass level.
> Rejected: operator-named presets — every deployment would name its own, screens would differ per customer, and a
> Test Case could not say which level it needs; one level applied to every node, or yielding to each node's own
> setting — see ADR k5h14q; the chip writing the account default — a pick made for one conversation would change that
> account's API and MCP answers; the account default reaching Test Runs — one case would be graded on a different
> level depending on who pressed Run; running every level on every Test Run — four full passes over the cases on the
> deployment's model server; judging each level only by its own cases — a careful level that loses what a faster one
> answers would not show as a regression.
> 관계: partially supersedes ADR [k5h14q](k5h14q-a-question-picks-a-fixed-effort-preset-per-request-not-per-account.md)
> (§2's order gains the account default).
> 영향 도메인: pipeline, universe, chat_workspace, test_infrastructure

## 1. Context

A customer asked to let people switch thinking on and off themselves: thinking makes analysis questions right but makes
every answer slower, and their staff ask mostly analysis questions. That deployment had already tuned the thinking
level of every node for speed — the query agent on low, for example — so a single level picked on the chat chip either
overrode tested node settings or changed nothing while still being shown.

ADR k5h14q answered the node problem: the chip picks one of four fixed Effort Presets, and each node config says what
each preset means for it. It left the account default for later, and nothing yet told an operator whether a level was
good enough, or let QuviBot help tune one.

## 2. Decision

**Levels**
- Four fixed levels, the same in every deployment. A node config sets its thinking level per level; an empty one
  follows the node's own effort. The version switches levels on and names a default.

**Which level a question runs on**
- The request's pick → the asking person's account default → the version default. With levels off, none.
- Chat: the chip's pick belongs to the conversation, and a new conversation starts from the default. The account
  default is set in the account window, apart from the chip.
- API and MCP: the request carries the level; without one, the account default, then the version default.
- A Test Run, a Conversation Trigger turn and a Starter Question check run in place of a person and never take an
  account default.
- Each turn records the level it ran on; Trace shows it, and a resumed clarification continues on it.

**Agent Test**
- A run picks its level (default: the version's) and records it with its run conditions. The default comparison is the
  previous completed run on the same level. Levels are run when picked — one run each — not all at once.
- A Test Case may set a Pass level. A run judges every case whose Pass level is at or below its run level: Fail if any
  judged case fails, needs review if only Grain, Range or Undecidable remain, else Pass. Cases above are reference.
- The run page shows, per level, the latest run on that version with its verdict and average time, and can start a run
  on any level. The Test Case list groups by Pass level.

**QuviBot**
- RunTest takes a level and returns the run's level and verdict, with the failing case numbers. GetTestStatus shows
  each case's Pass level and a run's level. SuggestAddTestCase and SuggestEditTestCase can set the Pass level; a
  person applies it.

## 3. Why

- **Fixed levels, not names.** None, low, medium and high are the levels people already know from other AI products, so
  the chip needs no explanation. A deployment naming its own presets would show each customer a different screen, and
  a Test Case could not state which level it needs, so levels would blur together in testing. Fixed levels give chat,
  the API, MCP and Agent Test one vocabulary.
- **Request, then account, then version.** The person asking decides first; someone who always wants one level should
  not have to pick it in every conversation or every API call. The chip stays per conversation because it is a choice
  for the question at hand; the account default is a choice for everything the account asks, and is made where that
  is visible.
- **Runs do not take the runner's default.** A run is a measurement of the version. Its level is a run condition like
  the model, so it is recorded and compared like the model.
- **Pass levels, judged cumulatively.** A pass rate cannot say whether a faster level is good enough. A list of
  questions each level must answer can, and it gives QuviBot a target: find the fastest node settings that still pass.
  A more careful level must not lose what a faster one answers, so a high run failing a low case is a regression.
- **QuviBot proposes, a person applies.** Pass levels change what is graded; they arrive as Suggestions like every other
  Test Case change.

## 4. Consequences

- **`pipeline.md`** — PL-I15: the account default row; turns record their level and resume on it.
- **`universe.md`** — UNI-I10: a person may keep one default Effort Preset on their account.
- **`chat_workspace.md`** — CW-I14: a new conversation starts at the account default, else the version's.
- **`test_infrastructure.md`** — TI-I93 (run level), TI-I94 (Pass level and the cumulative verdict), TI-I26 (same-level
  comparison), TI-I58 (the run level is a run condition), TI-I9 and TI-A4 (the Pass level axis).
- **`ui_glossary.md`** — Effort Preset, Pass 단계.

## 5. Intended asymmetries / exceptions

- A run loads the runner's custom context (TI-I5b) but not the runner's account default level: the context is part of
  what production sends, the level is the run's own condition.
- Not yet decided: whether QuviBot may propose changes to a node's per-level thinking — that needs a Pipeline edit op
  for QuviBot, which BOT-C1 leaves undecided. Until then QuviBot reports which node and level to change, and a person
  changes it in the Pipeline.

## Appendix

### Changelog
- **2026-11-20** — Written.
