# qp0058. A conversation turn can ask the person: AskUserQuestion is deferred and answered by a card — Decision Record

> Partly superseded 2026-09-30 by [qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md): how the turn pauses and goes on — §2 (1) (the `PreToolUse` hook, `chat.sh ask-host`, `QPLAY_ASK_*`) and §4's two runs. The call now waits in the live session's `canUseTool` and gets the answers in the same run; §2 (5)'s wait is bounded by the sandbox's idle stop. The rest stands: the question kept on the session, the card, a typed answer, only the owner answers.
> Date: 2026-09-28
> 2026-09-30: §2 (3)'s card shape is changed (the direction given: "whatever you judge better") — the options appear once, on the card, as tiles with their descriptions; the message is only the question (or how many). One single-choice question still answers on the pick. `../spec/console_chat.md` I42.
> 2026-10-11: the card gets a field under each question's tiles for an answer that is not among them (the tool's "Other", question by question). Before, the only way to write was the next plain message, and it answered every question with the one text — one question could not be written while another was picked. [답하기] now sends each question on its own, what was written outweighing that question's tiles, and stands on the card even for the one single-choice question that answers on the pick. A written answer reaches the model marked as written, not picked. `../spec/console_chat.md` I42, `orchestrator/AskQuestions`.
> Affects: `../spec/console_chat.md`(I42) · `../spec/claude_agent_harness.md`(I11 · §5 `chat.sh` · §6) · `orchestrator/chat.sh`(`ask-hook`, `ask-host`) · `service/claude/ClaudeStreamJson`(`Deferred`) · `service/orchestrator/AskQuestions` · `AskActionService` · `OrchestratorTurnService`(`paused`, `answer`) · `service/command/QPlayEventService` · `service/command/ChatOrderRouter` · `db/flyway/V20260928_30__chat_session_pending_ask.sql` · #618

## 0. Summary / TL;DR

A conversation turn can ask the person a multiple-choice question.
- **Pause.** claude calls `AskUserQuestion`; a `PreToolUse` hook in `chat.sh` defers it, the run ends with
  `stop_reason: "tool_deferred"`, and the question is kept on the session.
- **Show.** The turn's message becomes the question, with a card under it: a button per option, or a form when there
  are several questions or several may be chosen.
- **Answer.** A click, or the person's next typed message, resumes the session with the answers. The same call fires the
  hook again, which lets it through with the answers as its input.

It applies to the console conversation only. The PR flow is not covered, because editing moves into the conversation sandbox and retires it.

## 1. Context

Every conversation turn is a one-shot `claude -p`. With nobody at the process to answer, `AskUserQuestion` was denied
(`claude_agent_harness.md` I11), and the prompt asked the model to write options as markdown instead. #618 moves agent
runs to a live session later — the first unit of the TypeScript move (#624) — and asked for the question now, in the
current shape.

Measured with claude 2.1.283 (the version the sandboxes run), 2026-09-28:
- A `-p` run offers `AskUserQuestion` only when it has a **permission host**. Without one the tool is not in the init
  tool list, and the model says it has no such tool.
- A stdio MCP tool passed with `--permission-prompt-tool` is a permission host. Under `--dangerously-skip-permissions`
  it is consulted only for tools that need a person.
- A `PreToolUse` hook returning `permissionDecision: "defer"` ends the run with `stop_reason: "tool_deferred"` and
  `deferred_tool_use` (id, name, input). The hook input carries `tool_use_id`, the same across the resume.
- `claude -p --resume` with an empty prompt fires the hook again for that call. `allow` with `updatedInput` = the input
  plus `answers` (question text → label) runs the tool, whose result reads "Your questions have been answered: …", and
  the model continues from there.
- `defer` is honoured only when the call is the turn's only tool call; with several calls it falls through to the
  permission flow.

## 2. Decision

1. **`chat.sh` is its own hook and permission host.**
   - `chat.sh ask-hook` defers, unless the run carries `QPLAY_ASK_TOOL_ID` equal to the call's `tool_use_id` and
     `QPLAY_ASK_ANSWERS`; then it allows with the answers.
   - `chat.sh ask-host` is a stdio MCP server with one tool, named in `--permission-prompt-tool`. It allows an
     `AskUserQuestion` that already carries answers. It denies one that does not — a call the hook could not defer
     because it was not alone — with "call it alone". It denies every other tool.
   - The copy the app places in the workspace every turn carries both, so nothing else reaches the sandbox. The host
     rides in the same MCP file as the turn's MCP settings.
   - `ExitPlanMode` and the host's own tool are denied to the model.
2. **The question lives on the session.** `chat_session.pending_ask` (JSON) holds:
   - the call's id and its questions;
   - the card's message;
   - the space and thread.
   It is set when the turn pauses. It is taken, in one conditional update, by the first answer, so a click and a
   message cannot both resume. It is gone with the session (`/clear`, a new session).
3. **The turn's message is the question.** Its body is the questions and their options as markdown — the one-message
   turn. The card goes under it as a separate message, like the internal quvi answer's report button:
   - one single-choice question: a button per option;
   - otherwise: a choice field per question (checkboxes where `multiSelect`) and [답하기].
   - A question left empty in the form is answered "(no answer)"; a typed answer is marked as written, not picked.
4. **A typed message answers.** While a question waits, the person's next plain message is the answer to every
   question — the tool's "other". The card settles to the answer either way.
5. **No timeout.** The question waits as long as the session does; a stale card does nothing.
6. **Only the session's owner answers**, and only the question still waiting (the id on the card must match).

## 3. Alternatives

- **Keep it off** — options written as markdown are read, then retyped; the answer is not tied to the question.
- **The Agent SDK's `canUseTool` over a live session** — the right end state, and #618's second box. It needs a
  long-lived process per conversation and a protocol client; that is the move's first unit, not a change in the
  current shape.
- **Answer by editing the transcript** — undocumented, and it would break with the CLI.
- **A timeout that answers "(no answer)"** — nothing is held open while a question waits; a timeout would only guess.

## 4. Consequences

- A turn that asks costs two runs: the pause and the resume. The resume starts from the session file, as any next turn does.
- Result files written before the pause are attached to the answer turn's message. The answer turn lists `outputs/`
  after them, so they are not "created during" it. They stay in the sandbox and are not lost.
- Several questions in one turn, or `AskUserQuestion` alongside another tool call, are refused by the host with "call
  it alone"; the model asks again alone.
- When the live session (#618 box 2) lands, this hook, the host and `pending_ask` go; the card and the answer shapes
  carry over.
