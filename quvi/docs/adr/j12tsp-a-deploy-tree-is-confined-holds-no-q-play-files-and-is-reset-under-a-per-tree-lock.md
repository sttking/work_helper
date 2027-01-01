# j12tsp. A deploy tree named in chat is confined below deploy-base, holds none of q-play's own files and is reset under a per-tree lock whose wait depends on who waits; claude's stream-json is read from stdout — Decision Record

> Date: 2026-04-22
> Affects: `../spec/code_exploration.md` (I3 · I5 · I8 · §3 overlay) · `../spec/claude_agent_harness.md` (the shared parser) · `server/src/common/DeployDirectoryService.ts` · `server/src/modules/deploy/DeployRepoSyncService.ts` · `server/src/config/deploy.properties.ts` (`sync-webhook-lock-timeout`) · `server/src/modules/deploy/DeployInfoService.ts` · `server/src/modules/claude/ClaudeStreamJson.ts`
> Written 2026-10-01 from the spec §2 that #606 deleted (#608); the decision is older than this record.

## 0. Summary / TL;DR

q-play keeps quvi deployments on disk as `<deploy-base>/<project>/<version>`, and people name them by typing a project
and a version. Four rules came out of reading those trees from chat:

- **The typed names are a path traversal surface, so every resolved path is confined below deploy-base.** The project
  is one path component. The version may have several (`release/3.0`) but never `..` or a backslash.
- **q-play's own instructions for a deployment live outside the deploy tree** (`<overlay-base>/<project>/<version>.md`),
  because a sync's `reset --hard` overwrites anything tracked inside it.
- **A sync (write) takes the tree's fair read-write lock, and how long it waits depends on who is waiting.** A person's
  synchronous request gives up after 8 seconds and reads the tree as it is. The origin push webhook waits up to a
  configured cap (30 minutes by default).
- **claude's stream-json is read from the process's stdout as it arrives.** No result file and no alias file, so
  concurrent calls cannot overwrite each other's results.

The 8 seconds is **not recorded**: it was set to fit inside Google Chat's ~30 s window, which went with #487
(2026-09-22). The
30 minutes is **arbitrary** (spec I8). Tag-tree reclamation under the same lock is
decided separately and is not repeated here.

## 1. Context

The first commit (`24a7baca`, 2026-04-22) made q-play a Google Chat bot that explored a deployment read-only after a
person picked it with `/use <project> <version>`.

- **Typed names became paths.** The first resolver treated both names as single path components. It refused `/`, `\`,
  `.` and `..`, normalized the result and checked that it stayed under its parent. On 2026-04-28 (`14c1fc84`) `/use`
  started accepting versions like `release/3.0`, so the version became a multi-segment descendant: slashes allowed,
  `..` and backslashes still refused. The commit gives no reason beyond supporting such names. Whether it was
  decided is not recorded.
- **The answer came back through a shared file.** `explore.sh` copied the `update_docs.sh --edit` pattern:
  - `claude -p … --output-format text > explore_result_<ts>.txt`;
  - `cp -f` to `explore_latest_result.txt`, which the Java read after the process exited.

  `a32b1358` (the same day) switched to stream-json so the Java could parse the Read/Grep/Glob calls. It still dumped
  to a timestamped file plus one `latest` alias. Every concurrent call raced on that one alias name, and the files
  piled up. `cf3adfe8` (2026-04-23) took the stream straight from stdout. In its words, the file accumulation and the
  alias race "disappeared".
- **Long queries broke argv.** On 2026-05-11 (`0d1add2f`, `pr.sh`) and 2026-05-18 (`ccddaef8`, `explore.sh`), queries
  carrying accumulated history died with `execve E2BIG` (error=7). A single argument is capped at `MAX_ARG_STRLEN`,
  128 KB (measured: a kernel constant). Bodies moved to stdin.
- **Push started resetting trees under readers.** On 2026-05-06 (`38a59118`) the origin push webhook began syncing
  deployment trees (`fetch` + `reset --hard origin/<ref>`). An exploration reading the same tree would see half-reset
  code. The per-path mutex became a fair `ReentrantReadWriteLock`: exploration took the read lock, sync the write lock.
  Explorations of one tree still ran in parallel.
- **q-play's instructions needed a home a sync cannot touch.** On 2026-06-02 (`afc8d4a6`) q-play-only instructions per
  deployment were added as `<overlay-base>/<project>/<version>.md`. A deployment's own `CLAUDE.md` is tracked by quvi's
  git, so a local edit is lost at the next `reset --hard`. `explore.sh` got the overlay's path (`QPLAY_OVERLAY_FILE`)
  and appended it with `--append-system-prompt`. The spec gave the argv limit as the reason it went as a path. The
  commit itself gives none.
- **An unbounded write lock hung `/use` (2026-06-15, `4f89ae7d`).** Sync waited with `lock()`. Consecutive explorations
  of one tree (2–4 minutes each, per the commit) kept the writer out. `/use` then passed Google Chat's ~30 s slash
  window and showed "응답하지 않음". The log measured one wait at **245,479 ms**. The write lock became `tryLock(8 s)`;
  on failure, sync was skipped and the tree read as it stood, usually fresh from the previous sync.
- **The same 8 seconds lost pushes (2026-09-11, `967cc1c8`).** The webhook path used the same cap. A push that arrived
  during an exploration skipped its sync, and the tree stayed behind origin until the next push. It was confirmed
  as a bug (intent review #243 Q2).

## 2. Decision

What holds now:

1. **Confinement** (`DeployDirectoryService`).
   - deploy-base is normalized to an absolute path.
   - The project must be one non-blank component: no `/`, no `\`, not `.` or `..`.
   - The version may span several components but is refused if it contains `..` or `\`.
   - Each result is normalized and must sit under its parent, compared by path component, not by string prefix (a
     prefix check lets `/a/bc` pass for `/a/b`).
   - A refused or missing path resolves to null. Every reader of a deploy tree resolves through here: `--at`, the
     changelog diff, the configuration snapshot, docmill.
2. **q-play's files stay outside the tree.** Overlay files live under `qplay.claude-md-overlay-base`, never inside the
   deployment dir. The deployment-info feature reads and writes them (`_customer.md` and `<version>.md`,
   `DeployInfoService`).
   - The injection into exploration went with `explore.sh` (`5da80a08`, #680).
   - The stdin rule for bodies stays: `Proc` documents it, because the kernel limit did not leave with the JVM.
3. **stream-json is parsed in process, from stdout.**
   - `ClaudeStreamJson.parse` reads the lines as they arrive. It takes the final `result` text and the tool calls, and
     feeds the live progress display. Lines that are not JSON are skipped.
   - The conversation's agent session reads its turns this way (`OrchestratorTurnService`). The direct tool invocation
     (deployment info) reads its `result` line from stdout too.
   - Nothing is written to disk on the way.
   - ADR [qp0159](qp0159-every-headless-call-goes-through-the-sdk-runner.md) (4) keeps this possible: the runner emits
     every stream-json message on stdout.
4. **A per-tree fair read-write lock, with the wait set by the caller.** Locks are per normalized directory, and only
   managed projects take them. The TypeScript lock is a FIFO queue of promises, which is what fairness meant.
   - **A sync takes the write lock.**
   - **`--at`, where a person waits:** up to 8 s, then skip the sync and read the tree as it is.
   - **The origin push webhook:** 8 s, then a log line, then up to `qplay.deploy.sync-webhook-lock-timeout` (default
     30 minutes), then a warning and a skipped sync.
   - **The tag-tree reaper:** takes the lock only if it is free right now, otherwise skips this run.
   - **Readers:** a reader excludes a sync by wrapping its read in `withReadLock`.

## 3. Alternatives

- **A single-component version.** It was safe, but `release/3.0` could not be named (`14c1fc84`). Allowing slashes
  while refusing `..` keeps multi-segment branch names, and the component check still confines them.
- **Editing the deployment's own `CLAUDE.md`.** It is quvi's tracked file, and the next sync overwrites it.
- **The overlay's content in argv.** It runs into `E2BIG` once the prompt grows (the spec's reason).
- **A result file plus a `latest` alias** (`24a7baca`), **then stream-json into a file plus an alias** (`a32b1358`).
  Concurrent calls overwrite one alias, and the files accumulate. Reading stdout gives each call its own stream for
  free.
- **A per-path mutex** (before 2026-05-06). It would serialize explorations of one tree with each other, not just with
  sync.
- **An unbounded write wait** (before 2026-06-15). The writer queued behind minutes of reads, and a person's `/use`
  hung for 245 s.
- **8 seconds on the webhook path too** (2026-06-15 to 2026-09-11). Nobody waits on that path, and dropping the sync
  silently left the tree behind origin until the next push.

## 4. Consequences

- **The 8 seconds outlived its reason.** It was sized for Google Chat's synchronous slash window, which went with #487
  (2026-09-22). It was kept because `--at` answers a person who is waiting.
- **"The sync did not run" after `--at` can be normal.** If a sync held the tree for more than 8 s, `--at` reads the
  tree as it stood. On the webhook a sync "running minutes later" is normal too.
- **The read lock lost its reader.** Its only reader, exploration, was removed on 2026-09-29 (`5da80a08`, #680). A
  reader that does not wrap its read can see a tree mid-reset. A new reader of a managed tree has to use
  `withReadLock`.
- **`..` is refused as a substring of a version**, not only as a component, so a ref name containing `..` cannot be
  named.
- **The overlay's display went with `/history`,** which became a redirect to the chat (ADR
  [qp0160](qp0160-no-history-page-for-the-person.md), [qp0176](qp0176-agent-traces-are-not-an-app-screen.md)).
- **A non-JSON line on a stream-json stdout is dropped silently.** A script that writes its own notices to stdout loses
  them. They belong on stderr, which is how the old `explore.sh` was written.
