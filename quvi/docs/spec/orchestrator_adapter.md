# Orchestrator adapter — Business Intent

> ID prefix: AGH
> Related: the orchestrator adapter interface quring-agent hosts (one adapter per orchestrator) · `claude_agent_harness` (the Claude adapter) · the codex adapter · `conversation_model` · `console_chat` · `quvi_link` · `sandbox` (the wall)

## 1. Purpose / Why

quring-agent runs each conversation on an orchestrator through that orchestrator's adapter. Orchestrators differ in how they approve, ask and grant permissions, and matching that per adapter would split write confirmation, audit and the person's tokens as many ways as there are orchestrators; so every orchestrator meets quring's tools only through quring-agent's relay — a fixed address and the turn's one-off token — and the person's tokens never enter it. A deployment stands up to three orchestrators at once and each conversation runs on one of them: the self-run loop with a registered model, or Claude Code or Codex with their own tools inside the conversation's sandbox plus the few tools only quring has. An orchestrator that cannot join a running turn, hold a question until the person answers and interrupt a turn cannot be an adapter; the orchestrator keeps its own session record and quring-agent keeps only its id. Whatever an orchestrator is asked to do, how it is invoked and controlled shares one set of traps, all learned by measurement, so reinventing them per adapter fixes one place while another falls into an old trap: this domain owns that shared contract and why it has to be that way, and what one orchestrator needs on top of it is its adapter's.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| say | Send the person's words to the orchestrator session; it starts or joins a turn. |
| start | Begin a turn on a request when none is running. |
| join | Put a `say` into the running turn at its next tool boundary. |
| withdraw | Take back words sent into the running turn that the orchestrator has not taken (AGH-C5e). |
| answer | Release a waiting question with the person's answers; the same run goes on. An open question is answered by the message its card sends, or by the agent writing the answer on it (AGH-I47). |
| interrupt | Stop the running turn; the session stays. |
| reopen | Close the session and resume it, between turns. |
| close | End the session. |
| release | Let go of a turn's observer without stopping the turn (AGH-C5c). |
| attach | Take a live orchestrator session where it was left with a new channel (AGH-C10). |
| show | Put one line into the conversation where the person reads the turn; it stays in the conversation's record and is shown again when the conversation is read back. |
| fail | End the turn as failed; the session stays. |
| choose | Set the model and the effort a conversation's turns run with, as its own (AGH-C15). |
| pick | Set which orchestrator a conversation session runs on, when it opens or between its turns (AGH-C16). |
| hand over | Give an orchestrator the conversation so far, from quring's own record, before the person's words (AGH-I39). |
| refuse | Answer a request with a sentence for the person saying why it is not run, and run nothing. |

### Other terms

- **orchestrator**: what runs a conversation session's turns — `native` (the self-run loop), `claude` (Claude Code) or `codex` (Codex).
- **own tools**: the tools an orchestrator brings itself — shell, file reading and editing, search, sub-agents, plan keeping, images. `native` has none of that kind; its tools are quring's.
- **quring-only tool**: a tool no orchestrator brings, which quring offers through the relay — App, canvas, audit log reading, settings and people reading and editing (`ReadSettings`/`EditSettings`, `ReadPeople`/`EditPeople`, `ReadMarket`/`EditMarket`, `ReadApps`/`EditApps`), a question card answered for the person (`AnswerCard`, AGH-I47), report move, context edit, trigger and operation tools (GetAgentLog, ListAgentWorkflows, GetAgentWorkflowTrace and GetAgentStatus, which read quring itself — OBS-I13) — and the tools of the attached MCP servers.
- **available orchestrator**: an orchestrator the deployment can stand now (AGH-C17); the capabilities list them.
- **orchestrator session**: the one live session of an orchestrator for a conversation session, held through that orchestrator's adapter inside the conversation's sandbox.
- **turn segment**: one request to the orchestrator session and the events that answer it, ending at the turn's end or at a question.
- **orchestrator session id**: the orchestrator's own id for a session's record (a transcript, a thread), opaque to quring-agent, which keeps it; a session opened with it resumes, one opened without it starts new.
- **credential**: what a session's orchestrator runs on — an account's login or a key — handed out by the account pool.
- **lease**: one credential held by one conversation until it gives it back; only the adapter that runs on it reads what it is.
- **sidecar**: the process that holds an orchestrator session for its adapter and speaks the wire; it lives apart from the agent so the session outlives it.
- **channel**: the lines the adapter and its sidecar exchange — requests on the sidecar's standard input, answers and events on its standard output.
- **app-server**: the server process an orchestrator offers on its own standard input and output (JSON-RPC, one message per line), which an adapter talks to without a sidecar.
- **wire**: the contents of the channel, as the example files the adapter's tests and the sidecar's tests both read define them.
- **effort**: the reasoning intensity a session runs at.
- **self-run loop**: the orchestrator quring-agent runs itself (`nativeloop`), calling the model directly instead of through an orchestrator's process.
- **credentials entry**: what a System Admin registers for a provider on the LLM screen, sealed in the database (LLM-I25) and shaped as LLM-I9 and LLM-I19 say: a key or a per-request authentication, and the operator's `headers` and `body`.
- **failure line**: the line a turn shows when a call it depends on fails — the side (the LLM, or an MCP Server), the subject (the provider's name, or the MCP Server's host), the reason, and the HTTP status when there was one. Reasons: authentication, rate limit, timeout, context overflow, connection, provider error, other.
- **`limit` event**: how an adapter reports that a run hit an orchestrator outage — overload, rate, quota or expired authentication — with its kind, whether a retry is possible and, when known, when it resets.

## 3. Invariants

#### AGH-I1 · The person's words never go on argv
- **Applies to**: every adapter that starts an orchestrator process (a sidecar, an app-server)
- **Rule**: the query, the prompt and the context reach the orchestrator always on its input stream and never on argv; only the system prompt is an argument, bounded by the app prompts' length (PMT-I4).
- **Why**: input starting with `-` was parsed as an option, and history and logs grew past the single-argument limit (128KB, `execve E2BIG`) — both measured; data of unbounded length must avoid the argument path (ADR y689xb).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I10 · Effort is kept per session and stated by quring-agent
- **Applies to**: a session's effort
- **Rule**: effort is kept per session, and quring-agent states it to the orchestrator.
- **Why**: the effort decision is quring-agent's.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I11 · A question waits in the live session for the answer
- **Applies to**: the orchestrator's question to the person
- **Rule**: the question waits in the live session until the person answers. Two questions stay open without a turn that waits: one the orchestrator asks without waiting (Codex's asynchronous one), and one whose person said something else while it waited (AGH-I26). The turn goes on, the conversation is not shown as waiting on the person, and the question stays open after the turn has ended until the person who started that turn answers it. Words that person says never close it, except by the answer the agent writes on it (AGH-I47).
- **See**: CCH-I42 · AGH-I19 · AGH-C5 · AGH-I26 · AGH-I47
- **Why**: with several cards open, words about something else were taken as the answer of every one of them, and the work went on from choices nobody made. Held until its card is answered, a question would keep the person from being heard at all (ADR n7c4wq).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I16 · An outage is never judged from the exit alone
- **Applies to**: every orchestrator run
- **Rule**: an orchestrator outage is never judged from the exception or the exit code alone. The adapter emits a `limit` event carrying the detected kind whether or not a notice was sent, and the caller uses it to decide whether a retry is possible.
- **Why**: claude reports a 529 overload or a subscription quota as a normal exit plus response text, which exception handling misses and which fails silently as "an empty response" (measured 2026-07-30: five or more 529s and two quota hits, none notified). A detector per call site would duplicate the false-positive discrimination (prose vs quotation), so it is kept in one place (ADR tas61n).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I17 · The model comes from the app's records, restated on resume
- **Applies to**: the model of every orchestrator session
- **Rule**: the model choice is never left to the orchestrator's own configuration; its one source is the app's own records, with no setting on the machine the orchestrator runs on. A conversation session an admin gave a model of its own runs with that one, from its next turn. The model is stated on a resume as well.
- **See**: CNM-I17b
- **Why**: with no model stated, the running account's own settings decide it, accounts differ, and a change of the account's model quietly moves the whole quring; a resume with no model named restores the transcript's last model, so a session once on a named model stays on it whatever the record says (measured 2026-10-08). The decision must be in the app's code or records to be traceable (ADR 7sfp0w).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I19 · Identity never rides in arguments; the speaker is pinned at start
- **Applies to**: what enters the orchestrator's sandbox
- **Rule**: the speaker's identity (email, display name, GitHub login), the session id, the effort and the token never enter the sandbox as arguments. MCP servers registered in the orchestrator's own configuration are not used — the session is strict. The session's control channel is inside the sandbox under the model's own account, so nothing can be done through it beyond what the model already holds; the speaker is pinned when the session starts and a later request cannot change it. The internal quvi's credential enters the sandbox only as the turn token, and the relay outside the sandbox attaches the identity.
- **See**: QLK-I15 · QLK-I17
- **Why**: an identity in the arguments lets the model pick someone else's name, and a write token inside the sandbox turns whatever the prompt asks for into a push or a comment (ADR qp0028).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I20 · Events are consumed as they arrive, nothing to disk
- **Applies to**: an orchestrator's event stream
- **Rule**: every caller reads the orchestrator's events as they arrive, and nothing is written to disk on the way. An MCP tool's result is read on the way and never kept with the call.
- **Why**: a result file with one fixed alias made concurrent calls overwrite each other's answer and left files piling up; reading the stream gives each call its own (ADR j12tsp).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I21a · A turn stopped on a limit continues on another credential
- **Applies to**: a conversation stopped by a credential's limit, or whose running turn the move off a full account stopped (AGH-I34)
- **Rule**: a conversation whose turn ended on a credential's limit, or whose running turn the move off a full account stopped, is continued on its own a minute later on another lease — every conversation, whether a person or a trigger opened it. quring-agent sends fixed words into it as its owner's words: the thread shows them as the app's row, they are recorded as a question, and the turn runs as that person, as a typed message's would. The new turn keeps the stopped turn's trigger, what opened it and the default chat its result goes to. The words are not the person's own: they raise no read mark (CVL-I1). Only an outage the adapter reports as a limit (the rate and quota kinds, AGH-I16) counts as a limit; an overload, a sign-in failure or another API error is not continued. Nothing is sent when anything was said in the conversation after the stop, when a turn runs or a question waits there, or when the conversation has ended or been deleted. While background work runs there, or no other lease can be taken, it waits, looking again every five minutes or sooner when a limit ends; a conversation already moved to an account that can be handed out does not wait for another. One that is refused keeps its stop and is tried again. There is no count. The stop is kept on the session, so a continuation outlives a deploy. Only the active app instance sends, and one stop is continued once. A stop older than seven days is given up.
- **See**: AGH-C11 · AGH-A8 · AGH-I34 · CVL-I1
- **Why**: a triggered nightly review stopped on a weekly limit and sat for seven hours until its person typed "go on", while other accounts had room. The minute, the reach to every conversation and the absence of a cap are the CTO's choice; the five minutes and the seven days are arbitrary (ADR w4tyal).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/LimitContinuation.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I21b · A turn a restart cut off continues on its own
- **Applies to**: a conversation whose last turn ended because the quring-agent process that ran it was gone — whichever orchestrator ran it, whether a person, a trigger or the default chat opened it, rooms and conversations of several people included
- **Rule**: once the cut is recorded, quring-agent opens one more turn in the same conversation with fixed words, as the person whose turn was cut off, with that person's standing at that moment and no other's. The words say that the server restarted, that a write may already have been done and the current state is to be checked before anything is repeated, and that a card or question that was waiting is gone and was not approved. The new turn keeps the cut turn's trigger and the default chat its result goes to; that default chat is told the new turn's result, not the cut. Until the new turn stands, a trigger does not open its next turn there, and a default chat that is itself to be continued is told nothing.
- **Not continued**: a turn a person stopped, even when the process was gone before the stop was recorded as done; a conversation where a turn stood or that person spoke after the cut; a deleted conversation, one no list shows, one closed to agents; a person who may no longer run a turn there; a conversation whose continued turns were cut off five times in a row; a cut recorded more than 30 minutes ago. The default chat then hears of the cut as before.
- **Pace**: five turns a minute at most, the earliest cut first; one that is refused is looked at again the next minute.
- **See**: AGH-I21a · SBS-I8 · SBS-I10
- **Why**: a deployment cut every running turn, and only those the default chat had opened told anyone; the rest sat until their person typed "go on". Waiting for turns to end before a deployment was not taken: a turn has no length limit. Five in a row, five a minute and 30 minutes are arbitrary (ADR k7r2vd).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RestartContinuation.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionReports.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/TriggerTurns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringWorkflowRepository.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I22 · A sidecar is started on a list of names, not on the starter's environment
- **Applies to**: the environment, the arguments and the log of a sidecar, and of the orchestrator it runs
- **Rule**: a sidecar's environment is the lease, the variables the settings name for running and reaching the provider, and its own addresses — nothing else of the starter's. The person's quvi-data token and every LLM key the agent holds are on no list, and the orchestrator the sidecar runs gets a list of names as well: the names it needs to run, and those the agent lists as given to the container for its shell, and those the container's image lists as its own commands' (SBX-I15), never one that names a provider or an account. Every process between the container and the orchestrator hands on those lists with the names, so what the shell was given arrives whole. The relay's turn token is a field of one request: it is put on the session as the relay's header and appears in no argument, no environment value and no log line.
- **See**: AGH-I19 · QLK-I15
- **Why**: a key in the environment is reachable by anything the model runs, and a list of allowed names stays closed when a new variable appears where a list of forbidden ones opens.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I30 · An orchestrator that brings tools of its own uses them only inside the conversation's wall
- **Applies to**: a session whose orchestrator is `claude` or `codex`
- **If all**:
  - the deployment's sandbox tier is `container` or `pod`
  - the session's channel runs inside the conversation's container (SBX-C2)
- **Then**: start the session with the orchestrator's own tools on — shell, file edits, search, sub-agents, plan keeping and images — and works in the conversation's volume, which is writable throughout (SBX-I3), and the files it makes reach the person only through `outputs/` (SBX-I4, SBX-I12), those a turn made or changed recorded in that turn as its result files, as the self-run loop's are (SBX-I8); its account's login state is carried in and out as a tar and never as a host path (SBX-I12). What it runs cannot reach the host, the person's tokens or any network the wall does not give — the relay, its model provider and what the conversation's container is given beside them, nothing more (SBX-I14). Off are its own tools that reach past the wall through the account it runs on — scheduling work there, saving or sending to it, notifying its owner — a mode that only an approval ends, and Claude Code's own scheduling (AGH-I31). An own tool whose work the deployment or a Group turned off is off with it: its web search and page reading while `SearchWeb` is not offered (WS-I7), its shell with `Bash`, its sub-agents with `delegate`. Its own reading of images is off while image attachment is closed to the person of the turn (SBX-I9). An own tool cannot ask the person before a call, so what a Group asks first (PID-I31) is off in the same way. What is off is judged at every turn for the person of that turn, and a change takes hold at the start of the next turn on the same record. Nothing the orchestrator's own approvals would ask of the host is asked: the wall is the permission list. A call the orchestrator still wants approved with its approvals off, such as the removal of its working directory or a parent of it, is refused: the model is told the orchestrator's reason, or that none came, and that nothing of the call ran, and the agent's log gets the tool and the kind of the reason, never the command. A write through a quring tool is confirmed only by the relay's confirmation (AGH-I26), never by an MCP elicitation put to the orchestrator, which an orchestrator whose approvals are off accepts by itself. A call to the relay is ended by the relay, never by the orchestrator's own time limit: the limit it is given is the longest a turn's token lives, which is longer than a confirmation stands.
- **Otherwise**: the orchestrator is not run: it is not an available orchestrator (AGH-C17) and a request that names it is refused saying that it needs the container sandbox.
- **See**: AGH-I19 · AGH-I31 · SBX-I3 · SBX-I4 · SBX-I12 · SBX-I14 · SBX-C2
- **Why**: measured on a real app-server with approvals never asked and an outer sandbox only declared, the orchestrator ran its shell on the host without asking and accepted an MCP elicitation without asking the client — a gate placed in the orchestrator is no gate, so where there is no wall the orchestrator has nothing of its own to use. Where there is a wall, switching the orchestrator's tools off only made it a model imitating quring's tools and spent what it does best. The account is lent to the conversation and shared with others, so what a tool does there passes neither the confirmation nor the audit; and with approvals off nobody ends a plan mode, so every write after entering one was refused. A model refused without a reason blamed a harmless part of the same command (#12787). A person chooses the orchestrator, so a tool turned off in only one of them would be a restriction anyone escapes by choosing another. Orchestrators give up on a tool call after one to five minutes by default, and a person may take thirty to answer a confirmation: the write approved after that was done while the model was told it had failed, and could be asked for again.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudeAdapter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/codex/CodexAdapter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/OrchestratorBridge.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I31 · The relay offers an orchestrator that brings tools of its own only what it does not bring
- **Applies to**: the tool list the relay gives a session whose orchestrator is `claude` or `codex`
- **Rule**: the list carries the quring-only tools and the tools of the attached MCP servers, and none whose work an own tool of the orchestrator already does — shell, file reading and writing of text, search, sub-agents, plan keeping. Where the orchestrator keeps a plan only when told to, as Claude Code does on its newer models, it is told to. What only quring does with files stays: the formats and templates the orchestrator cannot write, the Data Endpoint rows put into a page, and a result table saved as a file. Before such a tool runs, what the orchestrator wrote in its container is brought into the workspace, and what the tool wrote is sent back (SBX-I12). A tool named in a call but not in the list is refused as not offered. The self-run loop is offered the same tools without that subtraction, since it brings none. A tool the Groups that apply turn off (PID-I31) is in neither list. Some work changes sides. Search: where the deployment's search is a tool of an attached server, the list carries `SearchWeb` and not that tool, and the orchestrator's own search is off (AGH-I30). Opening a web address changes sides in a conversation that has read a PC file, or whose turn can read one (PCF-I14). Where a Group asks first before `SearchWeb` or `FetchWeb`, that work changes sides too, and the relay's tool asks. Scheduling is the last: Claude Code's own timed prompts and wake-ups, with its `/loop` that is built on them, are off, a time to go on at is `WaitFor`'s (SWT-I1) and work that repeats is a Conversation Trigger's. Its watch on a running command stays, since what it watches ends with the same process.
- **Also**: the tools a conversation was opened with, when it was narrowed to some, narrow this list and not the orchestrator's own tools, which are not among the names to choose from.
- **See**: AGH-I30 · AGH-I27 · AGH-A6 · PID-I31 · WS-I7 · SWT-I1 · PCF-I14
- **Why**: two tools doing one job make the model choose between them by their wording, and the same file could be written by two paths with different limits (SBX-I4); the orchestrator's own tool is the one it was trained on. A deployment that names a search service means searches to go there and nowhere else, which the orchestrator's own search would not. Claude Code's schedules ring only while its process runs and a single time that passes while it does not is never made up for, so a deploy or a rest of the sandbox loses the promise without a word; nor do they show in the list of conversations or to the default chat (ADR h8dnnq).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RelayTools.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I47 · Every card has a number, and an agent answers one only when the person plainly named it
- **Applies to**: a question or a write confirmation that stands before a person; `AnswerCard`, in every conversation, whichever orchestrator runs the turn
- **Evaluation**: first matching row, top to bottom — what the agent does with words the person said while a card is open

| # | Condition | answer |
|---|---|---|
| 1 | the card is a write confirmation, or a question another person's agent asks (ASK-I10) | no; only the person presses it |
| 2 | the words plainly name one question card, by its number or its subject, and its answer | yes; the agent writes that answer on it |
| 3 | it is unclear which card is meant, or whether one is | no; the agent asks once which they mean |
| 4 | otherwise | no; the words are answered as new words |

- **Also**:
  - no two cards that stand before one person at the same time share a number, whichever conversation they came up in. The number is fixed when the card first stands and shown wherever the card is, and one that ended lately is not given out again for an hour. A question of another person's agent has a number of its own kind;
  - `AnswerCard` reaches the open questions of its own conversation alone, asks for no confirmation, and refuses a number that is not among them, a write confirmation's included. The card says that the agent wrote the answer. No turn opens for it: the turn that wrote it goes on. A card of handed-over work is answered by SBS-I8;
  - the open questions of a conversation, with their numbers, stand ahead of the words that open a turn, for the model only;
  - an answer the person gave on the card in the same moment wins, and nothing is written.
- **See**: AGH-I11 · AGH-I26 · SBS-I8 · SBS-C7 · QRG-I4
- **Why**: code cannot tell an answer said in passing from words about something else, and the agent can, as long as leaving the card alone costs nothing. A number is the one name that is short to say and the same in every place the card stands. A number given out again at once would let words about the card just answered reach another (ADR n7c4wq).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/AnswerCardTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/AnswerCardTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/DefaultChatTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbWorkflowLog.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I32 · Each orchestrator's credentials are counted on their own
- **Applies to**: the credentials a deployment holds for its orchestrators — Claude accounts, Codex accounts, a registered model
- **Rule**: a pool belongs to one orchestrator and is never lent to another. Limits, the move to another account on a limit (AGH-I21a) and the outage alert happen inside that pool. A pool with no usable credential stops the sessions of its own orchestrator and no other; it also removes that orchestrator from the available list (AGH-C17).
- **See**: AGH-I21a · AGH-C17
- **Why**: a session on one orchestrator that ran out of accounts must not stop a session on another that still has them.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I24 · The self-run loop reaches its model by quvi-data's provider rules, keyed from the model's registration at every call
- **Applies to**: every model call of the self-run loop — the turn's calls, a sub-agent's, and the compaction summary
- **Rule**: the call follows quvi-data's provider rules (`llm_provider`) as they are, not a second set, and goes to the model its conversation answers with (LLM-I24). Its authentication, headers and body adjustment come from the registered provider's credentials (LLM-I25), read at every call: a changed registration is used from the next call with no restart (LLM-I26). When the provider has no credentials and needs them, the call is not sent and fails as an authentication failure. Every call of one conversation carries that conversation's cache routing key (LLM-I21). What the deployment does not state is quvi-data's default — temperature 0.1 and 32768 output tokens — and no request asks the model for more output than the window leaves after its input; where the window is not larger than the output limit, the input a turn may carry is half the window. A conversation read back from its record sends the model what it sent before the record was read: the provider's own content of an earlier turn — a gpt turn's output items, a gemini turn's content — is kept in the record and handed back.
- **See**: LLM-I9 · LLM-I19 · LLM-I21 · LLM-I24 · LLM-I25 · LLM-I26 · AGH-I25
- **Why**: the loop's provider code started as a copy of quvi-data's and drifted from it within days, losing the gateway's credentials entry, gemini and vertex; a turn read back without its provider content is no longer the turn the provider sent (the cache falls off at that turn, and gemini loses its thought signature); a single key setting cannot carry a gateway's own headers, and an LLM gateway in front of several model servers pins a conversation to one server only by the header that carries the routing key. A model's own window is the only ceiling on its output that every provider reports, so the cut follows it; a provider with a lower output ceiling than its window is held by the deployment's stated limit. A key rotated on the screen has to take effect without restarting every running conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I25 · A failure inside a turn is one line saying which side failed and why
- **Applies to**: a turn of the self-run loop in which the model call or an MCP Server's tool list fails
- **Evaluation**: first matching row, top to bottom

| # | Condition | show | fail |
|---|---|---|---|
| 1 | the model call fails after its retries, and compaction cannot recover a context overflow | an error failure line: LLM, the provider's name, the reason | yes |
| 2 | an MCP Server does not give its tool list | a warning failure line: MCP Server, its host, the reason | no — the turn goes on without that server's tools, or with the list it gave last in the session |
| 3 | otherwise | nothing | no |

- **Also**:
  - the reason is read from the failure's class and HTTP status, as quvi-data's own failure notices read it, never from the words of the reply.
  - the line carries no key, no token and no part of the other side's reply; the turn's failure message is the same line.
  - the screen says the line from its side, reason and subject in the person's language.
- **See**: AGH-I24 · AGH-A11
- **Why**: a person saw only "401" and could not tell whether the model or the attached MCP Server refused, or why; the reply of a provider that refuses a key often repeats the key, so it cannot be shown. A line that is not kept is gone when the conversation is opened again, so it stays in the record.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I26 · Every orchestrator asks through quvi's question card
- **Applies to**: a question an orchestrator puts to the person — the self-run loop's, Claude's and Codex's
- **Rule**: the self-run loop asks with quvi-data's `AskUserQuestion`: the same name, arguments, limits (1 to 4 questions, a header of 1 to 12 characters, 2 to 4 options or none, `multiSelect` only with options), refusal reasons and description; a refused call asks nothing. Every orchestrator's question reaches the conversation as one question node carrying its questions in that shape and their text for whoever cannot draw them, and the screen draws it as web_quvi's question card. An option of Claude's question may carry a `preview`, text to read before picking (a draft in full): the card shows it under that option from the start, as plain text with its line breaks as written, scrolling inside its own box when long; reading it — scrolling, selecting — picks nothing, and an option without one looks as before. The answer is one text as quvi's card writes it — a question's picked labels and written words joined by ", ", one `header: answer` line per question when there are several — sent with each question's own answer in order. The self-run loop gives the model that text as the call's result; Claude and Codex give each question its own answer. Only the person who started the turn answers. Once answered, the question's text and the answer it gave stay in the conversation, as SBS-C15 says. A message that person sends while a question waits, typed or dictated in the message box, is new words and answers no card: the call ends as not answered yet, every waiting question stays open, and the turn takes the words in and answers them. The model is told the same thing by every orchestrator: the card is open, its answer will come as a message, it chooses nothing for the person and does not ask the same again. The answer to an open question (AGH-I11) is that person's next message: it joins the running turn or opens the next one, once however often it is sent, stands in the conversation as their message, and names the question it answers by its text. When it could not be sent, the question is open again.
- **Also**: two requests of Codex differ. An MCP elicitation goes on waiting for its buttons, as a write confirmation does. A request marked secret is closed without an answer, since an answer that comes later would stand in the record.
- **See**: AGH-I11 · AGH-C5 · AGH-I47
- **Why**: quring carries quvi's conversation over rather than redesigning it, and options typed as prose were read and retyped. A preview dropped on the way is worse than none: the agent takes the draft as read, while the person approves a sending they never saw. It shows before the pick because a single pick is sent at once. The self-run loop has no `preview`, its arguments being quvi-data's. A question waits in the same turn here (AGH-I11), so the answer is the call's result instead of the next message, and the card keeps it where quvi shows it as the person's message.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sidecar/claude/src/session.ts` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/Answer.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/codex/CodexSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/WorkflowControl.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I27 · The self-run loop assembles a turn's prompt from fixed parts, and what its conversation runs with reaches the turn
- **Applies to**: every turn of the self-run loop
- **Rule**: the turn's prompt is, in order, today's date, the working and answering rules, how a request made by voice is answered (QAP-C24), then the custom context (the memory, then the list of skills by name and the condition each applies under, a body loaded only when the model asks for it), and before the message that opened the turn the work plan carried from earlier turns, then the files the person uploaded. What the conversation runs with reaches every model call of the turn: the model and effort it chose (AGH-C15) ride on the deployment's provider, and a tool the Groups that apply turn off (PID-I31) is not offered and not run when called anyway, wherever the tool comes from.
- **Also**:
  - today's date is counted in the speaker's chosen time zone, and in quvi-data's product zone when they chose none.
  - when a person typed the message, the agent says in one sentence what it is about to do before its first tool call. It leaves this out when it answers without a tool, and in every other turn: one asked by voice, one a trigger started, news of other work. An orchestrator with tools of its own is told the same (AGH-I37).
  - what a server's tools need — how to write numbers, when to offer a VOC — comes from that server's `instructions` and skills (AGH-I40), never from rules this agent keeps for a server it knows by name. Only the rule for placing a card in the answer rides here, and only when a tool that draws its result as a card is attached. A Product skill — this agent's own procedure for its own tools (the Canvas) — is listed only when every tool its body calls is attached too — a body that sends the model to a tool the turn does not have is worse than no skill.
  - how many subagents run at once and how deep they go are the deployment's settings, the same for every conversation.
  - the work plan and the uploaded files are put before the message for the model only; the conversation's record keeps what the person wrote, and a plan changed within a turn leaves that turn's prompt as it was until a compaction folds the message that opened the turn. From then on the turn shows the plan as it stood at the fold, written by code beside the summary and not by the model that summarizes; a reopened session reads its plan from there when the call that set it was folded. The model never sees two plans of different age before its work.
  - a compaction keeps the words of the person that it folds verbatim after the summary, whether it folds between turns or within one, up to a tenth of the token count that starts a compaction, counted in characters; past that the oldest words are left to the summary. A single message larger than that limit is left to the summary by a fold between turns; a fold within a turn keeps the latest message whatever its size, since it may be the instruction being worked on. Folding again keeps the same words.
  - `Skill`, `AskUserQuestion` and this agent's tools it does not group (`delegate` among them) carry their definition; the shell, file, plan, Canvas and web search tools stand by name in the system prompt, grouped, and every tool of an attached MCP server stands by name under that server's name, the group's "when" being the first sentence of that server's `instructions`. The model expands them with `LoadTools`. `LoadTools` is offered only while something is deferred. A tool is expanded while a successful `LoadTools` result is in the conversation the loop reads, or while the summary a compaction left names it, so a reopened session and a retracted turn need no state of their own. That summary names the expanded tools the conversation had called, not those it only expanded. A subagent is loaded by the same rule over its own tools, except that the tools its parent names for it carry their definition.
- **See**: AGH-C15 · PID-I31 · AGH-I17 · AGH-I24 · PL-I11
- **Why**: this assembly is the one whose answers have been measured; a loop that drops its date, its skills or its rules answers "this month" with nothing to stand on and never reaches the product's procedures. Where quring differs — a data server that may be absent, people choosing their own time zone and model — only those parts differ (quvi#10623). A person who waits sees what was understood and can stop a wrong turn early; read aloud the sentence is noise, and in a turn of news it would break an answer that has to be `NO_REPLY` alone (SBS-C10). A tool quvi-data does not name stays loaded because nothing has measured that the model rarely needs it, and a wrong guess to defer costs a `LoadTools` round trip in every conversation; a compaction that dropped the tools in use cost the same round trip, after a refused call, at every fold, and one that put back the plan the turn opened with told the model that finished steps were still to do; a subagent's named tools stay loaded because the parent has just chosen them for the work.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/TurnSetup.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I40 · The agent treats every MCP server's tools alike, by what the server declares
- **Applies to**: every tool of an attached MCP server — in the self-run loop, the relay and the conversation's screens
- **Rule**: no behaviour depends on a tool's or a server's name. What differs comes only from what the server declares in
  MCP's standard places, read the same way for any server:

  - `_meta.ui.visibility` without `model`: the tool is not offered to a model; a screen may call it only when the list
    holds `app`.
  - `annotations.readOnlyHint` not true: a call from a screen is a write and goes through the person's confirmation.
  - `_meta.ui.resourceUri`: the result's structured `text` is a card the answer points at.
  - an `outputSchema` returning `workflowId`, `index`, `columns`, `rows`, `hasMore` with inputs `workflowId`, `index`:
    result tables are read page by page with it — for files and placements, and for a table the person expands.
  - an `outputSchema` returning `endpointId`, `columns`, `rows` with an input `endpointId` (and a list returning
    `endpoints`): those rows are embedded into a page, an endpoint the list marks as writing refused.
  - a string argument with `contentMediaType: application/sql`: that argument of a call shows on the screen as SQL.
  - `_meta["com.daquv.quring/under-server-name"]` true: the tool stands as `<server>__<name>` wherever a tool is named
    (AGH-I29). A server declares it when the same tools are offered at several places and which place is meant decides what
    is changed, as another quring's own tools are.
  - `_meta["com.daquv.quring/preview"]`, naming a boolean `argument` and the `fields` of the answer to show: with that argument
    false the call changes nothing and sends nothing on, and answers what would go out. Where quring asks before a call of the tool (PID-I31,
    PCF-I14), it asks for the call that runs and not for the preview. Only an argument left out or plainly `false` is a preview,
    and quring sends it as `false`; any other value is a run. Before it asks, quring has the server preview the very call and
    puts those fields on the card, ahead of the arguments; when the answer holds none of them, the person is not asked, nothing
    runs, and the server's answer is the call's result. A declaration without such an argument or without fields counts for nothing.
    It changes nothing about which tools ask.
  - an `image` block in a result's `content`: the image is shown to the model (SBX-I9).
  - a result with `workflowId` and `sqls[]`, or a page: its result tables' coordinates and heads are kept for the screen.
  - `prompts` without arguments: their titles are the empty conversation's first questions.
  - `instructions` and skills: they load into the turn (AGH-I27).
- **Also**: a long question a server answers in steps is waited on by the model calling the server's own tools, as any
  client does; the agent neither polls nor withdraws it, nor fixes its arguments. A result asking the person to act
  elsewhere is a result the model reads.
  - one address is known: a server at a data door (`…/mcp/data`) is told that quring can ask by link, and its secret card
    (MSF-C9) stands in the chat as a confirmation that opens quring's own page of that card. The person decides there; approving in the
    chat says "I decided", and the server's answer says how it ended. The page's address names the server that
    raised the card, and what is pressed there goes to that server only. The link's own address is never opened or shown, and no other
    server, nor a data door reached through a person's PC, is told that quring can ask by link (ADR k7v2sd).
- **See**: AGH-I27 · AGH-I29 · MSF-DC4 · MSF-DC5 · MSF-IC5
- **Why**: quvi-data is one of the servers a person attaches, and another agent attached to it must behave the same; an
  agent that knows one server's tool names behaves differently from every other client of that server, and cannot treat
  a second server as well as the first.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-I42 · A call that names an argument the tool does not have does nothing and says so
- **Applies to**: a call of one of quring's own tools, from the self-run loop, a sub-agent or an orchestrator over the relay
- **Rule**:
  - a call with an argument the tool's schema does not list is refused before the tool runs. The refusal names the argument, lists the ones the tool has and carries the tool's definition as it is now, and tells the model to call again by it, or to say so when it cannot do all that was meant
  - a field inside an argument is held the same only where the schema closes that object (`additionalProperties: false`), as WriteFile's does. A field given as null is as if left out
  - a tool of an attached MCP Server is that server's to judge, and the question card takes what the same-named tool of other orchestrators has; both get the call as it came
- **See**: AGH-I26 · AGH-I31 · AGH-I40
- **Why**: a tool that drops what it does not know does the rest and answers success. A conversation that began before a deploy asked WriteFile to put rows in and fill them; the older version ignored the first and wrote over the rows that stood there (2026-12-27). A name spelled wrong does the same. An orchestrator can hold an old definition long after the deploy (AGH-C5), so the refusal itself has to say what the new one is.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/DeclaredArguments.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/Toolbox.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RelayTools.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I37 · An orchestrator that brings tools of its own is told quring's working rules and custom context in its instructions slot
- **Applies to**: the turns of a session whose orchestrator is `claude` or `codex`
- **Rule**: the orchestrator is given them whole in its own instructions slot — Claude Code as text appended to its system prompt, Codex as the developer instructions of its thread — and never as the instructions of the relay's server, in the order of AGH-I27: today's date in the speaker's zone, the few working and answering rules that are quring's and not the orchestrator's (facts from tool results, a sentence before the first tool call of a typed request, files for the person under `outputs/`, its own notes in their folder there (SBX-I28), Markdown with `chart` and `mermaid` blocks), the screen language, the files the person uploaded, how a request made by voice is answered (QAP-C24), the instructions of the attached servers, the conversation's remote servers in its maker's turn (RD-C2), then the Memory and the list of Skills — organization, Groups that apply, the person, the market — each Skill by name and the condition it applies under, its body given only through the `Skill` tool. A Product skill is listed when every tool its body calls is offered or is the orchestrator's own shell. The speaker's own Memory and Skills are the ones given, each turn. What cannot be read is left out without stopping the turn. The loop's own rules about calling tools in turn, asking and planning are not given: the orchestrator has its own. On Claude Code, a text that differs from the one its session holds is what the model reads from the next turn on, in the same conversation and its history; one that changes during a turn waits for that turn's end, and one that changes while background work runs waits until the session can be reopened with it (AGH-C5). It is never put with the words of a turn: words stay in the conversation's record, and another speaker's turn would read this speaker's Memory there. The text is never a program argument. A Claude Code session whose sidecar does not say it takes the text — one in a box built before the agent — is also given it as the instructions of the relay's server, which the client may cut: cut short rather than not given at all.
- **See**: AGH-I27 · AGH-I31 · AGH-A6
- **Why**: Memory and Skills are how an organization shapes every conversation, and a conversation on Claude Code or Codex must be shaped by them the same as one on the self-run loop. An MCP client may cut a server's instructions at a length of its own — Claude Code at 4,096 characters — which drops the end of the text: the Memory, the list of Skills and what the default chat is told. A prompt the orchestrator keeps from the first turn would hold that turn's speaker, date and Memory for good. The text carries a person's Memory, and a program's arguments can be read by anything else running beside it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sidecar/claude/src/options.ts` · `quvi-agent/sidecar/claude/src/session.ts` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/WorkflowToken.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudeSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/codex/CodexSession.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I28 · Dictation writes a recording down with a named model on the loop's provider, and quring does not keep the recording
- **Applies to**: a recording sent to `POST /api/dictation`. Speaking into another program (SHL-C27) and a meeting that the voice writes down (QAP-C32) send one: otherwise a person speaks in the console to the voice, which writes words down itself (QAP-C28)
- **Rule**:
  - the dictation model has only its own name in the deployment's settings; provider, URL and credentials are the deployment's default model's (LLM-I24, AGH-I24). A recording is always answered by the model the setting names, also where the provider's URL names the default model. With the name empty, or a provider with no way to send audio (other than gemini, gpt, vllm), dictation is not offered and the capabilities carry no `dictation`
  - a model made only for transcription is sent the audio and its transcription setting alone; any other model is also given the fixed instruction. Asked with `verbatim=true`, both write down what was said as it was said, a slip and its correction too; otherwise the words are tidied up for a text the person sends. An answer that cannot be read is a failure of that recording, never silence
  - a recording has no cap of its own. `quvi.agent.dictation.max-seconds` sets one for the deployment (0, the default, is none); the screen keeps it: at the cap the recording ends and is written down
  - the screen cuts what it hears into pieces and sends each while the person still speaks, one `POST /api/dictation` each: after 15 s at the first pause, at 30 s at the quietest place since. In a meeting a silence longer than 0.7 s is shortened to that, and the piece is given away after 4 s in which nobody spoke, or at 0.7 s when the room is too loud to tell a silence from faint words. The pieces end to end are the recording, no sample missing or twice but for those silences, and their texts are joined in the order they were said, whatever order the answers come in. After the end only what is still on its way and the last piece are waited for
  - a piece that failed is sent again by itself while the person speaks and once more at the end. One that still failed is told to the person with the rest of the text. No other piece is lost with it
  - the recording goes browser → agent → model and quring does not store it; a model relay the provider's URL names (qap, for one) may keep the recording and its transcript in its own call record. In the browser it lives in the page's memory until it is text, dropped, or the page is closed. Cancelling sends no more and puts nothing in; a piece already sent has reached the model
  - one request carries up to 10MB; over it, it is refused before it is read whole. The screen's pieces stay under 1 MB. Refusals keep their kind: no model, too large, not transcribed, empty
- **See**: AGH-I24 · SBX-C1 · SHL-C27 · QAP-C28
- **Why**: voice is more sensitive than an attachment, so quring does not store it, and what a relay records is that relay's own rule; only the deployment knows which model takes audio, so there is no default; a URL that decided the model would leave the setting changed and the old model answering; a transcription model does not take instructions or sampling settings; a person thinks aloud for longer than any request should carry, so the size of a request is the screen's matter and not the person's (ADR kz7n3w).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/dictation/DictationService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiTranscription.java` · `quvi-web/frontend/src/desktop/dictationPieces.ts` · `quvi-web/frontend/src/desktop/transcribe.ts`
- **Tests**: none
<!-- /generated -->

#### AGH-I29 · A conversation meets every MCP Server registered on quring, each the same way
- **Applies to**: the MCP Servers registered on quring for everybody (PID-I36), in every conversation of the self-run loop and in every read the conversation's screen makes
- **Rule**:
  - the registry is the only list of servers for everybody: such a server is attached to conversations by being registered, and by nothing in the deployment's settings. A server registered or removed is in or out of the next turn, with no restart. quvi-data is one registered server like any other.
  - a server reached through a PC (PID-I36) is attached like the others, and is left out of a turn while the conversation has no way to it (SHL-C17); that is told apart from a missing consent.
  - a server a person registered for themselves is attached beside them, after them and by the same path, to that person's turns in the conversations they made and to nothing else (MSV-I6). It stands under its own name always and changes no other server's (MSV-I18).
  - every registered server is attached to every conversation, except for a person who is in none of the Groups it is kept to (PID-I31); its tools, its instructions and its Skills reach the turn by one path, whichever server it is. No server is a condition of quring: with none registered, a turn runs on the model alone.
  - a tool or Skill name that one attached server offers stands as the server named it; a name that two or more offer stands as `<server>__<name>` for each of them, `<server>` being the name it was registered under. A tool whose server declares that it stands under the server's name (AGH-I40) is `<server>__<name>` always, colliding or not, and is reached by no other name. A call reaches the server that offered the name, under the server's own name.
  - when several servers are attached, or a tool stands under its server's name, the card that confirms a server's write opens with a line quring writes: the name the server was registered under and the host it is at. The server's own words come after it, none left out (QRG-I4).
  - when one server gives instructions they reach the turn as written; when several do, each comes under the name it was registered under.
  - each call goes with the person's own token for that one server: the grant the person gave it (PID-I5), or, for a server that names quring as its authorization server, the token quring mints for that call (PID-I36). A server that is not registered is called with none. A registered server the person has not consented to is left out of the turn: its tools, instructions and Skills do not reach it, the model is told every turn which servers are not connected and how to give the link when a question needs one, and the person is warned with the consent link once a day per server, whichever conversation comes first, until they connect. The link's ticket is made only when the link is shown. When no attached server is one the person has consented to, the turn ends with the consent link as its answer, as it does when only one is registered.
  - a server is spoken to in the stateless revision (`2026-07-28`), the one in which a server can ask the person before a write. A server that answers a request of it `400` with a body that is not JSON-RPC does not speak that revision: the request is sent again in the `initialize` revision, and the server is spoken to that way from then on — so it cannot ask the person before its writes. A `400` that carries a JSON-RPC error is that request's failure, not a reason to change revision.
  - a server that does not give its tool list is AGH-I25 row 2 for that server alone; the other servers' tools stay in the turn.
  - a server that offers a tool named like one of the agent's built-in tools (`AskUserQuestion`, which quvi-data's data surface offers other MCP clients): the built-in one stands and the server's is left out. The person is told nothing — it is the normal state of a deployment, not a fault.
  - quring treats no tool or server differently for its name. The one exception is what an admin attached to a tool: a tool with a Tool Screen has its result kept and drawn by it (TSC-I1, TSC-I2), whichever server it is.
- **See**: AGH-I25 · AGH-I40 · AGH-A6 · QAP-C1 · PID-A4 · SHL-C17 · TSC-I1
- **Why**: quvi-data is one MCP Server among those a deployment registers, and an agent that behaved differently for one server would give another MCP client a different product. One registry, not a registry beside a settings list, is what lets an admin add the next server without a compose change and a restart, and is the one place that says which servers a conversation meets. Names stay bare until two servers collide, so a deployment with one server shows the model the same tools as before; prefixing both sides of a collision, rather than letting the first win, keeps either server's tool from silently hiding the other's. That is not enough for a server offering the very tools quring has built in: beside the built-in one it would be left out, and for a person whose roles offer no built-in one it would stand bare, reading as this quring's own — so such a server says its tools always carry its name. A card that carried the server's words alone would let a write on a trial server be pressed as one on production. A grant good at one server must be useless at the next, so a server cannot replay what it received; and a turn that went on without a server the person has not consented to would answer from the others as if the missing one had nothing to say, so the model is told it is missing and the person is shown the link — while ending the whole turn for one unconsented server would keep a person who has not connected some third server from asking quvi-data anything. The stateless revision itself prescribes the fallback — a server that predates it answers so, and a client speaking both revisions takes that answer as the cue — and most MCP servers an enterprise already runs, the company's fused MCP server among them, predate it; a quring that only spoke the new revision could not use them at all.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopAdapter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/AttachedServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpServerSet.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpServersConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolRules.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I39 · A conversation's context follows it to whatever runs it next
- **Applies to**: a turn on an orchestrator whose own record does not hold the conversation so far — after a move (AGH-C16, AGH-A12), or when the record it is asked to go on with is not there
- **Rule**: quring's record of the conversation is the source, whichever orchestrator ran each turn.
  - `native` is given every turn in order as its conversation; a turn another orchestrator ran is rebuilt from what the conversation shows, with its tool calls as text and never as calls of the model that reads them.
  - `claude` and `codex` are given the same conversation as marked text before the words of the first turn, bounded in size: the oldest messages go first and the text says so, a compaction summary stays, and long messages and tool results are cut.
  - it holds only what the person may see, and in a conversation of several people only what all of them see; a turn taken back (CNM-I23) is not in it.
  - it is given once. Until the orchestrator answers it is given again with the next words, and only then is the orchestrator's session id kept as the one to resume. A new conversation keeps the id by the same rule: a session closed before it answered is opened new.
  - it is marked as a record and not a request, and nothing said in it can end the marking.
  - the conversation shows and keeps the person's words alone.
- **See**: AGH-C16 · AGH-A8 · AGH-A12
- **Why**: the person talks to one assistant, and which engine runs it is a choice like the model; an engine that did not know the conversation would make that choice cost the context. Tool calls are carried as text because the names are not in the next model's tool list and some providers refuse calls they did not sign. An orchestrator writes its record at the first message, not when it opens: a conversation moved off a full account between the two was opened on a record nobody had written, and every turn of it failed (2026-12-29).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/ConversationHandover.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/OrchestratorBridge.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/EntryMessages.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I41 · A quring is operated from another one through its own MCP Server, as the person who signed in there
- **Applies to**: `/mcp/quring` of every quring, and the quring or other MCP client a person connected it to
- **Rule**:
  - a call is made with a token of that address alone, minted by that quring to a client the person consented to there. The token opens nothing else of that quring, and no other token opens the address. The person's account is read again at every call.
  - what it offers is what that person would be offered in a conversation there, by the same roles and the same Groups' restrictions: People, Settings, Market, Apps, Memory and Skills, Conversation Triggers, the Audit Log, the operation logs, and that person's conversations there. The tools are a closed list: one that needs a conversation's sandbox, files or Canvas, and one that writes without a card, is not on it.
  - a write is never made by the first call. The card it would put up there is sent back as a form for the client to put to the person (AGH-I40), and it is written only by a second call carrying their acceptance — given for the same person, client, tool and arguments, used once, within 31 minutes, and only while the card would still say the same. A time given as minutes is counted from the acceptance, as the card says (PTG-C2). A refusal ends it. A client that does not declare it can ask is refused every write and reads as before. The form's message says the whole card, and the same card goes beside it as data (`_meta["com.daquv.quring/card"]`, MSF-C8), so another quring draws it as its own (UX-I28); both are in the screen language the client names with the call, else in the person's language there. A read a Group there asks first is put to the person the same way; a write is asked once, by its own card.
  - it opens a conversation there, says words in one it opened, and reads all that person's conversations between them and an agent, never a room between people. Each opening and each saying is a write: the card shows the words. The answer is read later; a call does not wait for it.
  - a call chain is one hop. A conversation opened through this door keeps that mark for good, and no address of this kind is attached to it, whoever speaks there; and words from outside are taken by such a conversation only. One the person opened on that quring's screen is read and not spoken to.
  - a question or a write confirmation that waits in a conversation there is told, and is answered on that quring's own screen only.
  - a write that takes a secret or shows a value it issued, a trigger's call key included, is refused with that quring's address, where the person does it on its own screen. So is one whose card is too long to be shown whole.
  - its tools stand under the name that quring was registered with (AGH-I29), and their descriptions say which address they act on.
  - each call, card and decision is a line of that quring's Audit Log under the person, carrying the caller's token and call id.
  - it is open unless a System Admin closes it; closed, it answers as if it were not there. A Group closes one tool to its members as in a conversation.
- **See**: AGH-I29 · AGH-I35 · AGH-I40 · QRG-I4 · PID-I5 · MSF-C8
- **Why**: a person who runs more than one quring otherwise opens each one's screen to change one value, and the agent they asked can only tell them where to click. The person is the same on both sides, so their own account there is the only identity that needs no new trust between the two. The agent that asks holds no way to answer: the answer goes from the person's press to the second call without passing the model. A server cannot see that the client asked a person, only that the client says it did — which is why a client that cannot ask writes nothing, and why a secret, which would pass the other side's screen and records, does not cross at all. Two qurings registered with each other could otherwise have their agents open conversations on one another without end, with no person in either.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### AGH-C5 · The orchestrator session: turns, questions, interrupt, reopen
- **Applies to**: requests to the orchestrator session
- **Rule**: a request with no turn running starts one. A `say` while a turn runs joins it at the next tool boundary and its sender is told so. The words stand in the conversation where the orchestrator took them, not where they were sent, and look there like any other words of the person; until then they are shown as waiting (AGH-C5d, #12506). The files attached to them go with them, on every orchestrator, and stand under them in the conversation (SBX-I10). The turn's one answer answers every open question of the session asked before it (CCH-I42a). A question holds its call until an `answer` for its id, which lets it through with the answers — the same run goes on; a `say` while it waits ends the call as not answered yet and joins the turn like any other, and the question stays open; one question at a time. The call ends only once the orchestrator holds the words, or a short wait for that is over. An open question holds no call, and its answer is a `say` (AGH-I11). While a question waits, the call that asked stays in flight on the segment's credentials and its retry carries the answer on them, so they are not revoked or replaced until the turn that answer resumes ends (CCH-I42b). An `answer` the session no longer holds (the sandbox restarted) reaches it as a message, once for each question; one for a question already answered, or withdrawn by a stop, is refused (SBS-C7). `interrupt` withdraws a waiting question and interrupts the turn, which ends with its own end event, and the words that waited open the next turn (AGH-C5d); `close` ends the session; `/stop` interrupts. Each turn segment carries fresh turn tokens, except that one begun while background work runs goes on with the tokens that work runs on (CCH-I42b). A change in the model is put on the live session, background work running or not; a change in the system prompt, the effort or the orchestrator's own tools turned off reopens the session between turns, once no background work runs in it (CCH-I42b) — but a tool newly turned off does not wait: the session is reopened, and the conversation and the orchestrator are told that the work was ended. The tool list is read again at every turn that brings its own token. A definition Claude Code loaded on demand (ToolSearch) is the exception: it writes the definition into the conversation's record and keeps to it, through a new search and a reopening, until the conversation is compacted past that loading; a call by an old definition is answered as AGH-I42 says. Whether a session opens new or resumes is decided by the caller from whether the orchestrator's record of it is present and whole. A turn's length has no limit; a segment whose stream says nothing for the silence timeout (default 15 minutes; every event counts, a sub-agent's and a draft's included) is taken as hung: the session is asked to interrupt, the segment is cut if it does not end within 10 seconds, and the answer says it was stopped for silence.
- **See**: AGH-I11 · AGH-C8
- **Why**: not stated (decision ADR qp0154; no length limit and the silence timeout: ADR v7k2qd).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C5c · A turn outlives its observer
- **Applies to**: the observer of a running turn
- **Rule**: a turn goes on when its observer leaves it — the observer releases it, or is lost with the process it ran through (a deploy's drain). The session keeps the turn's events, and a new observer takes the turn over.
- **See**: AGH-C10
- **Why**: the session is held beside the agent, so a deploy or a crash of the agent must not cost the turn the person is waiting on.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C5d · Words not yet taken are told by the session
- **Applies to**: words sent into a running turn that the orchestrator has not taken yet
- **Rule**: the orchestrator session answers which words wait and the files attached to each, in the order sent, and the conversation's stream tells the whole list on attach and whenever it changes, so they stand as waiting on every screen their sender opens, after a reload too. Only the person who sent them is told; words the app wrote are not told. They are not in the conversation's record until taken. Words wait only for the turn that runs now: with no turn running, no screen shows any as waiting, except the words a completed or stopped turn left: a screen that showed them keeps them as waiting, with no button, until they stand in the conversation, for at most 5 seconds. An instance knows them for the turns it runs itself. Words left when the turn ends, stopped turns included, open the next turn at once, together and in the order sent. They stay in the conversation with a notice only when no turn can take them: the turn failed, or the stop is one after which this session must not go on (the words of a turn were asked again, the conversation moved, another instance took the turn); Claude Code, which holds the words itself, opens a turn with them even then.
- **See**: AGH-C5 · AGH-C10
- **Why**: a screen that keeps them itself loses them on a reload, and the person cannot tell words that wait from words that were lost (#12506).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C5e · Words not yet taken can be withdrawn by the person who sent them
- **Applies to**: words told as waiting (AGH-C5d)
- **Rule**: the person who sent them, and nobody else, cancels one or takes it back into the input to edit it. The orchestrator session's answer alone says whether it was withdrawn: withdrawn words reach neither the orchestrator nor the conversation; words it had taken stand in the conversation, and the person is told that they were not withdrawn. The screen moves nothing before that answer, and when the answer is lost it takes the outcome from the waiting list and the conversation. Taken back to edit, the words go ahead of what is written in the input, which stays. The files attached to withdrawn words go back into the input, also when the words were cancelled. In an empty input the up arrow takes back the last one. Of the same words sent twice the last goes. Words an orchestrator dropped although it answered that they were not withdrawn are given to it again.
- **Also**:
  - `native` and `claude` give words back;
  - `codex` does not: its app-server has no request that takes back what `turn/steer` gave it, and quring hands words over as they are sent. Its waiting words have no button;
  - a sidecar older than the agent that does not say it takes `withdraw` counts as one that cannot;
  - words that carry what quring put ahead of them (AGH-I39) are not withdrawn, since that would be lost with them. Words that carry only the screen they were said on (SHL-C25) are.
- **See**: AGH-C5 · AGH-C5d · SBS-I13 · SHL-C25
- **Why**: a person sends words by a slip of the Enter key and could only watch them go (decided 2026-12-26). A message both sent and back in the input is sent twice, and one in neither place is lost.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C5f · Words that wait can be sent now
- **Applies to**: words told as waiting (AGH-C5d)
- **Rule**: the person who sent them has the running turn take them now, all of them in the order sent: with the button under the last waiting message, or with Ctrl+Enter (⌘+Enter) in the input, which first sends what is written. When all the turn waits for is work that can go on in the background, that work is moved there and the same turn takes the words; otherwise the turn is cut and the words open the next one. With none of the person's words waiting nothing is cut.
- **Also**:
  - stop (Esc, the stop button, `/stop`) always cuts, and the words that wait open the next turn. To stop altogether, a person cancels the waiting words first (AGH-C5e) or stops once more. What is being written stays in the input;
  - `claude` moves a shell command and a sub-agent to the background. A call to a tool of the relay, one that waits on a confirmation card among them, cannot be moved: it is cut, and the card with it;
  - `native` and `codex` move nothing, so sending now always cuts there. A sidecar older than the agent that does not say it takes `yield` counts the same;
  - news of delegated work that waits among the words is not the person's and is not a reason to cut. When the turn is cut it goes into the next turn with them;
  - a stop by another person of the conversation also sends on the words of the person whose turn it was.
- **See**: AGH-C5 · AGH-C5d · AGH-C5e · AGH-C9 · SBS-I13 · QAP-C21
- **Why**: a person who had words waiting and pressed stop was told to send them again (decided 2026-12-28).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C8 · The model is read every turn and put on the live session
- **Applies to**: a live session's model
- **Rule**: the session's model is read at every turn, and a change is put on the live session instead of reopening it.
- **See**: AGH-I17 · AGH-C5
- **Why**: reopening would wait for background work to end, and a session whose work outlives its turns would keep the old model.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C9 · The adapter and its sidecar speak the wire over a channel of lines
- **Applies to**: an adapter whose orchestrator session a sidecar holds
- **Rule**: the adapter reaches the session through the sidecar over a channel of lines: one JSON object per line, requests on the sidecar's standard input, answers and events on its standard output. No network port is opened. A request names an `op` (`open`, `say`, `answer`, `interrupt`, `yield`, `refreshTurnCredentials`, `withdraw`, `tasks`, `stopTask`, `close`, `status`, `ack`) and an `id`, and its answer carries the same `id`; a request the sidecar refuses is answered with an error naming its code. The sidecar's events are the normalized events of the adapter interface, and an orchestrator event it has no normal form for goes up as a debug notice, never dropped. The plan Claude Code keeps with its own tool is the turn's one plan item, the whole list each time it changes, as Codex's is (AGH-C13); the call that changes it is not shown as a tool call, one Claude Code refused changes nothing, and a sub-agent's plan is not the conversation's. No answer waits for the relay: a `say` that opens a turn is answered, the turn's start and the person's words go up, and only then does the sidecar bring the session to the relay and hand the words to the orchestrator; `refreshTurnCredentials` is answered before the relay connection it asks for stands. A turn whose session could not be brought up ends as failed, and one interrupted meanwhile ends as interrupted without its words reaching the orchestrator; words sent into it open the next turn. The agent, for its part, holds nothing the relay needs while it waits for an answer. A reader ignores a field or a kind it does not know. The wire grows by adding only, and the example files that the adapter's tests and the sidecar's tests both read define it.
- **See**: AGH-C5 · AGH-A9
- **Why**: the far end of the channel differs by sandbox tier (a local process, a container's exec) and the adapter must see one shape; the two sides are built and released together, so they agree by reading the same examples, not by sharing code. The relay is the agent's own and answers only once the servers behind it do, so an answer that waited for it made the agent wait for itself (#12347). A person sees the same plan in the same place whatever runs the conversation (ADR y3wyjf).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C10 · A session outlives its channel and a new channel attaches to it
- **Applies to**: an orchestrator session held by a sidecar when the channel to it ends
- **Rule**: the sidecar holds the session and a running turn when the channel ends — the agent was released (AGH-C5c), stopped or died. Opening with the session's orchestrator session id attaches a new channel to the live session: the sidecar hands over, in order, what the session said while no channel was attached (bounded, the oldest going first) and reports a turn that ended meanwhile as ended. One channel is attached at a time, and a new one replaces the old. When the sidecar is gone too, the session opens on the orchestrator's own record. An orchestrator process a sidecar left behind is ended before that, so that no two of them work on one record: a sidecar told to end by a signal ends its own, and one that was killed has it ended by the channel that saw it go or by the sidecar that takes its place. The first subscriber of an opened session receives what arrived before it subscribed. A channel that ends under a turn nobody released ends that turn as failed for the agent, while the session goes on in the sidecar. What a dying channel had not yet read is recovered only for an agent that numbers what it reads (AGH-C10b). A session whose channel ended is never spoken to again: the agent lets go of it, and the conversation's next words open the session as after a restart of the agent, on the same record and files. An answer to a question it held is refused as no longer waiting.
- **See**: AGH-C5 · AGH-C5c · AGH-C10a · AGH-C10b
- **Why**: a deploy or a crash of the agent must not cost the turn the person is waiting on; the work is the orchestrator's and the sidecar is what keeps it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C10b · A turn passes from one agent to the next whole and once
- **Applies to**: a session a sidecar holds, for an agent that asks for numbered events when it attaches
- **Rule**: every event carries a number that grows by one, and the sidecar names its own life, since the numbers start again when it does. The agent confirms up to which event it has written the turn down, and the sidecar keeps what is not confirmed, also while the agent is attached. An agent that attaches with the life and the last number written down gets everything after it: nothing is missing and nothing comes twice. What the sidecar keeps is bounded. The pieces of a text that stands whole further on go first, which loses nothing; when anything else had to go, the agent is told which numbers are missing before it is told the rest. An agent that takes a turn over names an epoch higher than the one before it: one that comes with a lower epoch is refused, and an agent that was replaced moves nothing in the session, its close included.
- **Also**: an agent that does not ask reads the lines it always read, and one that asks a sidecar that does not number is told no life and takes no running turn over.
- **See**: AGH-C5c · AGH-C9 · AGH-C10
- **Why**: a deploy waited up to its limit for long turns and then cut them at work (#12480). A turn can go to the new agent only if its record has no hole and no double, and if the agent that left cannot stop it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C10g · A resting conversation holds no channel
- **Applies to**: an open session of Claude Code or Codex in which nothing has happened for the rest time (default 15 minutes)
- **Rule**: the agent lets the channel go and forgets the open session; the conversation shows nothing of it. Claude Code's session goes on in its sidecar and the next words attach to it (AGH-C10); Codex's process ends and the next words open it on its own record. A session keeps its channel while a turn runs, while work of the orchestrator's own runs after the turn, while words wait to be taken, and while the agent still holds something it must give with the next words. Words that arrive meanwhile wait for the letting go and then open the session. When the conversation opens on another account than the one it rested on (AGH-C12), the sidecar left on the former is ended first, so that no turn runs on an account the conversation has left; the container itself keeps which account its sidecar was started on, for the next words may reach an instance that never opened the conversation; when that cannot be done the turn does not start. The sandbox's idle time (SBX) counts from then on.
- **Why**: every channel is a docker and an ssh process in the agent's container. On 2026-12-30 86 of them held 0.7 GB, and the kernel killed the agent at its memory limit with every turn that ran. An open channel also counted as use of the sandbox, so no sandbox of an open conversation was ever stopped as idle.
- **See**: AGH-C10 · AGH-C10a · AGH-C12

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RestWatch.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### AGH-C10c · A running turn's record has one writer, the process that owns it
- **Applies to**: every write a running turn makes to its record: its words, its steps, its model calls, its end, and its mark as failed
- **Rule**: the turn's record names the process that runs it, and only that process writes. Whether it still is the owner is decided together with the write, so the owner cannot change between the two. A process that is no longer the owner writes nothing and tells nobody anything more of the turn, not even that it failed. A sweep that records a turn as cut off does so only while the owner is the process it found gone. A turn recorded as cut off keeps its owner, so one that came to its end after all is still recorded as ended.
- **See**: AGH-C5c · AGH-C10b · AGH-I21b · DEP-D26
- **Why**: a turn that passes to another process goes on there. A late write of the first would put a second line beside the real one, or end a turn that is still at work, and nobody could tell from the record (#12480).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C10f · The process that takes a turn over takes its relay tokens, unchanged
- **Applies to**: the relay tokens (AGH-A6) of a running turn that passes to another process
- **Rule**: the orchestrator keeps the token it has, and its next tool call is answered by the new process, through a gate that process built for the person of the turn. The process before lets go first: from then on it neither renews nor takes back the token, and hands a call that still reaches it to the new holder. The new process takes only what the process it names holds for that conversation and has not lapsed, and of two that take at once each token goes to one. From then on it renews and takes back the token as if it had issued it.
- **Also**: between the two a call is answered 503 and no tool is called.
- **See**: AGH-A6 · AGH-C10b · AGH-C10c · DEP-D26
- **Why**: a running turn cannot be given another token, so a turn whose token died with the old process would go on without any of quring's tools (#12480).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C10d · A turn's record says up to which event it goes, and never too far
- **Applies to**: a turn of a session whose events are read by number (AGH-C10b)
- **Rule**: the turn's record keeps the sidecar's life, the sidecar's turn and the number of the last event it holds, written together with that event. The number may be behind what the record holds and is never ahead of it: an event that is not written itself waits for the next write, one of which a part is still held back waits until that part is written or dropped, and one that could not be written keeps the number before it until the turn's end is recorded. The sidecar is told only a number that stands in the record, now and then while a turn runs and at once when it ended. Whoever attaches to the session next, after any end of the channel, names the number of the conversation's last such turn, and an epoch higher than every one before.
- **Also**: the deployment turns reading by number on, and it is off by default. A turn read without numbers has none in its record. Reading by number alone hands no running turn over.
- **See**: AGH-C10 · AGH-C10b · AGH-C10c
- **Why**: a number that ran ahead would lose what stands between it and the record, with nobody told. One that is behind costs only events that come a second time and are known by their number (#12480).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C10a · A channel that ended unasked says why in the agent's log
- **Applies to**: the end of the process a session's channel runs through, when the agent did not end it
- **Rule**: the agent logs one warning with the conversation, the turn that ran, the exit code, the signal and the last lines of standard error. The sidecar's channel says there how the daemon that held the session ended, when it started that daemon, and how many out-of-memory kills the container counted meanwhile. Only a line whose writer and form are known is logged, with secrets masked, and of an orchestrator's own line only its kind (level and module, the place of a panic, the name of an error); any other line is counted, not shown.
- **See**: AGH-C10 · AGH-I22
- **Why**: a turn that failed with "the session process ended" could not be told from a kill, a crash or a stopped container afterwards (2026-12-28). An orchestrator writes the conversation and tokens on the same stream, and no filter can recognize the conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C11 · An outage is a `limit` event, and a lease it empties is given back
- **Applies to**: the end of a turn that hit an orchestrator outage
- **Rule**: the adapter judges an outage from what the orchestrator said — the words of a failed turn, or the last words of a completed turn only when they are one short line — and from the HTTP status of the result only when the words say nothing. The `limit` event carries the kind (`rate`, `quota`, `auth`, `unavailable`), whether another try on the same credential can work, and when it resets if the orchestrator said so with a time zone; it comes before the turn's end event. A lease that another try cannot clear (`quota`, `auth`) is given back once as limited. Words that describe an outage — quoted, in prose, in a list — are not an outage.
- **See**: AGH-I16 · AGH-I21a · AGH-C12
- **Why**: the orchestrator says a quota as plain text and exits normally, and a false alarm moves a conversation off a credential that works; the judgement is in one place so a fix to its false positives is made once.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C12 · A conversation runs on one lease for the session's life
- **Applies to**: the credential a conversation's orchestrator session runs on
- **Rule**: a conversation takes one lease when its session opens and keeps it for the session's life, because the orchestrator's record lives in that lease's configuration directory and a resume runs on the same one. A source of a single account hands every conversation that same lease. A per-person source hands a conversation the directory of the person who opened it, named so that the name does not show who. A pool belongs to one orchestrator (AGH-I32) and hands a conversation the account it first took, remembered across a restart. Only an account that is signed in, not paused and not held out for a limit is handed to a conversation that has none, in the order of AGH-I34; when every such account is held out, the one that comes back first is handed out, and when none is signed in and unpaused the conversation is told there is no account. A conversation leaves its account only when that account is held out, signed out or paused and another account can be handed out; its record is copied to the new account's directory first, and the conversation stays where it is when there is nowhere to go. An account given back as limited is held out of the pool until its limit ends, or for a set time when that is not known (AGH-I34), seen by every instance. The deployment chooses the source: with none said, a deployment with a container uses the pool and one without uses a single account (a deployment that names its one account keeps it), and the pool is not offered without a container: chosen at sandbox tier none, the start stops. A lease is never printed and is given back once. An account's directory is on the agent's disk and never enters a container as a mount; what the orchestrator needs of it — the login or token, and the conversation's record — reaches the container as a stream (SBX-I12), and the record the orchestrator wrote comes back the same way, so a move to another account copies the record on the agent's side.
- **See**: AGH-A8 · AGH-I33 · SBX-I3 · SBX-I12
- **Why**: a resume on another account's directory finds no record and starts a new session without saying so; a pool that waits for the deployment to name a source would leave a container deployment with no credential and nobody told.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/PoolCredentials.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudeCredentials.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudePerPersonCredentials.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudePoolCredentials.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudeRecordCopy.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/codex/CodexPoolCredentials.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/codex/CodexRecordCopy.java` · `quvi-agent/src/main/java/com/daquv/quviagent/credential/CredentialConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/credential/CredentialSettings.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I33 · The account pool is managed on a screen by a System Admin and its credentials never leave the store
- **Applies to**: the accounts of the pools (Claude and Codex) — adding, removing, pausing, resuming, moving conversations between the accounts of one pool
- **Rule**: only a System Admin or a holder of `quring.orchestrator-account.manage` (PID-I40) reads or changes the pool's accounts; a refused try is recorded. An account is added by name, which also names its configuration directory, with, for a Claude account, an optional long-lived token (a Codex account signs in in its directory and takes none). A name is one across the pools. The token is kept sealed at rest and is in no response, listing or audit line; an account shows only how it is signed in (token, a login in its directory, or not signed in), whether it is paused, until when it is held out for a limit, how much of its 7-day window is used and when it ends (Claude), and how many conversations ride it. The conversation's settings tool (AGH-I35) gives all of these, and also a Claude account's 5-hour window and a Codex account's two windows, which the screen does not draw: usage is asked in the conversation. A window the subscription does not have, or that has not been read, is left out without a word. The screen says an account's state as what it means for conversations, every state it is in, the one that keeps it out longest first: not signed in, paused, held out for a limit, nearly full (AGH-I34). When an account comes back is said only of one held out or nearly full, and that a nearly full account takes no new conversation is said with its condition, another account with room. Where the pool is not used, no account is said to be in use. A change is recorded as who did what to which account. Removing an account lets its conversations go to be handed another account on their next turn, and leaves its directory. Moving the conversations of one account to another account of the same pool is asked of the agent and not a control of the screen. It copies each one's record and skips a conversation whose turn is running. Where the deployment has no container, the screen says in words that the pool does not stand and that Claude Code and Codex do not use it. Where the deployment's credential source is not the pool, the screen says that the accounts are not used.
- **See**: AGH-C12 · AGH-A8
- **Why**: an administrator, not a deployment file, knows which subscriptions the company holds and when one is signed out; a credential that could be read back would make the screen a leak, and a screen that stays silent where no container exists would let accounts be added that nothing uses.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/credential/OrchestratorAccounts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/credential/OrchestratorAccountsController.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I34 · A Claude account's 5-hour and 7-day usage steers the pool and an account that is nearly full is moved off
- **Applies to**: the 5-hour and 7-day usage of each Claude account of the pool, and the conversations on it
- **Rule**: the app reads each signed-in account's usage and the time each window ends every minute, with the account's own login, and a reading it could not renew is dropped, not kept. The same reading carries the 5-hour window where the subscription has one; a subscription without it is judged by its 7-day window alone. A Codex account's two windows are what its sessions last reported, kept with the account until the window ends, and do not steer the pool. A conversation that has no account is handed the account below 98% whose window ends first (the lower 5-hour usage, then the lower 7-day usage, breaking a tie); then an account whose usage is not known, in turn; an account at 98% or more only when nothing else can be handed out. An account whose 5-hour window is at 100%, or whose reading says rejected, is held out until that window ends, and one whose 7-day window is at 100% until that one ends (the later of the two), as an account at a limit is; a reading never shortens a hold that ends later. A refusal that names when its limit ends holds the account until then, and one that names no time holds it for the set time. A refusal by the 5-hour window that names a time of day and no date means the next such time within five hours, cut to five hours from now; where that time has just passed and the next is farther than five hours, the refusal names no time. A hold, whatever set it, is taken off when a reading begun after it says the account is allowed and neither window is full; it stays when the reading fails, says rejected or says no status, or when the hold changed meanwhile. An open conversation whose account is held out, paused or signed out is closed before its next turn and opened again where the pool can hand out another. At 98% the conversations on the account that are idle move to the first account that can be handed out and is below 98% (the choice of a new conversation's account), at 99% also those with background work or whose sandbox does not answer, and that work ends, at 100% also those whose turn is running: the turn is interrupted first, and the conversation goes on by itself on the new account (AGH-I21a). No turn is cut below 100%. What a step does not take stays as it is, its work untouched, and is looked at again at the next reading; with no such account nothing moves. A command left running past its turn that the move ended is told to its conversation as lost. While several instances run, each moves the conversations whose last turn it ran, since only it sees all that runs in them, and those of an instance that is gone. No turn opens in a conversation while it is being moved. A conversation whose account changed in the record is closed before its next turn and opened again on the new one, wherever the change was made. The System Admins are told once per account and step, a higher step again: that conversations were moved, how many, from which account to which, how many answers were stopped and how many were left; or, when conversations are on the account and there is none to move them to, that, with the accounts whose usage cannot be read. It is a message of the system in each one's language, in the default chat, where it rings, or, while that is off, in a new conversation. The first instance to have moved something tells, with its own counts, and the others stay silent for that step, also after a restart. A reading below 98%, or the end of the window, starts it over; so does an account to move to, for what was said of having none. An account whose usage cannot be read is neither moved off nor onto.
- **See**: AGH-C12 · AGH-I21a · AGH-A8 · PTG-I18 · SBS-C8
- **Why**: a subscription with a 5-hour window refuses every call until that window ends, so handing it out before then only fails a person's turn; a reset that has just passed, read as tomorrow's, kept an account out for a day after its limit had ended, and nothing but the clock took the hold off; the weekly remainder of the account whose window ends first is thrown away at its end, so it is spent first; an account that has run dry fails every conversation it is handed before it is held out, and a person waiting on a full account would wait for the week. Cutting running turns at 99% was not taken: an answer would be cut a whole step earlier than it needs to be (ADR 5kd7vh, 4wq8ne).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/PoolCredentials.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudeUsageProbe.java` · `quvi-agent/src/main/java/com/daquv/quviagent/credential/ClaudeUsage.java` · `quvi-agent/src/main/java/com/daquv/quviagent/credential/OrchestratorAccounts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I43 · What each account had used is kept as a history, by five minutes
- **Applies to**: every usage reading of an account of the pools (AGH-I34) — a Claude account's 5-hour and 7-day windows, a Codex account's two windows
- **Rule**: a reading is folded into the row of its account, its window and its five minutes, which holds the highest value read in them and the time the window ends; however many instances read it, there is one row. A reading of a new cycle starts the row over, so the peak of the cycle before never stands under the new one. Five minutes in which nothing was read have no row: they were not measured, which is not zero. A history row carries no token, email or conversation. An account taken out of the pool keeps its history. The history is kept forever unless a System Admin sets a number of days, in the conversation (AGH-I35, area `usage-retention`); what is older is then deleted for good. A history that cannot be written stops neither the reading nor the pool.
- **See**: AGH-I33 · AGH-I34 · AGH-I35 · PID-I40
- **Why**: a reading lives a minute in memory, so without a history nobody can see how fast an account fills or whether the week before ran dry. The highest value and not the average, because an average hides the moment an account was full. No first limit, because the rows grow with the accounts and not with use: one account makes at most about 210,000 small rows a year.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/usage/AccountUsageHistory.java` · `quvi-agent/src/main/java/com/daquv/quviagent/usage/UsageRetention.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I44 · The tokens each model used in turns are summed by the hour, and none is counted twice
- **Applies to**: what an orchestrator says a turn of a conversation used — the self-run loop per call, Codex per call, Claude Code as a total that runs on through the conversation
- **Rule**: the input (what was read from a cache included, and also kept apart) and the output are added to the hour's row of the orchestrator and the model. Of a running total only what it grew by since the total before it is added. The first total of a conversation resumed with no known total before it is added to nothing and only measures the next; a total smaller than the one before began again from zero; a total of nothing, as a failed turn carries, changes nothing. Codex tells its last call again when no new call was made: what it says is added only by what the total of that thread grew by. A sub-agent's tokens are counted with the turn's; what Codex says of a sub-agent is counted under the conversation's model. A row says neither who nor which conversation, and stays when the conversation is deleted; it is kept as long as the accounts' history (AGH-I43). A count that cannot be written stops no turn. No cost is worked out from it.
- **See**: AGH-I43 · AGH-I34
- **Why**: the tokens of a conversation go with the conversation, so what the deployment used would shrink as old ones are deleted. Counting too little is said and seen, counting the past as today's use is a number nobody can check. A price changes by contract and by subscription, and an estimate reads as a bill.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sidecar/claude/src/translate.ts` · `quvi-agent/src/main/java/com/daquv/quviagent/usage/ModelUsageHistory.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I45 · Usage is read with one tool, by the people its Permission names, in a conversation and from an app alike
- **Applies to**: `ReadUsage` — each account's windows as last read, their history (AGH-I43) and the tokens of each model (AGH-I44)
- **Rule**: a holder of `quring.usage.read` (PID-I16) reads it, judged at each read; the tool is offered in a conversation only to a holder, and an app or a draft calls it as whoever has it open (QAP-C1, QAP-I17). Anyone else, a System Admin included, is refused with the Permission's name and who gives it, and the refusal is recorded. The answer names an account by its name in the pool and carries no email, token, directory or cost. What was not measured is left out, never zero, and the answer says since when a history is kept. A read folds the history into steps the reader picks — the highest value of a window, the sum of tokens — with a day beginning in the reader's time zone, and covers a bounded period.
- **See**: AGH-I34 · AGH-I43 · AGH-I44 · PID-I16 · QAP-C1 · QAP-I10
- **Why**: who may see how much is left is wider than who may change the accounts, so it is a Permission of its own and not a piece of System Admin: a person who only looks needs no role that opens every setting. An account's name can say whose it is, so sharing an app that shows it does not open it. A tool and not an area of the settings, because it takes a period and an app calls it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/usage/report/ReadUsageTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/usage/report/UsageReport.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I46 · A live voice connection is opened by quring with the deployment's own model connection, and the connection keeps nothing said on it
- **Applies to**: a connection that listens and speaks in real time, opened by a quring screen (`/api/voice`)
- **Rule**:
  - the voice model has its own name in the deployment's settings and may have its own provider there, one of those registered, whose URL and credentials it is then called with; with none named they are the deployment's default model's, as for dictation (AGH-I28). A named provider that is gone is not replaced by another: nothing opens. With the name empty, which it is until a System Admin or a holder of the LLM Permission names one, or with a provider that has no real-time voice (other than gemini with an API key), no connection opens and the capabilities do not carry `voice`
  - every connection names the voice the model speaks with: the one the screen asks for, an App's own among them, else the one the person chose (`voiceName`, QAP-C21), else the deployment's, which whoever may name the voice model chooses and which is the product's default until then. No connection leaves it to the model
  - only a signed-in person opens one. The model's key stays in the agent and never reaches the screen
  - the screen gives the instructions and names the tools it carries out itself. The agent runs no tool on this connection: a call of the model is handed to the screen and the screen's answer to the model. A tool that would write asks the person as it does everywhere (QRG-I4), and nothing said on the connection answers a confirmation card
  - when a person's speech starts and ends is what the screen says, not what the model hears
  - sound is stored nowhere, and words are in no log. The connection stores no words either: the screen gives those meant for the voice to the person's conversation (QAP-C21), where they are kept as typed ones are. Of a connection quring records who, which model, how long, how many tokens, how it ended (the close code, and whether the screen's side ended it), which happenings of a fixed list the screen told of, each with its time (QAP-C21), for a tool that ran also which of quring's own it was, or that it was an app's, and how it came out in one word of a fixed list, for words that got no answer why in another, for a turn the model ended with nothing in it the provider's own name for the reason, and how high the model's own voice was in each thing it said, a few numbers from which no word comes back; a happening or a word it does not know is left out, so that no words get in this way. A model relay the provider's URL names keeps to its own rule
  - the connection to the browser is never compressed, also when the browser offers it
  - why the model refused or ended the connection is in quring's log as the model or the relay said it, and nowhere on a screen. The screen gets a code that tells apart what the person can do: turn the voice on again, or, when the model does not accept the connection as it is set, have the settings looked at. quring sets no limit of its own on how long a connection lasts. Before the model ends one for its age, the talk goes on in another, as often as that comes, also when nobody has spoken since the last time
  - a model ends each of its connections after about ten minutes and says so beforehand. The agent then goes on with the same conversation in a new one, at a moment when nobody speaks and no step is being done; when none comes, ten seconds before the end. What the screen sends meanwhile is kept for the new connection, and the screen is not told. A connection that breaks off unannounced is gone on with the same way. A talk in which nothing was said yet, by anybody, has nothing to be gone on with: when the model says that it ends the connection, a new conversation is opened with what the first was given, so a voice left on in silence stays on. One in which something was said and that the model gave no way to go on with ends, for a new conversation would not know what was said. A connection that ends as soon as it stands is not opened again and again. What the model was saying or asking when it was cut off is lost: the screen is told the turn is over and the steps are taken back
  - whoever may name the voice model may try one, on another provider too, without saving it: one connection, a greeting and a count to ten, and back come the refusal as it was said, how long each answer took to begin, how long its sound would have stood still had it been played as it came, and the tokens the model counted — no sound. They may instead give a scene — instructions, tools, and words the model speaks itself — and hear what the model did when it heard those words while it was speaking, each thing with its time. Or they give texts to be answered one after another on one connection, and get back what was said and how high the voice was in each. None of it is stored
- **See**: AGH-I28 · AGH-I24 · QRG-I4
- **Why**: a voice in the room is more sensitive than a typed message. A key in the browser would be anybody's who opens its tools. The screen is where a person's interruption is heard first and where the sound must stop, so a second judge at the model's end would leave the screen silent while the model goes on. The connection knows no feature that uses it, so a new use adds instructions and tools and no other road. Safari has been reported to end a compressed connection when a long sound follows words, and sound shrinks little, so nothing is given up for it. A connection that ended with nobody saying why cannot be looked into afterwards unless the record tells how. A voice left unnamed is the model's to change. A named one is not certain to stay either, for a model has been reported to answer now and then in another, so whether it did is measured and not taken from the name.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiLive.java` · `quvi-agent/src/main/java/com/daquv/quviagent/voice/VoiceService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/voice/VoiceSocket.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/VoiceRelay.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I35 · Whatever a quring screen can set or run, the conversation can too, behind a confirmation card
- **Applies to**: every write a person makes on a quring screen — what is done to a conversation or a room, settings, accounts and their roles, Groups, Signup Codes, Custom Roles, the sign-in provider connection, Announcements, the market and the like — and the tools of the self-run loop
- **Rule**: a screen holds no capability the conversation's tools lack. What a quring function sets or runs is reached by one read tool and one write tool, named `Read…`/`Edit…` after what they reach (the tool count is a cost) — Settings, People, Market and Apps — with each screen's records and buttons as their areas; where the function already has a tool, as the Memory and Skills screen's `ListContexts` and `EditContext`, its areas are that tool's `area` argument and no tool is added. A capability that an existing tool's area, op or view can hold joins it. For each area: the read gives the person what the screen shows them and nothing the screen hides, and the write puts up a confirmation card showing each changed item from its current value to its new one, with a warning where the screen warns, and writes only when the person who started the turn presses it. The write is the screen's own service run as that person with that person's roles, judged by the same rules as the screen, and judged again when the card is pressed; an area the person's roles do not open is neither offered nor written, and one closed to them for another reason (a role that needs a Universe and has none) is refused with that reason, never with their roles. A person does not confirm another's card, and no second approver or new sign-in step is added that the screen does not ask for. The card is not pressed: nothing is written.
- **Also**:
  - a person's withdrawal of their own Allowances from their list (BND-C3) puts up no card and is written at once (BND-I9).
  - a secret (a key, a password, a token) never enters the conversation: the write names a secret input and the person types the value into the card's own password input, which goes to the write with the decision and is in no tool argument or result, conversation record, Audit Log line or later read — the read says only whether one is stored. A value that looks like a secret in an input not declared secret is not taken, and a secret sent as an argument is refused and treated as exposed. A deployment with several instances takes a decision that carries a secret only on the instance running the turn.
  - a secret that stands on a server attached to the conversation is typed by nobody: a command there prints it encrypted to quring's own public key (RD-I31), with the area and the field it is for on its first line, and the write names the text by its id. quring takes the text only from the output of that person's own successful command in the same conversation within the last hour, and only for that area and field. The card has no input for it and shows the server, the command, the field and the value's length; the value is opened for the length, and again for the write after the press, and is held by nothing while the card waits. A field whose secret goes to an address the same write names takes only a text that names that address too (PID-I36); where there is no such text (an LLM provider's address, the sign-in provider's issuer), a write that sets or changes the address takes no encrypted value, and the address is approved first in a write of its own. The read of an area with a secret field gives the public key and the command.
  - a value the write issues (a password, a Signup Code, a token) comes back in the answer to the person's press and is shown on the card once, never to the model, and is in no entry, tool result, Audit Log line or later read. With several instances, a card that issues a value is decided on the instance running the turn.
  - a changed picture is drawn on the card, the current one beside the new one, never as an address to open. The person can put another picture there, and a write that needs a picture nobody has given yet puts up the card and waits for the person's. What the person puts in on a card is judged by the checks the proposed value went through, is what gets written, and is told as theirs in the write's result; a value they put in that is refused leaves the card waiting and says why.
  - where the card shows a plain value it would write (a text, a number, a switch, one of a list), the person can change it there and approve the changed value in the same press. A secret is never among them, nor is a value whose card carries a screen drawn from it. When the changed value brings a target, an effect or a warning the card did not show, the person is shown it and presses once more. A button that rejects the card says so in its name.
  - a screen write stays without a tool only where it is not the person's to hand over: a sign-in step, their own account (PID-I19), an answer or a permission only they may give, what they send from their own browser or PC, the record of what they saw or used, a protocol or service door. That a write is about a conversation or a room rather than a setting is no reason. A screen write with neither an area, a tool nor one of these reasons fails the build, and one still missing its tool is listed with the issue that closes it.
  - what only the deployment sets (images, ports, key files, the License) stays out; what a System Admin must be able to choose (the sign-in provider connection among them) is a setting, and the deployment's value is read only as the first value.
- **See**: AGH-I26 · AGH-I29 · AGH-I40 · UX-I20 · SEC-I8 · SEC-I9 · RD-I31 · PID-I36
- **Why**: the same person with the same roles stands at the screen and at the card, so keeping a write on the screen alone guards nothing the card does not, and it leaves the agent unable to finish what it was asked to do; a secret typed to the model is in the model's context for good, so the value goes only where the write reads it. A person who copies a secret out of a terminal into a card carries it through a screen and a clipboard for nothing the approval needs (ADR bpf5nh).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/EditAreasTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/GetAreasTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/SettingAreas.java`
- **Tests**: `WriteEndpointParityTest`
<!-- /generated -->

#### AGH-I36 · A System Admin tunes how far the self-run loop goes, and an empty cell is the product default
- **Applies to**: the loop-limit values of every turn of the self-run loop — the iteration limit, the repeated call limit, the overflow recovery count, the compaction ratio, the two no-progress warnings, the last answer at a limit, the tool call limit, the subagent count, the subagent time limit, the time limit of one tool call and whether a conversation is summarized ahead
- **Rule**: these twelve values are the deployment's, set by the conversation's settings tool (AGH-I35), and a saved value reaches the next turn of every instance within 10 seconds without a restart. A turn reads them once when it starts and runs on that one set. A cell the System Admin leaves empty takes the product default: no iteration limit, 3 repeated calls, 5 overflow recoveries, a compaction ratio of 0.8, both warnings off, a last answer at a limit on, 200 tool calls, 3 subagents at once, 600 seconds for a subagent, 600 seconds for one tool call and summarizing ahead on. An empty iteration limit and an iteration limit of 0 both mean no limit — a turn then ends by its answer, the repeated call limit or the tool call limit; a negative one is an empty cell. A repeated call limit, tool call limit or subagent time limit of 0 or less is an empty cell; a tool call's time limit of 0 means no limit, and a negative one is an empty cell; that limit holds for a subagent's tool calls as for the turn's own; neither it nor a subagent's time limit counts the time spent waiting for a person's answer to a card or a question (QRG-I4); 0 subagents turns subagents off, and an empty subagent count leaves the deployment's value (the nativeloop property) in force; the nesting depth is fixed in code; a warning count below 2 is an empty cell (off); 0 overflow recoveries means a context overflow ends the turn as a failure; a compaction ratio of 0 never compacts. A value outside its range (an iteration limit over 1,000, a repeated call limit over 100, more than 20 overflow recoveries, a ratio over 1, a warning count over 1,000, more than 10,000 tool calls, more than 20 subagents, a subagent time over 3,600 seconds, a tool call's time limit over 86,400 seconds) is refused with its reason and nothing is saved. When the saved values cannot be read the turn goes on with the last values read, or the product defaults.
- **Also**:
  - with summarizing ahead on, a conversation whose input reaches 0.8 of the token count that starts a compaction is summarized in the background while its turn goes on, or while the person writes after the turn ended. At the compaction ratio the finished summary replaces exactly the messages it was made from, and what came after them stays as it is; a summary still being written is waited for, a failed one or one whose messages have changed since is dropped and the conversation is folded there and then. One conversation has at most one such summary, so it adds at most one model call at a time, and one that is never used when the conversation ends before the limit. A subagent's loop does not summarize ahead.
  - the time limit of one tool call holds for `claude` and `codex` too, where their turn calls an attached MCP Server through the relay: each request to the server ends when its whole answer has not come within the limit, and the agent is told that the server stopped answering and that whether the call ran is unknown. A server given a turn value (SHL-C13) has the time of one PC call on top, since it may be silent while its card waits for the person. The other limits stay the self-run loop's, and quring's own tools in the relay keep the times they set themselves.
  - a save and a restore of the defaults each leave an Audit Log line; only a System Admin or a holder of `quring.llm.configure` (PID-I40) reads or changes them.
- **See**: AGH-I25 · AGH-I35 · LLM-I14 · SHL-C13
- **Why**: a compaction stops the turn for as long as the summary takes, so it is made before it is needed; a model server with no room for a second call can switch that off. quvi let the operator tune the others per deployment and per node, and the loop moved here with them fixed in code, so a model that loops or overflows could be tuned only by a release. The defaults are the values quvi ran with, so an untouched deployment behaves as before, except that the iteration limit has no default cap: the repeated call limit and the tool call limit already stop a runaway turn, and a cap that is not wanted ends a long, legitimate turn with no answer. The repeated call limit, tool call limit and subagent time treat 0 as empty because a limit of 0 would end every turn at its first call with no visible cause. A tool call's time limit takes 0 as no limit, because a long build has no length known beforehand and a person can stop the call. The wait for a person is left out of both limits because the card says until when it can be answered: a limit that ended the call sooner closed the card under them and passed for their rejection.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSettings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/LlmLoopTuningArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmSettingsOperations.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/LoopTuning.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/ToolLoop.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/LoopTuningService.java`
- **Tests**: none
<!-- /generated -->

#### AGH-I38 · A System Admin sets the model, the effort and the timeouts Claude Code and Codex run with, and an empty cell is the product default
- **Applies to**: the four values of each of the two adapters, `claude` and `codex` — the model name, the effort, the request timeout and the session open timeout
- **Rule**: these values are the deployment's, read and changed only by a System Admin or a holder of `quring.orchestrator-adapter.configure` (PID-I40) through the conversation's settings tool (AGH-I35) in the area `orchestrator-adapters`, one id per adapter; Agent settings (QRG-I8) sets the model alone and restores the defaults, so that a model that opens no session can be put back with no conversation to ask. Every session of that adapter opens and runs with them, except where the conversation has a model or an effort of its own chosen on that orchestrator (AGH-C15): that one stands in for the deployment's, field by field. A saved value reaches the next session opened on an instance within 10 seconds, without a restart; a session already open keeps the values it opened with. A cell left empty takes the product default: the adapter's own model and effort, a 30-second request timeout and a 60-second open timeout. An effort other than none, low, medium or high, a timeout under 5 or over 600 seconds, and a model name over 255 bytes are refused with the reason and nothing is saved. A save and a restore of the defaults each leave an Audit Log line; each is a short value of the deployment and is kept in the deployment's settings table (DL-I20). When the saved values cannot be read the session opens with the last values read, or the product defaults.
- **Also**: the command that starts the sidecar or the app-server, the directories, the environment names passed and what the adapter's own tools may do are not settable — they are the product's (AGH-I19, AGH-I30).
- **See**: AGH-I19 · AGH-I30 · AGH-I35 · AGH-I36 · AGH-C15 · DL-I20
- **Why**: a model name or a timeout that fits one provider's plan today fails a session at its first turn when the plan or the provider changes, and without this the fix is a release. The deployment's value is what a conversation that chose nothing runs on; a person who needs another for one piece of work chooses it there, without moving everyone else. The command and the environment list are what keep the orchestrator inside the wall, so no setting reaches them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudeAdapter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/codex/CodexAdapter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/OrchestratorAdaptersArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/OrchestratorAdapterSettingsService.java`
- **Tests**: none
<!-- /generated -->

#### AGH-C13 · An orchestrator that speaks a protocol of its own is spoken to directly
- **Applies to**: an adapter whose orchestrator offers an app-server, so that it has no sidecar
- **Rule**: the adapter starts the orchestrator's server process and exchanges one JSON-RPC message per line with it over a channel of lines (AGH-C9), with no sidecar, no network port and no orchestrator wire. Turn start and end become turn events, an interrupted or failed end kept apart from a completed one. Items become items: the agent's message with its deltas, the relay's tool calls, the orchestrator's own commands, file changes, web searches and image views, a context compaction. A sub-agent is one task item of the turn, its state taken from what is said of the sub-agent and never from the end of the item that says it, and one with no word of its end when the turn ends is stopped, not left running. A sub-agent's thread speaks on the same channel: its turns, words and plan are not the conversation's, its tool calls stand under its task, and the tokens it used count to the running turn. Its plan becomes the turn's one plan item, the whole list each time it changes. The model's request for the person's input and an MCP elicitation each become one question item that `answer` releases, a request for several answers going as one card answered alike. The answer to a request that Codex marks secret goes to Codex alone: the record and the screen hold dots in its place. A message of the agent that carries questions it does not wait on becomes a question item instead of a message. A `say` during a running turn steers it (join), ending as not answered yet every input request the turn waits on (AGH-I26), and otherwise starts one, `interrupt` interrupts the turn, and token usage is reported per model call. A failed turn's error code becomes a `limit` event by AGH-C11 and only from the code: the words of the message are never read. A reroute or a warning becomes a notice, and whatever has no normal form is a debug notice, never dropped. A request of the server the client cannot answer is refused with an error, not left unanswered. The thread's id is the orchestrator session id.
- **See**: AGH-C5 · AGH-C9 · AGH-C11 · AGH-I30
- **Why**: the orchestrator already speaks a protocol with exactly the joins, questions and interrupts an adapter needs, so a sidecar would only translate it twice; the code of an error is stable where its words change.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C14 · The relay's turn token goes only into the request that opens a thread, and a new value waits for the next turn
- **Applies to**: the relay credential of an orchestrator whose connection to the relay cannot change while it runs
- **Rule**: the token is part of the configuration of the request that opens or resumes the thread — never an argument, an environment value or a log line (AGH-I22) — and until one is known the session meets no relay. A token the session already uses changes nothing while the tools turned off are the same (AGH-I30); a change of those is put on as a new token is. A different one is put at the start of the next turn by starting the server process again and resuming the same thread, never under a running turn; a `say` into a running turn joins it and restarts nothing. A new session opens its thread with its first turn, so its first token costs no restart.
- **See**: AGH-C13 · AGH-I22 · AGH-A6 · AGH-A10
- **Why**: measured on a real app-server, a resume in a live process left the first token on the relay connection; resuming a thread that had never run brought the orchestrator's own sub-agent tools back (AGH-I30, AGH-I31); and a token whose value stays the same for the session while its binding is renewed on the relay's side (AGH-A6) keeps the restart from happening at all.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-C15 · A conversation's model and effort
- **Applies to**: the model and the effort a conversation chose, when it opens and when its owner chooses again
- **Evaluation**: first matching row, top to bottom

| # | Condition | choose |
|---|---|---|
| 1 | its owner chooses again in an open conversation | what the choice names — a field it leaves out is none of the conversation's own |
| 2 | opening, and the request names a model or an effort | what it names |
| 3 | opening on the self-run loop, and the person chose a default model or effort on their account | the account's, for each field the request left out |
| 4 | on the self-run loop | none of its own: the owner's default model answers (LLM-I24) and the model's own effort applies |
| 5 | otherwise | none of its own: the deployment's adapter values apply (AGH-I38) |

- **Also**: only the person who opened the conversation chooses again, and only between turns — a choice while a turn runs is refused. An effort is none, low, medium or high; any other is refused, and so is none for Claude Code, which has no such level. On the self-run loop a model is a registered one, and one the chooser may not choose is refused (LLM-I24). On Claude Code and Codex a model is the name that orchestrator itself uses: quring holds no list of them and passes it on as given, refusing text that could be read as anything but one name, and, where the chooser's Groups list the models they may use (PID-I31), a name that is not the model name of a listed one. A name the owner's Groups stop listing after it was chosen starts no turn, saying so; it is kept, and works again once listed, until the owner names another or drops it. A model and an effort belong to the orchestrator they were chosen on: a conversation moved to another one does not take them along. The composer's chip offers the registered models on the self-run loop only; on Claude Code and Codex it offers the effort, shows a named model and drops it — the name is given to the default chat in words (SBS-C6). Reading a conversation says the model and the effort it holds on what runs it and nothing for a field it holds none of.
- **See**: AGH-I10 · AGH-I27 · AGH-I38 · LLM-I24 · PID-I31 · SBS-C6 · PTG-C2
- **Why**: the account's choice is where a person's new conversations start, not a value that overrides what they pick for one conversation; a later choice carries what the person picked below the input, so adding the account's there would undo a choice of "the model's own". A choice changed mid-turn would answer one question on two models. The account's choice names a registered model, which Claude Code and Codex do not run. Which names those two take depends on the customer's plan and changes without a release, so quring keeps no list of them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### AGH-C16 · A conversation session's orchestrator
- **Applies to**: the orchestrator a conversation session runs on, when it opens
- **Evaluation**: first matching row, top to bottom

| # | Condition | pick |
|---|---|---|
| 1 | the session is opened again — reopen, attach, or a resume of a session that already has one | the orchestrator the session record holds: the one it opened on, or the one it was last moved to; one that is not available follows AGH-A12 |
| 2 | opened by a Conversation Trigger, a schedule or a move, and the trigger holds an orchestrator; or a sub-session opened by a default chat (SBS-I3) | the trigger's; the one the opening names, else the default chat's (SBS-C6) |
| 3 | opening, and the request names an orchestrator that is available | that one |
| 4 | opening, and the request names an orchestrator that is not available | the request is refused saying why it is not |
| 5 | opening, and the person chose a default orchestrator on their account that is available | the account's |
| 6 | opening, and the deployment's default orchestrator is available | the deployment's |
| 7 | otherwise | the session is refused with one line saying what is missing — a registered model, an account, or the container sandbox |

- **Also**: an administrator decides which orchestrators the deployment connects (a registered model, an account pool), and every person chooses among the available ones for their own conversations and sets their own default. The pick is written to the session record when the session opens and read back from it every time the session runs; a conversation shows which orchestrator it runs on, and a new conversation offers the available ones only. The person who made a conversation moves it to another available orchestrator between its turns, and what runs next is given the conversation so far (AGH-I39); a move while a turn runs, by anyone else, or to one that is not available is refused saying why. The model and the effort (AGH-C15) are chosen within the picked orchestrator. On a phone (SHL-I6) one button in the composer names the model that answers, or the orchestrator while no model is named, and opens the choices of orchestrator, model, effort and sandbox together, with the Universe while the conversation is not open yet (PID-I30); on a wider screen each has its own control. A session opened without a person at the screen follows rows 2, 6 and 7.
- **See**: AGH-C15 · AGH-C17 · AGH-I39 · AGH-A8 · AGH-A12
- **Why**: the model and effort choice already has this order and a person expects the same one here; a deployment is not held to one orchestrator because some conversations need a model of its own and some need the tools of Claude Code or Codex. A phone's composer has room to write one name, and with a control for each choice none of the names could be read.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/settings/UserSettingService.java`
- **Tests**: none
<!-- /generated -->

#### AGH-C17 · The capabilities list the orchestrators a deployment can stand now
- **Applies to**: the orchestrator part of the answer to the capabilities request
- **Rule**: each orchestrator is judged alone, and the answer lists those that stand with the deployment's default, which is one of them. `native` stands when a model is registered for the deployment (LLM-I24). `claude` stands when the sandbox tier is `container` or `pod`, the wall reaches the relay and the orchestrator's provider, and the Claude pool has an account that is signed in and not paused (AGH-I32). `codex` stands on the same terms with the Codex pool. With none standing, the person is told in one line why (AGH-I25) and no session opens.
- **See**: AGH-I30 · AGH-I32 · AGH-C16 · SBX-C1
- **Why**: the screen and the pick decide from this list, so it must hold only what can run; offering one that cannot stand opens a conversation that dies at its first turn.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/OrchestratorAdapters.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionCapabilities.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### AGH-A6 · The relay token's server-side binding is renewed every turn
- **Applies to**: the token an orchestrator session meets the relay with
- **Rule**: the orchestrator is attached to the fixed relay only, and the token's server-side binding is renewed at every turn segment. A turn the orchestrator begins by itself — work it left in the background ended, or a message that joined the turn before was not read by its end — is handed no token, so the token the session stands on is bound to that turn, for the person of the turn before it and through a gate built anew. Between turns that token meets no tool and is answered 503, not 401; it is taken back when a turn stands on the next message's token or the session closes. An instance that holds a token keeps it past the token's lifetime, since a turn's length has no limit (AGH-C5); the lifetime bounds a token no instance holds. With two instances (DEP-D26) the token names the process that issued it: a relay call that lands on the other instance is handed once, with the token it came with, to that process, which holds the turn's gate, and its answer is returned as is. The hand-over waits longer than the orchestrator waits for one call, so it never ends a call one instance would have kept. A process that is gone or cannot be reached is 503 and nothing was called; one lost after it took the call is 502, because the tool may have run. The holder renews its tokens before they lapse, called or not, since the other instance reads a lapsed one as unknown. What the relay reaches for a session therefore follows the internal quvi configuration, the registered servers that person picked (their own, MSV-I6) and whether that person's consent to each is live, and can differ from one segment to the next. That change mid-session is not a bug. The internal quvi is one of those servers, not a condition: where the deployment attaches none, the relay is still where tools are met, offers no data tool, and a turn runs on the model alone. An attached server whose tool list cannot be read is met the same way for that turn — its previous list if the session has one, otherwise none of its tools — and the person is warned which server and why; the turn does not fail for it.
- **See**: AGH-I19 · AGH-C9
- **Why**: the orchestrator sees only the fixed relay, so a person's servers change without touching the orchestrator's configuration. On 2026-12-25 two turns begun by the orchestrator itself met the relay with the token of the ended turn, and every quring tool was refused with 401 until the person's next message; Claude Code reads a 401 as a wrong token in its configuration and says so to the model.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/HeldTokens.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/RelayForwardFilter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/OrchestratorBridge.java`
- **Tests**: none
<!-- /generated -->

#### AGH-A8 · The session record belongs to its orchestrator and lease
- **Applies to**: the orchestrator session record
- **Rule**: the orchestrator's record of a session is tied to that orchestrator and to the lease it was written under, so it is continued only through the same adapter on the same lease. A session moved to another orchestrator does not take that record along: the next one opens a record of its own and is handed the conversation (AGH-I39), also when it ran the session before, since its old record lacks the turns in between. When the credential moves, the record is copied or a new session starts (CNM-I17).
- **See**: AGH-C12
- **Why**: a resume on another lease finds no record and starts a new session without saying so.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### AGH-A9 · Tool calls with an unknown name are kept
- **Applies to**: tool calls in a turn's events
- **Rule**: a `toolCall` node is never dropped for a name quring-agent does not know, MCP tools included; the tool history keeps it.
- **Why**: when unknown tools were discarded, the agent's calls through an MCP server left zero entries in the history and whether it ran could not be seen (2026-09-22).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-A10 · A codex session's orchestrator session id exists from its first turn
- **Applies to**: the orchestrator session id of a session the codex adapter opens without one
- **Rule**: the id is the thread's, and the thread is opened by the first turn, so it is known when the first `say` has returned and not when the session opens; a session opened with an id has it from the start, unless the record of that id is not there: it then opens a new thread the same way (AGH-I39). Whoever stores the id stores it after the first `say`.
- **See**: AGH-C14
- **Why**: opening the thread earlier would need the relay's token, which is not known yet (AGH-C14).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-A11 · The self-run loop's model failure is a failure line, not a `limit` event
- **Applies to**: a self-run loop turn whose model call fails
- **Rule**: the turn shows a failure line (AGH-I25) and emits no `limit` event; AGH-I16 and AGH-C11 bind the adapters that run an orchestrator's process.
- **See**: AGH-I16 · AGH-C11 · AGH-I25
- **Why**: the loop calls the provider itself and knows the failure's class, so nothing is hidden in an exit or in prose; it holds no lease to give back, and a second line for the same failure would tell the person the same thing twice.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AGH-A12 · A person's default orchestrator moves only the sessions opened after it
- **Applies to**: a session already open when the person's or the deployment's default orchestrator changes
- **Rule**: a default changed later reaches only the next session; an open one stays on its orchestrator until its person moves it (AGH-C16). The one exception is an orchestrator that is no longer available (AGH-C17 — its pool is empty, no model is registered, or the tier moved to `none`): before its next turn the session is moved to the one a new session would open on (AGH-C16 rows 5 and 6), the turn begins with one warning line naming the one that is not available and the one that carries on, and the session stays there. With none available the person is told which is missing. A limit on an account (AGH-I16) is not unavailability and moves nothing.
- **See**: AGH-C16 · AGH-I32 · AGH-I39
- **Why**: a conversation that stops because of what runs it makes the person carry their context to a new one by hand; since the conversation is handed over, going on elsewhere loses nothing, and the line keeps the change from being silent.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **The patterns of outage detection, false-positive discrimination, the outage kind taxonomy and the alert throttle**: `error_notification`.
- **How a provider is called** — URL reading, wire, headers and body, retry and failure classes: `llm_provider`. The self-run loop follows it (AGH-I24). This spec owns only the adapter's obligation to emit the `limit` event (AGH-I16).
- **The sandbox's lifetime, mounts and recreation**: not this spec's (ADR qp0028, ADR qp0048; memory ceiling ADR qp0173); session and credential persistence are `conversation_model`'s.
- **How Claude is invoked** — its permission model, flags, one-shot calls, session commands and in-sandbox mechanics, and the rules that rest on its vendor's terms of service: the Claude adapter (`claude_agent_harness`).
- **An MCP server's elicitation**: every MCP server is met through the relay, which turns an elicitation into a confirmation; the relay owns it, and the question card's limits are the screen's (CCH-I42).
- **Where the sidecar runs** — a process beside the agent or inside a sandbox, and what that sandbox allows: the sandbox tier (`sandbox`). The adapter only needs the channel.
- **Which credential a session runs on** — selection, pinning policy, assignability and the automatic move off a nearly full account: the account pool (`claude_agent_harness` I18·I21).
