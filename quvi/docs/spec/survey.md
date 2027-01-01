# Survey — Business Intent

> ID prefix: SUR
> Related: `sl_version.md` (the Branch rule it edits under, SV-I27), `issue.md` (the Questions it opens),
>   `agent_custom_context.md` (Product skills), `sql_execution.md`, `display_masking.md`. ADR `q8sv3r`, ADR `c6ws2k`.

## 1. Purpose / Why

A Semantic Layer built top-down — tuned until Eval Cases pass — carries what the Gold SQL needed and little else. Where
a Gold SQL is hard to write, or two readings are both defensible (a code column against the raw column it was derived
from), the Eval Cases cannot settle which one the organization means. What settles it is someone going column by
column — "these two should agree, the values say otherwise, why?" — and asking the people who know.

**Survey is that work done by the agent.** It is a Product skill and nothing else; it has no tool of its own — a Question is an Issue kind, opened
with `EditIssues` op `create` and kind `QUESTION`.
The agent measures the Semantic Layer's tables against the database's values with aggregate SQL. What the values
settle, it edits on the conversation's Branch like any edit it makes. What they cannot settle, it asks: the operator
in the conversation when that person can answer, or, as a **Question** others answer by picking, the people who know.
It works from the first connection, before any conversation or Eval Case exists, and on an imported Branch before
merge. Survey adds no settings screen, schedule, node or identity of its own: those are the agent's.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| waiting | A Question is open and has no answer. |
| answered | A Question was answered and closed. |
| closed as wrong | A person closed a Question as Not planned because the question was wrong. |

### Actions

| Action | Meaning |
|---|---|
| measure | Run aggregate SQL over a table (counts, null ratio, distinct count, top values, range, first appearance, Join match ratio) and over what is derived from its values (a date's distance from a reference date, an ordered date pair reversed, negative or zero amounts, how a type value splits which columns are filled, how a type and a code column pair up). |
| edit | Change the Semantic Layer on the conversation's Branch with the agent's edit tools. |
| ask | Ask the operator in the conversation with `AskUserQuestion`; the turn waits for the answer. |
| open | Store a new Question with `EditIssues` op `create`, kind `QUESTION`. |
| refuse | Reject one call that opens a Question, returning why; nothing is written. |

### Other terms

- **Survey**: the Product skill that lays out how the agent measures, edits and asks; loaded with `Skill` like any
  other.
- **Question**: an Issue that asks one thing with 2 to 4 options and the aggregate SQL and result that raised it
  (`issue.md`).
- **Target**: what a Question is about, as `TABLE.COLUMN` names; Questions are told apart by it.
- **Waiting-Question cap**: how many waiting Questions a Universe may hold before the agent opens no more.
- **Evidence**: the aggregate SQL behind a Question, up to 20 rows of its result, and a note on how far the readings
  differ.

## 3. Invariants

#### SUR-I3 · At the waiting-Question cap, no Question opens
- **Applies to**: each call that opens a Question
- **Rule**: when the Universe's waiting Questions are at the cap, the call is refused and nothing is written; the agent
  opens no more and leaves what is still to ask in its reply. The cap is one number for the deployment (default 10,
  1 to 100; a value outside is taken as the nearer end), not a Universe setting — there is no settings screen to set
  it on.
- **Why**: a person's attention is the bottleneck. A hundred Questions waiting in the morning is a queue nobody opens;
  answering is what lets asking go on.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueService#countOpenQuestions` · `quvi-data/src/main/resources/application.yml`
- **Tests**: `QuestionConcurrentConversationsTest` · `QuestionStopsAtTheCapAndNeverReasksTest`
<!-- /generated -->

#### SUR-I4 · A target already asked is not asked again
- **When**: the agent opens a Question
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | open |
|---|---|---|---|
| 1 | a Question on the same target (case and spaces ignored) is waiting, answered or closed as wrong, in this Universe | yes, with that Question's number and answer | no |
| 2 | otherwise | no | yes |

- **Also**: the skill has the agent read the Universe's Questions first and take their answers as facts.
- **Why**: asking again adds work to the person who already answered and invites two answers to one question. The
  check reads the stored Questions, not what this conversation remembers, so two conversations cannot ask the same
  thing twice.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueQuestion#targetKey` · `IssueService#questionsOn`
- **Tests**: `QuestionConcurrentConversationsTest` · `QuestionStopsAtTheCapAndNeverReasksTest`
<!-- /generated -->

#### SUR-I8 · Survey has nothing of its own but a skill and a tool
- **Applies to**: every Survey
- **Rule**: Survey runs as an agent turn, as the person the turn runs as, on that turn's Branch, with the tools
  linked on the agent's node. It has no settings, page, schedule, lease, node, prompt or execution account of its own.
- **Why**: measuring a table is the agent's ordinary read; asking and editing are its ordinary writes. A second
  machinery for the same agent splits identity, bounds and screens in two, and the person who wants Survey on a
  Branch could not get it from a page that only ran on main.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory` · `ProductSkills` · `quvi-data/src/main/resources/seed/skills.yaml` · `quvi-data/src/main/resources/seed/skills/survey.md`
- **Tests**: none
<!-- /generated -->

#### SUR-I9 · What the values settle is edited; what they do not is asked of whoever can answer
- **When**: the agent, measuring under the skill, finds a doubt
- **Evaluation**: first matching row, top to bottom

| # | Condition | edit | ask | open |
|---|---|---|---|---|
| 1 | the values settle it: the list or format of values a description states is corrected to the actual values (a description says `Y/N` and the values are `1/0`) | yes, on the conversation's Branch | no | no |
| 2 | the operator in this conversation can answer it | no | yes | no |
| 3 | otherwise | no | no | yes |

- **Also**: row 3 is a doubt someone else must answer, or any doubt in a turn no one is in. An edit lands on the conversation's Branch — on main the agent opens one first (SV-I27) — and waits for a
  person's merge. Two readings that are both plausible are not settled by the values. When `EditIssues` is not
  linked on the agent's node, the agent says what it would ask in its reply.
  A column whose derived values contradict what its name and description promise is row 3 (or 2 when the operator
  can answer): the values show the contradiction, not the meaning, so the agent does not write a guessed reason into the
  description. A structure seen between columns is an observation of the values at one time: its grounds go in the
  report and the Question's Evidence, never in a description, which must stay true as time passes (no date range,
  count, percentage or "absent from" claim, no observed distribution). A lookup principle that holds over time may be
  written only after the operator confirms it; whether a structure is a business rule is asked. A sentence that names another
  column or a type value, states a use or a meaning, or gives a reason guessed from the results is not settled by the
  values. An all-empty column is not settled by the values either: being empty is true only now, and a description
  calling it unused would hide it once it fills. A doubt is never left only as prose in the reply: each is edited, asked or opened, and when
  one is not, the end of the turn says why.
- **Why**: a Question costs another person's attention and an answer cycle; asking it of a fact the values already
  show wastes both. The operator in the conversation answers faster than a Question, and an edit on a Branch is
  caught in its diff before it reaches production.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/skills/survey.md`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### SUR-C3 · A Question opens as the conversation's operator
- **Applies to**: a successful `EditIssues` op `create` with kind `QUESTION`
- **Rule**: target, header, the question (its title) and 2 to 4 options are required; single or multiple pick;
  evidence keeps at most 20 rows. The Question is opened by the person the agent is working for, recorded via the agent,
  with no assignee or due date (ISS-I9), and its opening line points to the turn that asked it: the turn the calling agent
  names when it calls over MCP, as quring does. A client that names no turn leaves an opening line with the person and
  "via the agent" only. Anyone who can run the agent in the Universe can open one; answering keeps the Issue's rules
  (ISS-I10, ISS-I11). Returns the Issue number.
- **Why**: the person who asked the agent stands for the Question as they stand for its edits; the Trace of the turn is
  where a reader finds why it was asked.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueService#openQuestion` · `McpServer#callingWorkflowId` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpCall.java` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `McpServerStatelessBoundaryTest` · `QuestionStopsAtTheCapAndNeverReasksTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### SUR-A2 · Query Guard gates Survey's SQL like any other agent statement
- **Applies to**: ExecuteSql under the skill
- **Rule**: Survey's SQL is the agent's ExecuteSql, and Query Guard judges it before it leaves for the source DB, as it
  judges every statement the agent runs. Survey adds no exemption. Beside that gate stand ExecuteSql's own gate (names,
  read-only, Access Rules, Masking), the skill's aggregates-only instruction, and a person choosing
  when to run it.
- **Why**: the gate stands on every path where SQL leaves for a customer DB, so a heavy aggregate on a large table
  is refused with a nearest-safe-SQL hint instead of running when the agent measures it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecuteSqlHandler`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **A record of which tables were measured when.** The turns are Traces, and the Issue list with the Question form
  shows what was asked.
- **Asking again when a definition or a distribution changes.** An answered target stays answered.
- **Turning an answer into edits.** That is a separate act on a Branch (ISS-I11).

## Appendix

### Open questions
- Whether a Question should also be answerable by people who know the data but cannot edit the Semantic Layer.
