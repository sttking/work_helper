# Observability (always-on slow signals) — Business Intent

> ID prefix: OBS
> Related: `config_binding.md` (tier of the threshold keys), `trace.md` (log correlation IDs),
>   `/deploy-tuning` skill §8 (JVM arguments)

## 1. Purpose / Why

When slowness is reported, the question is **which segment is slow**: the app, the DB, or outside
the process (another service, a JVM pause). One deployment's admin page slowed down because of DB load
from its external integration tests; with no always-on segment signal, half a day went to guessing
among quvi-data app / admin DB load / DB server. The utterance pipeline's segment timings cover only the
utterance path, not admin pages or APIs. So this spec fixes **which signals are always on and let the
incident's log alone split the segments**.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| emit | Write one signal line to the application log. |
| attribute | Name the cause segment from one request line. |
| look next | The signal or place to check after attributing. |
| push | Send an app's own log lines to the ring of the server whose lookups read them: web_quvi to quvi-data's, quring-web to quring-agent's. |
| mask | Replace a secret value in a line with `***` in what a lookup returns. |

### Other terms

- **Signal**: one log line per event over its threshold; not full instrumentation. A bare "signal"
  here is only this latency signal — not `suggestion.md`'s signal (a mark a person leaves on an answer
  in their own work), nor the Trace list's Signals column.
- **Threshold**: the bound below which nothing is emitted; deployments adjust it (tier L2 in
  `config_binding.md`).
- **Ring**: the bounded in-memory store of recent log events a quvi-data process keeps per log source; the Slow Log screen
  and GetLog read it, and only a System Admin may: the ring holds one JVM's lines for every Universe, and an event carries
  no Universe to narrow by. The events of web_quvi reach it through push. quring keeps a ring of its own (OBS-I13): quvi-data
  holds no line of quring's.
- **Log source**: a source pre-registered in the operating configuration as `(logical name, transport, description)`; the
  transport is `SELF` (this process's own ring) or `PUSH` (a ring the other side pushes into quvi-data). The agent calls a
  source by its logical name only (OBS-I16).
- **Operator tools**: the tools an agent works the product with. Those that only read the running product itself — its log,
  its turns, its state — and change nothing are quvi-data's GetLog, ListWorkflows and GetWorkflowTrace, and quring's
  GetAgentLog, ListAgentWorkflows, GetAgentWorkflowTrace and GetAgentStatus. Each belongs to the server that holds
  what it reads.

## 3. Invariants

#### OBS-I1 · The six signals are on by default
- **Applies to**: the signals of OBS-C1
- **Rule**: on by default.
- **Why**: incidents come unannounced, and a signal turned on then says nothing until the problem
  recurs, as in §1.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/entrypoint.sh`
- **Tests**: none
<!-- /generated -->

#### OBS-I2 · Only events over the threshold
- **When**: an event a signal measures ends
- **If all**:
  - its time exceeds that signal's threshold
- **Then**: emit it. Threshold 0 emits every event.
- **Otherwise**: emit nothing
- **Also**: while tracing a cause, lower the threshold, then restore the default. Keys (tier L2, in
  milliseconds; env `QUVI_SLOW_LOG_*` and `WEB_QUVI_SLOW_LOG_*`) and defaults:

| Signal | Key | Default |
|---|---|---|
| request | quvi-data `app.slow-log.request-threshold-ms` · web_quvi `web-quvi.slow-log.request-threshold-ms` | 3000 |
| query | `app.slow-log.query-threshold-ms` | 1000 |
| connection acquire | `app.slow-log.acquire-threshold-ms` | 100 |
| delegation | `web-quvi.slow-log.delegation-threshold-ms` | 2000 |
| introspection | `app.slow-log.introspection-threshold-ms` | 1000 |

- **See**: OBS-A5 (requests and calls that are never measured events)
- **Why**: full logging gets turned off for its normal-time volume, and an off signal does not exist.

<!-- generated: spec-links — do not edit -->
- **Code**: `InformationSchemaService#traced` · `ObservedDataSource#afterAcquire` · `SlowRequestFilter#logIfSlow`
- **Tests**: `InformationSchemaServiceTest` · `ObservedDataSourceTest`
<!-- /generated -->

#### OBS-I3 · A request line carries the total and the sub-segment sums
- **Applies to**: every request signal line
- **Rule**: total time and the sub-segment sums (OBS-C2) are on the same line.
- **Why**: a total alone says no more than "it's slow"; the ratio splits.

<!-- generated: spec-links — do not edit -->
- **Code**: `RequestDbStats` · `quvi-data/src/main/java/com/daquv/quvi/config/filter/SlowRequestFilter.java`
- **Tests**: none
<!-- /generated -->

#### OBS-I4 · Signals are plain application log
- **Applies to**: every signal
- **Rule**: no separate collection path.
- **Why**: riding the existing log pipeline (quvi-data's in-process ring → GetLog; web_quvi → push to
  quvi-data) and its correlation-ID stamping lets lines join, and air-gapped deployments get no new
  infrastructure.

<!-- generated: spec-links — do not edit -->
- **Code**: `RingBufferLogAppender` · `quvi-data/src/main/resources/logback-spring.xml`
- **Tests**: none
<!-- /generated -->

#### OBS-I5 · Collecting signals adds no dependency
- **Applies to**: quvi-data and web_quvi
- **Rule**: no dependency is added for signals.
- **Why**: neither app has a metric stack; adding one is itself a deployment and security review
  item, for only six numbers.

<!-- generated: spec-links — do not edit -->
- **Code**: `ObservedDataSource` · `ObservedDataSourceBeanPostProcessor` · `quvi-data/pom.xml`
- **Tests**: none
<!-- /generated -->

#### OBS-I6 · No query or acquire signals during startup
- **When**: the app is starting
- **Rule**: query and connection-acquire signals are not emitted until startup ends.
- **Why**: schema migration exceeds thresholds even when healthy; hundreds of lines per startup would
  bury the operating signals.

<!-- generated: spec-links — do not edit -->
- **Code**: `ObservedDataSource#afterAcquire` · `ObservedDataSource#arm` · `SlowLogStartupGate`
- **Tests**: `ObservedDataSourceTest`
<!-- /generated -->

## 4. Contracts — the six signals and the discrimination table

#### OBS-C1 · The six signals
- **Applies to**: quvi-data and web_quvi
- **Rule**:

| Signal | Measures | Where |
|---|---|---|
| request | one HTTP request: total + sub-segment sums | both (`SLOW REQUEST`) |
| query | one app DB query's execution | quvi-data (`SLOW QUERY`) |
| connection acquire | wait for a pool connection | quvi-data (`SLOW ACQUIRE`) |
| delegation | one delegation call to quvi-data | web_quvi (`SLOW DELEGATION`) |
| introspection | one customer DB table or column list lookup | quvi-data (`SLOW INTROSPECTION`) |
| GC | one GC pause | both (JVM `-Xlog:gc`, stdout) |

- **Why**: §1's segments, each with its own number.

<!-- generated: spec-links — do not edit -->
- **Code**: `InformationSchemaService#traced` · `ObservedDataSource` · `quvi-data/src/main/java/com/daquv/quvi/config/filter/SlowRequestFilter.java`
- **Tests**: `InformationSchemaServiceTest` · `ObservedDataSourceTest`
<!-- /generated -->

#### OBS-C2 · Sub-segments differ by app (intended)
- **Applies to**: the request line's sub-segments
- **Rule**: quvi-data's are the DB: query count, cumulative time, slowest query, acquire wait. web_quvi's
  are quvi-data delegation calls: count, cumulative time, slowest call. So a delegation call shows twice:
  in the sums ("where in this request") and, over its own separate threshold, as its own signal
  ("which call").
- **Why**: web_quvi never attaches to a DB.

<!-- generated: spec-links — do not edit -->
- **Code**: `RequestDbStats`
- **Tests**: none
<!-- /generated -->

#### OBS-C3 · Discrimination table
- **Applies to**: one request signal line
- **Evaluation**: decide: first matching row, top to bottom / every matching row

| # | Condition | attribute | look next |
|---|---|---|---|
| 1 | db time is most of the total | DB | which SQL: query signals at that time |
| 2 | query count in the hundreds | N+1 (app) | that endpoint's read path |
| 3 | db and acquire small, total large | app | GC signal at that time, first |
| 4 | only acquire wait large | pool exhaustion **or** DB server | pool size / DB server load |
| 5 | (web_quvi) quvi-data sum is most of the total | outside this process | quvi-data request signals at that time |
| 6 | otherwise | decide: none / app | — |

- **See**: OBS-A2
- **Why**: the ratio inside one line splits the segment (OBS-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/java/com/daquv/quvi/config/filter/SlowRequestFilter.java`
- **Tests**: none
<!-- /generated -->

#### OBS-C4 · Correlation follows each app's log stamp
- **Applies to**: every signal line
- **Rule**: a line takes its app's log stamp as is (`trace.md`). quvi-data renders the session and
  workflow IDs, then the request ID; web_quvi renders the request ID. Off the utterance path (admin,
  CRUD) the request ID is the only key, and it is the error ID a person sees (SS-I8). The Slow Log
  screen reads only the first stamp, so on it one request's request and query lines join by
  **thread name + time**.
- **Why**: OBS-I4; signals stamp nothing of their own.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `SlowEventReaderTest`
<!-- /generated -->

#### OBS-C5 · Three lookup surfaces; stdout is canonical
- **Applies to**: reading signals
- **Rule**:

| Surface | Shows | Use |
|---|---|---|
| container stdout (`docker logs` / host log file) | all six | **canonical**; post-incident, after restarts |
| Slow Log screen | five (no GC) and the ERROR-level lines (OBS-I9), what the ring holds | what is slow or failing right now |
| `GetLog` | five (no GC), the ERROR-level lines and every other line, what the ring holds | lookup and grep in an operator conversation; the Slow Log screen's question asked of the tool (UX-I20) |
| `GetLog` view slowEvents | what the Slow Log screen lists, one source at a time: its five and its ERROR-level lines, newest first, with how many lines every source holds now | the same list the screen draws, to the same person (a System Admin alone), cut to a share of the model window and read on |

- **Why**: the other two are conveniences over one ring (OBS-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `GetLogHandler` · `SlowEventReader` · `quvi-data/entrypoint.sh`
- **Tests**: `GetLogSlowEventsTest` · `SlowEventReaderTest`
<!-- /generated -->

#### OBS-C6 · GetLog reads the process log of a registered source
- **Applies to**: GetLog and log source configuration
- **Rule**:
  - GetLog reads a registered source's process log through a shell-like command; the source is required, since listing
    sources is a different question with a different result (UX-I5). Logs are gathered without a shared filesystem, by
    in-process ring or push receipt (multi-host premise).
  - each source is pre-registered as `(logical name, transport, description)`, transport ∈ {`SELF`, `PUSH`}: multi-host
    rules out a shared filesystem, and each source uses only the open network direction (SELF = its own ring, PUSH = the
    other side pushes to quvi-data). Both are read from quvi-data's in-process ring.
  - the agent does not receive the source list in the system prompt; the tool schema holds the source names as a fixed
    value list, and the argument's description says what each source logs.
  - the command set is as wide as reading a log by habit needs — filtering with context lines, counting, extracting
    matches, sorting, counting runs, cutting fields, substitution. A command or option outside it is rejected with the
    list of what is available, and one run has a time budget, so a pattern that never finishes is cut.
  - the concrete registration mechanism (config key format, dynamic registration API) is
    implementation. The invariant is OBS-I16.
- **See**: OBS-I16 · OBS-C5
- **Why**: sources are a few the product sets — `SELF` is its own log, and `PUSH` needs a pusher, of which web_quvi
  is today the only one. Operators do not extend the list with a config line, so carrying it in the prompt saves one list
  call at the cost of tokens in every conversation that never reads logs; for the same reason the names sit in the schema
  as product-set values. The command set is not what keeps the tool safe — interpreting the source's lines inside the JVM
  is (OBS-I16), so no option can reach a process, file or the environment — which is why the set follows what agents
  use instead of what was built first.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetLogHandler` · `LogCommandInterpreter` · `LogSourceService` · `quvi-data/src/main/resources/application.yml`
- **Tests**: `GetLogSchemaNamesEveryLogSourceTest` · `LogCommandInterpreterTest` · `LogSourceServiceTest`
<!-- /generated -->

#### OBS-I7 · Lookup surfaces store nothing
- **Applies to**: the Slow Log screen and GetLog
- **Rule**: both read the same in-memory ring; no new table, time series or retention policy.
- **Why**: storage brings retention, capacity and cleanup, whose value stdout gives for free.

<!-- generated: spec-links — do not edit -->
- **Code**: `LogRingBuffer` · `LogSourceService` · `SlowEventReader`
- **Tests**: `SlowEventReaderTest`
<!-- /generated -->

#### OBS-I8 · Each lookup surface states its range and empty sources
- **Applies to**: the Slow Log screen and GetLog
- **Rule**: each says it shows what the ring holds, and, per source it reads, whether that source's ring is empty.
  GetLog says so whatever its command matched.
- **Why**: else "no events" and "ring empty" look alike, and a quiet screen after a restart reads as
  "no problem". web_quvi lines enter the ring only if the deployment turns on web_quvi's log push, so
  a source empty forever would hide in "no events". GetLog answers the screen's question as a tool (UX-I20), and a
  grep with no hits on an empty ring would read as "nothing slow" the same way.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetLogHandler` · `LogSourceService#read` · `SlowEventReader#sources`
- **Tests**: `LogSourceServiceTest`
<!-- /generated -->

#### OBS-I9 · ERROR lines are a second view of the same ring
- **Applies to**: the Slow Log screen's signal filter
- **Rule**: choosing `ERROR 로그` shows the log lines at ERROR level instead of the signals, from the same ring and
  fetched apart from them, so neither pushes the other out of the count limit. A line carrying an exception shows its
  first line, and can show its raw text, stack included, up to 4000 characters. Whoever sees the Slow
  Log sees these lines; no further role is needed.
- **See**: OBS-I7 · SS-I8
- **Why**: a failure's error ID leads to its ERROR line, and without this view following it needs access to the host's
  logs. The cap keeps one runaway stack from flooding the screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlowEventReader#parseError` · `SlowEventReader#recentErrors` · `SlowLogController`
- **Tests**: `SlowEventReaderTest`
<!-- /generated -->

#### OBS-I10 · A ring entry is one log event, its root cause first
- **Applies to**: every log event quvi-data or web_quvi puts into the ring
- **Rule**: one entry holds one log event. An event carrying an exception continues with the root cause first, at most
  ten frames of each exception, then the exceptions that wrapped it. An entry is cut from its end at 4000 characters;
  web_quvi cuts it before it queues the event for push, and quvi-data again when it stores it. stdout keeps the full stack.
- **See**: OBS-C5 · OBS-I9
- **Why**: lookups match and count events, so one failure is one hit and its header line stays with its stack. Written
  outermost first, the cut fell on the root cause — the part a reader needs. stdout is canonical (OBS-C5), so the ring
  can hold a summary.

<!-- generated: spec-links — do not edit -->
- **Code**: `LogRingBuffer#capped` · `RingBufferLogAppender`
- **Tests**: `RingBufferLogAppenderTest`
<!-- /generated -->

#### OBS-I11 · The ring and the push queue are bounded in count and in size
- **Applies to**: each source's ring, and web_quvi's queue of events waiting to be pushed
- **Rule**: each holds at most a set number of entries and a set total of characters, whichever is reached first. A full
  ring drops its oldest entries; a full push queue drops the new event. The ring's two limits are deployment settings.
- **See**: OBS-I10
- **Why**: a limit on count alone let a run of large events (long SQL, deep stacks) pin count × 4000 characters of heap.
  The queue drops the new event because log push is telemetry: retrying would feed failures back into the queue.

<!-- generated: spec-links — do not edit -->
- **Code**: `LogRingBuffer` · `LogSourceProperties`
- **Tests**: `LogRingBufferTest`
<!-- /generated -->

#### OBS-I12 · A log read never returns a secret value
- **Applies to**: the Slow Log screen and GetLog, for every source, and GetAgentLog for quring's (OBS-I13)
- **Rule**: a value in a line that is a secret (a token, password, key, credential or a sign-in secret inside an address)
  comes back replaced by `***`, whichever app wrote the line. The replacement happens before a command or filter looks at the
  lines, so a search cannot recover the value. A number that only sits near such a word (a token count) is not a secret and
  stays.
- **Why**: the ring holds what any app logged, and the operator agent reads it into a model conversation. A secret that reached a
  line by mistake must not leave with the lookup; stdout stays the full record for the host's own people.

<!-- generated: spec-links — do not edit -->
- **Code**: `LogSecretMasker` · `LogSourceService#read` · `SlowEventReader`
- **Tests**: `LogSecretMaskerTest`
<!-- /generated -->

#### OBS-I13 · quring operates itself with tools of its own
- **Applies to**: quring-agent's operator tools — GetAgentLog, ListAgentWorkflows, GetAgentWorkflowTrace, GetAgentStatus — and the push of quring-web's log
- **Rule**: quring's log, its turn history and its operating state are read by tools that live in quring-agent, offered like its other
  quring-only tools (`orchestrator_adapter.md`), to a System Admin's turn alone and checked again at every call.
  - **Log** — GetAgentLog reads the sources `agent` (this server's own ring) and `web` (the lines quring-web pushes to this server). It follows GetLog's
    rules: a source name, a filter command run over the lines oldest first, one entry per log event with an exception root cause first
    (OBS-I10), a bounded ring (OBS-I11), `heldEvents` that tells an empty ring from a command that matched nothing (OBS-I8), and a
    secret masked before the command looks at the line (OBS-I12).
  - **Turns** — ListAgentWorkflows and GetAgentWorkflowTrace do what ListWorkflows and GetWorkflowTrace do for quvi-data's turns, over
    `quring_workflow` and its nodes: find turns by time, person, conversation, state and whether they failed, newest first, an
    error spike over the same window and threshold; open one turn as coordinates, a step index, its failures and the log lines of
    that turn. No question, prompt, answer or tool result body is in them. Their history outlives a restart.
  - **State** — GetAgentStatus reads, when asked, what the operator used to read from the container log: whether a model and a default are
    registered, which registered MCP Servers answer, whether the License serves, how many turns failed lately, what each ring holds,
    and how near the server's processes and threads are to their limit. Nearing it — from 70%, and again from 90% — is also written to the log
    before it is reached, since at the limit no conversation opens to ask in.
  - **quring-web** pushes its own lines to quring-agent's intake with a key the two quring servers share, and to nobody else. Without the key the intake is closed and
    nothing is built or sent. A batch that cannot be sent is dropped, nothing waits for it, and the failure is written once per outage.
- **Otherwise**: quvi-data is not asked. It keeps no source named for quring, accepts no push from quring, and its GetLog, ListWorkflows and GetWorkflowTrace read quvi-data's own
  and web_quvi's.
- **See**: OBS-I4 · OBS-I7 · OBS-I8 · OBS-I10 · OBS-I11 · OBS-I12 · AGH-I31
- **Why**: quvi-data is a data server with no LLM; the conversation, its turns and its log belong to quring, so the tool that reads them
  belongs there too. Putting quring's log and turns into quvi-data's ring, where the tools already stood, gave quvi-data a
  second product's lines and a call key the quring process had to hold. What the operator sees in one list of tools is how a person meets
  it, not where the tool lives: GetAgentLog beside GetLog costs a name, and the two names differ so that an attached quvi-data is
  not shadowed by quring's own tool of the same name.

<!-- generated: spec-links — do not edit -->
- **Code**: `docker-compose.quring.yml` · `quvi-agent/src/main/java/com/daquv/quviagent/ops/GetAgentLogTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/ops/GetAgentStatusTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/ops/GetAgentWorkflowTraceTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/ops/ListAgentWorkflowsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/ops/LogIngestController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/ops/OperationTools.java` · `quvi-web/src/main/java/com/daquv/quviweb/logship/LogPusher.java`
- **Tests**: `QuviDataKeepsNoQuringLogTest`
<!-- /generated -->

#### OBS-I14 · A failed quring turn leaves one event in the ring and its kind in the turn record
- **When**: a quring turn ends in failure, or ends with the answer that no model is registered
- **Then**: quring-agent is to emit one `TURN FAILED` event carrying the turn's workflow, session, the person who asked, the kind of
  failure (`crash`, `llm`, `loop`, `no-model`) and its root cause first, and to write the kind into the turn's record. The event carries no
  question, prompt, answer or tool result (DM-I6).
- **Otherwise**: a turn that completed or was interrupted writes none.
- **See**: OBS-I10 · OBS-I13
- **Why**: a turn that died for want of a registered model was visible only in the container log. With the event in the ring and the
  kind in the record, GetAgentLog answers "which turns failed, for whom, why" while the ring holds it, and ListAgentWorkflows answers
  it after a restart, where only the kind is left: the ring is bounded, empties on restart and is per instance (OBS-A4), so the
  cause text is not a record. A turn that answered that no model is registered is completed as a turn and failed as work, hence
  the kind rather than the status.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/WorkflowRecords.java`
- **Tests**: none
<!-- /generated -->

#### OBS-I16 · Log sources are pre-registered config only; there is no free filesystem browsing
- **Applies to**: every log access by an agent through the operator tools
- **Rule**: the agent calls only by the logical name of a pre-registered `(logical name, transport, description)`
  triplet, through a shell-like command whose allowlisted commands the JVM interprets — no real shell or process runs.
  Physical location (file path, host) is not exposed, and there is no filesystem access at all: transport is `SELF` (own
  process's in-memory ring) or `PUSH` (a ring the other side pushes into quvi-data). No tool for glob search, directory
  reading, arbitrary file-path reading or arbitrary command execution is exposed. The concrete registration mechanism is
  implementation.
- **See**: OBS-C6 · OBS-A6
- **Why**: free filesystem browsing risks (a) reading sensitive files by a wrong path, (b) portability, since log paths
  differ by container and environment, and (c) context blowup from repeating path discovery every time. Allowing only
  operator-registered source names wins on safety, portability and ergonomics.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetLogHandler` · `LogCommandInterpreter` · `LogSourceProperties` · `LogSourceService`
- **Tests**: `LogCommandInterpreterTest` · `LogSourceServiceTest`
<!-- /generated -->

## 5. Intended asymmetries

#### OBS-A1 · Which DB calls a signal covers
- **Applies to**: a DB call by quvi-data
- **Evaluation**: first matching row, top to bottom

| # | Condition | emit |
|---|---|---|
| 1 | a query to the app's own DB | query signal |
| 2 | a customer DB table or column list lookup | introspection signal (OBS-I1, OBS-I2; at threshold 0 every call, so counts show) |
| 3 | otherwise | none (customer DB queries) |

- **Why**: the utterance pipeline times customer DB queries in its own segments, and two
  measurements would make two copies of one number. Introspection runs on admin paths (Semantic Layer
  import, list screens) the pipeline does not time, so no copy arises; on some customer accounts one
  whole-schema lookup takes minutes depending on permissions (Semantic Layer import, 2026-09).

<!-- generated: spec-links — do not edit -->
- **Code**: `InformationSchemaService#traced` · `ObservedDataSource` · `ObservedDataSourceBeanPostProcessor`
- **Tests**: `InformationSchemaServiceTest` · `ObservedDataSourceTest`
<!-- /generated -->

#### OBS-A2 · Async sub-segment sums are not guaranteed
- **Applies to**: work a request triggers
- **Rule**: work submitted from the request thread is summed; work on a thread with no accumulator
  binding (scheduler, a reactive chain subscribed elsewhere) is not. The **total stays exact, only the
  sums look near 0**, and OBS-C3 reads "app": when such a path is suspected, read its query and
  delegation signals too.
- **Why**: so a near-0 sum is not taken as proof the app is slow.

<!-- generated: spec-links — do not edit -->
- **Code**: `RequestDbStats` · `ThreadContextTaskDecorator#decorate`
- **Tests**: `AsyncRequestExecutorCarriesRequestTest`
<!-- /generated -->

#### OBS-A3 · GC is not visible on the web
- **Applies to**: the GC signal
- **Rule**: the JVM writes it to stdout, outside the application log pipeline (ring → GetLog, Slow Log
  screen). Accepted.
- **Why**: raising it would need the app to poll JVM GC stats and re-log them, but GC is the last
  signal OBS-C3 reaches, when one reads server logs anyway.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/entrypoint.sh` · `script/deploy/run-jar.sh`
- **Tests**: none
<!-- /generated -->

#### OBS-A4 · GetLog reads one quvi-data instance's ring
- **Applies to**: GetLog where several quvi-data instances run
- **Rule**: each instance keeps its own ring. GetLog reads the ring of the instance that answered and names that
  instance; web_quvi's events are in the ring of whichever instance received their push. No lookup merges instances.
- **Why**: merging needs shared storage, which OBS-I7 rules out; naming the instance keeps a partial view from passing
  for the whole.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetLogHandler` · `InstanceIdProvider` · `LogSourceService#read`
- **Tests**: none
<!-- /generated -->

#### OBS-A5 · Long-lived streams and static resources are not measured events
- **Applies to**: an HTTP request quvi-data or web_quvi serves, and a call web_quvi makes to quvi-data
- **Evaluation**: first matching row, top to bottom

| # | Condition | emit |
|---|---|---|
| 1 | a request whose response is an event stream (`text/event-stream`), in either app | no request signal, at any threshold |
| 2 | a web_quvi request for a static resource (scripts, styles, images, i18n bundles, favicon) | no request signal, at any threshold |
| 3 | a stream connection web_quvi holds open to quvi-data (event stream: MCP Server, Chat) | no delegation signal, and nothing added to the request line's delegation sums |
| 4 | otherwise | per OBS-I2 |

- **See**: OBS-I2 · OBS-C1 · OBS-C2
- **Why**: a stream stays open as long as its client keeps it (a browser tab, an MCP client), so its life is not
  latency; emitted, its close would put one false slow line per connection into the Slow Log at any threshold.
  A static resource is a file web_quvi serves with no call to quvi-data, so its line has no sub-segment to split, and at
  threshold 0 every page load would add dozens of lines. Threshold 0 therefore means every measured event, not every request. The short calls beside a stream
  (MCP messages) are ordinary delegation calls and stay signals.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/java/com/daquv/quvi/config/filter/SlowRequestFilter.java`
- **Tests**: `SlowRequestFilterTest`
<!-- /generated -->

#### OBS-A6 · The agent sees a log source's logical name, never its physical location
- **Applies to**: what the agent sees of a registered log source
- **Rule**: of the registered `(name, transport, description)`, the agent sees only the name (in GetLog's schema)
  and what the source logs (in that argument's description). Transport and URL stay apart; the service maps the logical
  name to the read method.
- **See**: OBS-I16 · OBS-C6
- **Why**: (a) an agent that learns locations can try to infer unregistered sources, so exposure is minimal; (b) location
  and transport are deployment detail, so seeing them would make the agent's view environment-dependent, while logical
  names are environment-free. What the agent can do already forbids arbitrary locations: SELF and PUSH are both in-memory
  rings (OBS-I16).

<!-- generated: spec-links — do not edit -->
- **Code**: `GetLogHandler` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

metric time series and storage, dashboards, alerts; request sampling; measuring heap usage (beyond
what the GC signal answers).

- **Dynamic log source addition and operator self-service**: static configuration today. A mechanism for operators to add
  sources at runtime is undecided; when it comes, the tool schema's fixed source-name list must change with it (OBS-C6).

## Appendix

### Open questions

- **OBS-C3**: rows overlap (many queries also raise db time). Read first match in order, or every
  match? And what does a line matching no row attribute to?
- **Dynamic log source addition (OBS-C6)**: can a new log source be added at runtime? Only through application
  configuration, or a runtime API too?
