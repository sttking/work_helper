# u7hm3k. The leftovers of #1021 are decided: the broadcast skips leavers, one failure card per PR, an extension pattern is a suffix, no inline script, and three "decisions" turn out to be none — Decision Record

> Date: 2026-10-11
> Affects: `../spec/chat_delivery.md` (broadcast contract · §5) · `../spec/pr_gateway.md` (I4 · vocabulary) · `../spec/async_jobs.md` (I3 · §4 table · §6) · `../spec/web_auth.md` (I15 · Appendix) · `../spec/liquibase_test.md` (§5 · Appendix) · `../spec/preview_container.md` (I10 · Appendix) · `../spec/deploy_runtime.md` (vocabulary) · `server/src/modules/chat/BroadcastService.ts` · `server/src/modules/gateway/GatewayReviewRetryService.ts` · `server/src/modules/gateway/PrSurfaceAnalyzer.ts` · `server/src/auth/security.config.ts` · `server/src/modules/liquibase/LiquibaseTestService.ts` · `scripts/install-host-assets.sh`

## 0. Summary / TL;DR

[1waich](1waich-the-code-as-it-stands-settles-the-open-items-of-968.md) settled #968 by letting the code stand, and
#1021 collected what that left: three behaviours 1waich §4 said were worth changing, six safety questions it refused
to decide, a few cleanups and two stale pointers. On 2026-10-11 each was first checked against `main` (957c217) and
quvi `main` (d369e20), then decided:

- **Decided and changed** — `/admin/broadcast` with no list skips accounts marked gone (§2.1); the gateway sends the
  [재검수] final-failure card once per PR (§2.2); a surface-rule pattern that is an extension matches only at the
  file-name end (§2.3); the CSP no longer allows inline *script* (§2.4); the dojo image context is no longer a host
  asset (§2.5).
- **Decided and kept** — the orphan-dir sweep may take a kept liquibase generation workspace after six hours; the
  notice stops claiming otherwise (§2.6). The imperative jobs keep their per-invocation key; the 2026-08-21 intent
  to change it is dropped because each already blocks its own duplicate (§2.7).
- **Not decisions at all** — three items of #1021 §2 rested on premises that no longer hold and were struck without a
  decision (§2.8). The two frozen ADRs that pointed at deleted documents keep their text and lose only the links.

## 1. Context

- **Where the items came from.** #1021 (2026-10-05) listed what #1006 and #1011 left: items 1waich had marked as
  behaviour worth changing, safety assumptions it had sent to the specs' Open questions, and code the sweep had noticed.
  None had moved by 2026-10-11; two had been resolved by unrelated work (#900 removed the issue-explain service,
  #962 the docmill service).
- **The check before the decision.** Each item was re-read in the code of the day rather than taken from the issue.
  That re-reading is what made §2.8 and §2.7 come out the way they did: two of the "open" questions described a
  world that had ended (a subdomain that no longer forms the address;
  a quvi that had not yet moved referential integrity into the application — quvi #816, 2026-06-30), and the
  duplicate that I3's 2026-08-21 intent feared was already stopped by each job's own guard.
- **Who decided.** The owner answered each question in the conversation that opened this PR; the questions and the
  answers are recorded on #1021.

## 2. Decision

### 2.1 The broadcast skips accounts marked gone

`POST /admin/broadcast` with no list targets every roster row with an email **whose `accountGoneAt` is empty**. A list
that names a leaver is still honoured — the list is the caller's choice. Every other sender (the lifecycle
announcement, the admin notices, the issue notices, the web chat roster) already skipped that mark; the broadcast was
the one that did not, and 1waich had recorded that as "the target as the code stands". The effect is small — a DM to
a deleted account fails and is counted — but a release note is for the people who still use the product.

### 2.2 One final-failure card per PR

A review that opens no cycle leaves the PR a candidate for the hourly reconcile (`pr_gateway.md` I20), so a PR whose
review keeps failing is reviewed again every hour for 48 hours after its last GitHub update, and every exhausted run
sent the administrators another [재검수] card. The hourly re-run stays — an outage passes, and the next run may
succeed — but the card goes **once per PR**: the retry service remembers the PRs it has announced, logs the later
exhaustions, and forgets the PR when a verdict opens a cycle or when a person presses the card (a human-started
review that fails again announces again — the person asked). The memory is in-process, so a deployment lets one more
card through; that is the same tolerance I4 already grants the retry queue.

### 2.3 An extension pattern is a suffix

Surface rules are substrings of the changed path (`PrSurfaceAnalyzer`), and `ui` lists `.css`, `.js`, `.html`. As a
substring `.js` matched `package.json`, so a PR that changed only dependencies carried the `ui` tag and, alone, the
UI-only relaxation ("pass if nothing is wrong"). Now a pattern that starts with `.` and contains no `/` is an
extension and matches only at the end of the file name. No glob is introduced — the rule language stays "write the
substring you mean" with this one reading. The same reading reaches `config`'s `.env`: `deploy/.env` and a root `.env`
still match; a `.env.example` no longer does, which is the intended meaning of that anchor (deploy-time settings).

### 2.4 No inline script in the CSP

`script-src` drops `'unsafe-inline'`. No page carries an inline script or an inline handler since the console became
React islands ([6u31zv](6u31zv-the-console-shell-is-react.md)) — the data rides in a `type="application/json"` block,
which is not run — so the allowance only widened what an injected script could do. `style-src` **keeps**
`'unsafe-inline'`: the islands set `style={…}` attributes in dozens of places and the login page has a style block
and a style attribute, and all of those are inline style to the CSP. The `web_auth.md` Open question that framed this
as "one login-page style left" was wrong about the inventory and is settled as written here.

### 2.5 The dojo image context is not a host asset

`scripts/install-host-assets.sh` synced `sandbox/dojo/` into the prod folder, but the app never read that copy — it
builds the dojo image from the deployed tree's `sandbox/dojo/` (`install_test.md` I9). control-plane confirmed on
#968 that the copy can go. The sync block is removed; nothing else changes.

### 2.6 The kept liquibase workspace may be swept after six hours — and the notice says so

The workspace a passing generation keeps for `open` sits under the PR work base with no DB row, so the orphan-dir
sweep (`preview_lifecycle.md` I8) reclaims it once its mtime is six hours old. This is kept: the generation session
is in memory and does not survive a restart, so `open` was always meant to follow generation promptly, and the sweep
only adds a ceiling. What changes is the failure notice: an `open` that fails no longer says "the workspace is
preserved — retry"; it says the workspace may have been reclaimed and that `abort` followed by a fresh generation is
the way on.

### 2.7 The imperative jobs keep their per-invocation key

`async_jobs.md` I3 carried a 2026-08-21 decision, "not yet in code", to give tag creation, ship and release notes a
target-granularity key so the runner would refuse a second attempt. Read on 2026-10-11, each already stops the
duplicate where the target is known: tag creation checks origin and stops at "the tag already exists"; ship runs under
its own single-execution flag; a release-notes publication is a one-time token that a second click finds spent. The
intent is dropped and I3 now says what holds. A runner-level key would have added a second guard for a case the first
already covers.

### 2.8 Three items were not decisions

- **The 6-hex workspace suffix.** The question asked whether 16.8 million values per email slug make a preview's
  address hard to guess. Previews are opened by port inside the VPN;
  the suffix names a directory and a compose project and is not part of any address. There is nothing to decide. The
  stale text in `pr_workspace_lifecycle.md` is left for a separate cleanup; this record does not touch it.
- **The NH FK question.** `liquibase_test.md` asked whether every NH deployment also runs a quvi whose deletion paths
  are reinforced and `LIQUIBASE_ENABLED=false`. quvi #816 (2026-06-30) made the application the sole owner of
  referential integrity in every build, FK changesets are toggled per deployment by `LIQUIBASE_CONTEXTS=no-fk`, and
  quvi verifies the FK-absent configuration on every build (`multidialect_db_verification.md` I7). The question is
  answered on quvi's side and is left in place for the same separate cleanup.
- **The seed and the fallback key.** `preview_container.md` asked whether the public dev fallback key is safe for a
  seed that may carry ciphertexts. The preview's env is a copy of the deployment's `deploy/.env` with
  `QUVI_AT_REST_KEY` untouched: a deployment that seals its secrets hands the preview the same key, and one that
  does not has stored them in plain. The fallback key only ever runs where there is no ciphertext. The preview is a
  copy of the deployment, secrets included, behind the VPN — the question is settled as that statement in I10.
- **The `ultra` subagent and the git guard.** The question asked whether a subagent's Bash in the edit sandbox passes
  the runner's git-guard hook. The owner's reading is that the sandbox is the boundary and nothing inside it should be
  blocked; what to do about the guard is a separate decision, not taken here.

## 3. Alternatives

- **Keep announcing every exhausted run (2.2).** Rejected: forty-eight identical cards bury the one that matters,
  and the card's button is the same every time.
- **Stop the hourly re-run for a PR that has failed once (2.2).** Rejected: the failure is usually an outage or a
  limit that passes; a re-run an hour later is exactly what recovers it without a person.
- **Introduce globs for surface rules (2.3).** Rejected, as before: the rule language stays plain substrings with one
  reading for extensions, so a false match is still explained by one line of a path.
- **Drop `'unsafe-inline'` for styles as well (2.4).** Not possible without a nonce or hash scheme for the islands'
  style attributes; not scheduled.
- **Protect the kept liquibase workspace from the sweep (2.6).** Rejected as larger than the problem: the session is
  in memory anyway, and a workspace kept for days would be a second kind of orphan.
- **Implement the target key for the imperative jobs (2.7).** Rejected: a second guard for an already-guarded case.

## 4. Consequences

- A person marked gone no longer receives a release announcement unless named in the list.
- An administrator sees one failure card per failing PR per process lifetime; the hourly re-run is visible only in
  the log until it succeeds. A person who presses [재검수] and sees it fail again is told again.
- A dependency-only PR (`package.json`, lock files) is no longer UI-only. A `.env.example` change is no longer
  `config`.
- A page that somehow gains an inline script breaks visibly in the browser console instead of running — which is the
  point.
- The `liquibase-test open` failure notice tells the truth about a swept workspace.
- `async_jobs.md` I3 no longer promises code that does not exist.
