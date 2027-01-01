# tas61n. A claude outage is read at one exit after the run, from stdout and stderr — not by a stderr line watcher — Decision Record

> Date: 2026-08-03
> Affects: `../spec/claude_agent_harness.md` (I16) · `../spec/error_notification.md` (I16) · `server/src/common/{ErrorNotificationService,ClaudeOutageDetector}.ts` (`checkClaudeOutage`) · every claude call site
> Written 2026-10-01 from the spec §2 that #606 deleted (#608); the decision is older than this record.

## 0. Summary / TL;DR

**claude reports a 529 overload, a subscription limit, a 429 or an expired login as a normal exit plus a line of
text.** No exception and no exit≠0, so a call site's error handling never sees it: the run just looks like an empty
answer or a missing verdict. The outage is therefore read from the output, **at one common exit,
`checkClaudeOutage(label, slot, stdout, stderr)`, called once right after each run.** The call site's only
duty is that one line.

It took three steps to get there:
- **2026-08-03.** A detector matched each stderr line of exploration and PR editing as it drained.
- **2026-08-12.** That detector had never fired, because the stream-json paths put the outage text in stdout. It
  became one exit that reads both streams, at every call site.
- **2026-08-13.** The per-line stderr watcher was removed. Most of what it sent were false positives, and it caught
  nothing the exit missed.

## 1. Context

All numbers below are measured, read from prod logs by the commits named. The code was Java then. The names here
are the TypeScript port's.

- **2026-07-30: nothing was notified.** Five or more `API Error: 529 Overloaded` and two `You've hit your session
  limit` reached the logs, and none of them raised an alert (`debefb13`). Gateway review and backporting failed with
  no stated cause (`1c17b738`).
- **2026-08-03 (`debefb13`).** `ClaudeOutageDetector` was added to the stderr drain of exploration and PR editing. It
  matched each line as it arrived. The other claude call sites had no detection at all.
- **2026-08-12 (`1c17b738`): the detector had never fired.** `pr.sh` and `explore.sh` run claude with
  `--output-format stream-json`. On those paths the limit and overload text goes inside the JSON on stdout, and
  stderr gets none of it. Across all prod logs, which keep every stderr line at DEBUG, `hit your session limit`
  occurred 0 times. The fix had two parts:
  - the detector reads a whole output blob, stdout included;
  - one exit was attached to all 10 claude call sites of the day (counted off the code in that commit).
- **2026-08-13 (`fdf11bf2`): the stderr watcher sent false alerts.** `explore.sh` and `pr.sh` echoed the assembled
  query back on stderr, and the query carries `<이전 대화>`. A limit line recorded in a past turn therefore matched
  again on every later turn.
  - **11 of 17 deliveries** were this false positive.
  - A normally completed exploration (rc=0) raised a limit alert **2 seconds after it started**. The removal
    commit's code comment counts four such runs.
  - The watcher caught **0** real outages on its own. All **6** real ones were caught by the exit reading the
    response body.

## 2. Decision

1. **One exit, after the run.** `ErrorNotificationService.checkClaudeOutage(where, slot, ...outputs)` reads the
   finished output line by line. On a match it marks the slot (ADR [qp0003](qp0003-claude-account-slots.md)), sends an
   admin notification unless it is inside the analyst's run, and returns the outage kind.
   - It returns the kind whether or not a notification went out. The call site uses that value for retry decisions
     (gateway review), so it never runs a detector of its own.
   - The patterns, the prose and quotation discrimination, the kind scheme, the notification source fixed to the
     kind, and the throttle window are `error_notification.md` I16's business. This record does not decide them.
2. **Every call site hands over stdout and stderr, right after the run.** If stdout went to a file, the call site
   hands over that log's tail instead.
   - The exit, not the call site, decides what an outage line is. A call site does not have to know which stream
     its path writes to.
3. **No detector watches stderr line by line while the run is going.** Every stderr drain only logs. A run that hits
   an outage ends with that text, so the exit sees it at the end of the same run.

`CLAUDE.md`'s code rule ("must always attach `errorNotificationService.checkClaudeOutage(…)` … Do not add a new
stderr line watcher") is this decision. ADR [qp0159](qp0159-every-headless-call-goes-through-the-sdk-runner.md) (4)
keeps the runner's stdout readable for it.

## 3. Alternatives

- **Detect at each call site.** This is the state before 2026-08-12: two sites had a detector and eight had
  nothing. A detector at every site would also copy the false-positive discrimination at every site, and the copies
  would drift apart. That is also why the exit returns the kind instead of letting a site look again.
- **The real-time stderr line watcher (2026-08-03 to 2026-08-13).** It had two problems:
  - it was blind on the stream-json paths;
  - on the paths that echo the query, it read the scripts' own input back as an outage.

  Its one advantage was alerting before the run ends. That bought nothing: it raised 0 real alerts the exit missed.
- **Keep the watcher next to the exit** (both ran from 2026-08-12 to 2026-08-13). The exit already caught 6 of 6.
  The watcher added only its false positives, and a false positive calls a person every time.
- **Trust the exception or the exit code.** This was the state before 2026-08-03, and it was the gap that left
  2026-07-30 unnotified.

## 4. Consequences

- **New code that calls claude carries one line.** That line takes a slot and hands over the output. An omitted
  line fails silently, as on 2026-07-30, so the rule sits in `CLAUDE.md` and in spec I16, not only here.
- **An outage is reported when the run ends, not while it runs.** "A 529 appeared on stderr and no alert came
  straight away" is the design.
- **"Both streams" has since gained exceptions, recorded in `claude_agent_harness.md` I16:**
  - `pr.sh` and the conversation's agent session hand only the response body. Their stderr quotes past conversation
    or the session's own log, and their outage text is only in stdout.
  - The error analyst's run does not take the exit at all (decided 2026-09-11).
- **The conversation turn reads the detector once outside the exit.** `OrchestratorTurnService` calls
  `ClaudeOutageDetector.detectIn` on a failed turn's answer, but only to hold back the generic `chat/turn` failure
  alert when the answer is an outage. It sends nothing for the outage itself, and it uses the same detector, so the
  discrimination still exists once.
