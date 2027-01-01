# vd1z5f. A turn is one workflow row, opened when asked and filled when answered; CLAUDE.md snapshots are stored once by hash and never deleted; a preference is stored with what it lasts as long as — Decision Record

> Date: 2026-04-23
> Affects: `../spec/conversation_model.md` (I3 · I4 · I5 · I6 · §5 session issuance, user persistent state · §6) · `server/src/db/schema/{workflow,claude_md_blob,chat_session,user_context}.ts` · `server/src/modules/chat/ConversationLogService.ts` (`recordQuestion` · `answerTurn` · `answerLatest`) · `server/src/db/repositories/ClaudeMdBlobRepository.ts` · `server/src/modules/chat/UserContextService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts`
> Written 2026-10-01 from the spec §2 that #606 deleted (#608); the decision is older than this record.

## 0. Summary / TL;DR

Three rules on how a conversation is stored:

- **One turn is one `workflow` row, written twice.** The question is inserted when it arrives, with no answer time:
  that row is in flight. The answer fills the row when it comes. The chat message name is UNIQUE, so a question
  recorded twice is one row. The answer goes to rows named by session and time, never to "whatever is oldest".
- **The CLAUDE.md a turn was answered under is stored once per content**, in `claude_md_blob`, keyed by the SHA-256
  of its text. A turn holds only that key. The store is append-only: nothing can delete a blob, because a turn
  points at it.
- **A preference is stored with the thing it belongs to.** The effort level belongs to a session and ends with it
  (`chat_session.effort_level`, default `high`). The live tool-progress preference is a person's taste and survives
  restarts and new sessions (`user_context.stream_tool_use`, null = the global default).

Numbers: **116 turns → 6 blobs (95% dedup), measured in dev** (`cff1f7d3`). **The `high` default was
decided (2026-10-01).** How a turn's answer is produced is ADR [qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md),
and which session a message goes to is [qp0072](qp0072-a-conversation-per-thread.md). Neither is repeated here.

## 1. Context

- **2026-04-23 (`cf3adfe8`): live progress got a switch.** Tool calls began to show live, patched into one Chat
  message. The same commit added two settings for it:
  - a global default, `qplay.stream-tool-use`;
  - a per-person override in `user_context.stream_tool_use`, set with `/stream on|off|status|clear`.

  `user_context` was already keyed by email and held the `/use` target, the state meant to outlive a restart.
- **2026-04-24 (`3ecbc431`): one row per question and answer.** The message table (one row per USER, ASSISTANT or
  SYSTEM message) became `workflow`: a question, its answer, its tool calls and the CLAUDE.md in force. Exploration
  was asynchronous, so the row is inserted with `user_text` and a null `answered_at`, and an update fills
  `assistant_text`, `tool_calls` and `answered_at`.
  - Google Chat retried webhooks, so `user_chat_message_name` is UNIQUE, and `recordQuestion` returns the existing row
    for a name it already has.
  - The answer was filled by `answerLatest`: the oldest unanswered row of the session. That presumed Google Chat's
    one-answer-per-question rhythm.
- **2026-04-28 (`5e2307e8`): answers landed on the wrong turns.** PR plans and applies ran asynchronously and
  overlapped, and `answerLatest` put one plan's result on an older, unrelated question. In the DB, a question asked at
  14:23 was filled with the plan from 18:43, and the recent turns stayed unanswered, so PR bodies lacked their answers.
  `recordQuestion` began returning the row id, and `answerSpecific(id)` filled exactly that row.
- **2026-05-22 (`cff1f7d3`): every row carried the same text.** `workflow.claude_md` held the deployment's whole
  `CLAUDE.md` on every turn, the same text for every turn on one version. It moved to `claude_md_blob` (hash PK,
  content), with `workflow.claude_md_hash` as a foreign key.
  - Measured in dev: **116 workflow rows → 6 distinct blobs, 95% dedup.** A new turn on the same project and version
    reused its blob.
  - The old column was left for a later migration to drop.
- **2026-06-04 (`3182c2fc`): effort per session.** `/effort` set claude's reasoning effort (low to max, plus ultra)
  for the current session until it ended. Each session opened at `high`. The commit gives no reason for the default;
  it was confirmed as a decision (2026-10-01, #608).

## 2. Decision

What holds now:

1. **One turn, one row, two writes.**
   - `recordQuestion` returns the existing row for a known message name, and otherwise inserts a row with no answer
     time. The UNIQUE constraint on `user_chat_message_name` backs the lookup.
   - A conversation turn is answered by `answerTurn(session, text, tools, upTo)`. It fills every row of that session
     that is still open and was asked before the answer. Since ADR qp0154 a message sent during a turn joins it, so one
     answer can answer several questions.
   - `answerLatest` is left only for `/stop`, which closes the open row with "⏹ 사용자 중단".
2. **A snapshot is content-addressed and append-only.**
   - `recordQuestion` reads the `CLAUDE.md` of the session's deploy tree. If there is one, it upserts the blob
     (`INSERT … ON CONFLICT DO NOTHING`, then re-read) and stores the hash.
   - `ClaudeMdBlobRepository` has `findByHash`, `insertIfAbsent` and `upsertAndGet`, and nothing else. In Java it
     extended Spring's marker `Repository` rather than `JpaRepository`, so delete methods did not compile. The port
     keeps that by not extending the shared base repository.
3. **A preference sits where its lifetime is.**
   - `chat_session.effort_level` is set to `high` when a session opens and goes into the turn's environment as
     `QPLAY_EFFORT`.
   - `user_context.stream_tool_use` is read per person, falling back to `qplay.stream-tool-use`. The fallback is
     `true` in `server/resources/application.yml`, and the property's own default is `false`.

## 3. Alternatives

- **One row per message** (before 2026-04-24). A turn's question, answer and tools sit in different rows, and an
  in-flight question cannot be told from one that was never answered.
- **Fill the oldest unanswered row** (`answerLatest` as the rule, 2026-04-24 to 2026-04-28). It is correct only while
  answers come back in the order questions went out. Overlapping asynchronous work broke that (14:23 got 18:43's plan).
- **The full CLAUDE.md text in every row** (2026-04-24 to 2026-05-22). It is simple, and 95% of it was duplicate.
- **A blob store that allows deletion.** A deleted blob breaks the foreign key of every turn that names it, or with a
  cascade erases what those turns were answered under. Leaving no delete method makes that impossible rather than
  merely unused.
- **Both preferences in one place.** No such placement is recorded as considered. The spec's reason for the split was
  lifetime: effort is the strength of one session's work and ends with it, while progress display is a person's taste
  and has to survive a restart or a re-login.

## 4. Consequences

- **New snapshots stopped when conversations stopped carrying a target.** From then a conversation session had no
  project or version (spec I1a), so there was no deploy tree to read, and `claude_md_hash` was left null.
  The store kept what earlier turns wrote, and the app stopped reading it back when 발화 이력 was removed (ADR
  [qp0176](qp0176-agent-traces-are-not-an-app-screen.md)).
- **Neither preference could be changed by a person after `/config` went.** `/config`, which had absorbed `/stream`
  and `/effort`, was removed on 2026-09-17. Its handlers left
  the code on 2026-09-28 (`afce8c93`). From then every session ran at `high`, and `stream_tool_use` kept whatever a
  person had last set, or the global default.
