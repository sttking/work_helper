# qp0002. Resource budget for PR preview builds and placement of the Maven repository — Decision Record

> Date: 2026-09-09
> Affects: `../spec/install_test.md`(I4) · `src/main/resources/application.yml` · `src/main/java/com/daquv/qplay/service/pr/SandboxContainerService.java` · `src/main/java/com/daquv/qplay/service/pr/PreviewContainerService.java`

## 0. Summary / TL;DR

The CPU budget of a preview build is set at **`cpus 4` × `2 concurrent builds` = 8 cores** (a 16 vCPU box). And the Maven repository of a preview build is split into **the workspace's `.m2` (writes) + a shared tail (read-only)**.

**Excluding tests from the preview build was not adopted** — about 70% of build CPU is tests, so it has the largest effect, but there is as yet no path to replace what it costs: "automatic test fixing before the PR is opened". §3 records the conditions for adopting it.

## 1. Context

For the CPU interference that issue #215 (the multi-node proposal) put forward as its grounds, we look at what can be done inside one box before adding nodes.

### 1-1. Unlimited was not a decision but an unfinished piece

| Document | Content |
|---|---|
| `preview-sandbox-plan.md` §6 | The Phase 2 `docker run` spec has `--cpus/--memory <cap>`. It shipped without the values filled in |
| `spec/install_test.md` introduction | Among the reasons the PR sandbox is "in a state where a person must not be given a shell": **"there is no resource cap"** |
| `spec/install_test.md` I4 | *"the preview container it is compared against has no resource cap at all (`SandboxConfig` defaults `cpus=0`·`memory=""`)"* |
| The earlier deployment-dojo resource allocation decision, §4 | Points at it as "an asymmetry that does not look intended" and says **"whether to cap the preview as well is not decided in this ADR"** |

The handle was already in the code — `SandboxContainerService` attaches the flags only when `cfg.getCpus() > 0`. What was needed was not an implementation but a value.

### 1-2. Where build CPU comes from (wonowonow, quvi-dev 2026-09-08 23:55, during a process build of one PR)

| Process | CPU |
|---|---|
| quvi surefire JVM | **680% (≈7 cores)** |
| quvi Maven itself | 115% |
| web_quvi surefire JVM | **446%** |
| web_quvi Maven itself + esbuild | 338% |
| Seed application (postgres INSERT + psql) | 29% + 7% |

**Tests are about 70% of build CPU and compilation is a little over 1 core.** The four lines total 1579% (≈15.8 cores), which nearly matches #214's "30-day peak of all 16 vCPU". Seed application takes the longest (median 13 minutes) but is 0.4 cores, so it is not a cause of interference.

### 1-3. Concurrent builds are effectively 1 by measurement (prod logs 2026-09-01~09-08)

From 94 `[pr-preview] … cmd='compose … --build' … elapsedMs=` entries, the start (= end − elapsed) and end intervals were reconstructed and overlaps counted.

| | |
|---|---|
| Build count / duration | 94, median **2 min 38 s**, maximum 4 min 19 s |
| Total time builds were running | 194 minutes / 8 days (duty about 4%) |
| Maximum concurrent builds | **2** |
| Time overlapping 2 deep | **0.0 minutes** (they only brush at the boundary) |

**Limitation**: the process serving build at the time of measurement does not log elapsed, so it is not included in these 94 — this is a compose-path-only value. So the same change added summary and per-step elapsed logs for the process build (`cmd='process build' … elapsedMs=`, `step=quvi|web_quvi … elapsedMs=`). From the next measurement on, both are captured.

Putting the total in §1-2 (15.8 cores) together with this result (concurrent builds ≈1), the likely reading is that **the 16-core peak is made by a single build, not by two builds overlapping**. So `cpus` is the key lever and the cap on concurrent builds is a precaution.

### 1-4. Other things confirmed this time

- **v3.0's `build.sh` runs with `-T 1C`** (main does not). But since compilation is a little over 1 core per §1-2, what makes the 16-core peak is surefire, not `-T`.
- **The quvi CI runner is not this box** — the recent `pr-check` run ran on `quvi-runner-3`/`quvi-runner-4` and `check-quvi` took 2 min 10 s. If tests are handed to CI, the CPU really does leave this box.
- **A preview build uses a `.m2` of its own per workspace.** The grounds in the comment are not isolation but "survives an outer-container replacement". The sandbox's Maven is 3.9.11, so a split local repository can be used.

## 2. Decision

| Key | Value | Evidence grade | Grounds |
|---|---|---|---|
| `pr.sandbox.cpus` | `4` | decided 2026-09-09 | 2026-09-09. A quarter of 16 vCPU, the same value as the dojo. Per §1-2 a single build uses 8–16 cores, so `8` would hardly cut anything |
| `pr.max-concurrent-builds` | `2` | decided 2026-09-09 | Closes the budget at `cpus × slots = 8`. Per §1-3 it does not bite today; it is a cap for when the number of people grows |
| Build budget total | **8 cores** | measured | Added to the dojo's worst case (4×2=8) it does not exceed 16 |
| `pr.sandbox.memory` | (unset = unlimited) | — | **Not decided this time.** Recorded in §4 as a remaining asymmetry |
| Slot wait cap | reuse `BUILD_LOCK_TIMEOUT` (30 minutes), fail-open on exceeding it | arbitrary | The same convention as the workspace lock. A build is never blocked forever |
| Maven repository placement | ws `.m2` writes + shared tail reads | decided 2026-09-09 | `maven.repo.local.tail` (Maven 3.9+). Writes stay per-ws, so there is in principle no contention between workspaces |
| `pr.sandbox.m2-tail-dir` | prod `/srv/q-play/m2-tail` · dev `~/q-play-m2-tail-dev` | arbitrary | No grounds beyond being a sibling of `work-base-dir`. **It is an environment-dependent key, so the profile supplies it** — the base default is empty (disabled) |
| `maven.repo.local.tail.ignoreAvailability` | `true` | arbitrary | Attached to stop `_remote.repositories` from making the cache unusable when the tail has been filled from a different repository configuration. **It must be confirmed from the first preview build log** |

`--cpus` is a ceiling, not a reservation, so containers do not starve each other when the box is idle. In exchange, your own build is held at 4 even when the box is idle — the median 2 min 38 s is expected to grow to the 4–5 minute range (an estimate, not measured).

## 3. Alternatives

- **Exclude tests from the preview build (`build.sh --skip-tests`).** It has the largest effect — about 70% of build CPU (§1-2), quvi already supports the flag (on both branches) and the CI runner is a separate box. The reason it was nevertheless held back is that **coverage does not move over equivalently**. quvi's `pr-check.yml` is `on: pull_request`, so it runs **only after the PR is opened**, and q-play's editing cycle (plan → apply → build → fix-build) is entirely before that stretch. Today a local surefire failure runs `runFixBuild` and claude fixes it itself, whereas q-play has **not a single piece of code that reads a CI result** (0 calls to `check-runs`·`workflow_run`·commit status). The quvi CI comment itself assigns that obligation to q-play: *"the gate is that the merging side (a person or q-play) reads the check result and honours it"*.
  **Condition for adoption: after a path exists by which q-play reads check results and runs fix-build.**
  (As a compromise, "include tests only in the first bring-up, exclude them in the apply rebuild" was proposed, but the risky side is the apply rebuild that carries claude's edits, and that side is also the more frequent, so the direction looks reversed. This too is revisited under the same condition.)
- **`cpus: 8` (half of 16).** This was the first value chosen. The §1-2 measurement revealed that **a single build already uses 8–16 cores**, confirming it as a value that hardly cuts anything.
- **`--cpu-shares` only (no hard cap).** On a box whose median is 3% the loss in normal times is 0, so it is theoretically right, but with no cap it cannot tie down the worst moment. That moment is what #215 took issue with.
- **One fully shared `.m2`.** The disk saving is the largest, but concurrent builds across workspaces write to the same repository. `withBuildLock` is per workspace, so it cannot prevent that, and SNAPSHOT overwrite contention remains.
- **Standing up an in-house Maven mirror/proxy.** Contention is 0, but it is new infrastructure, so it needs an agreement with control-plane, and the disk does not shrink. A separate track.
- **A build farm (delegating to build-only nodes).** This is the proposal in the #215 comment, and it is a form that avoids credentials, traefik and node-down entirely. The proposer themselves wrote *"if step 1 (excluding tests) is done, the build drops to 1 core and the build farm itself is likely to become unnecessary"*. Kept as an option to look at after re-measurement.

## 4. Consequences

- **The asymmetry the earlier deployment-dojo resource allocation decision deferred is resolved on the CPU axis.** After this decision the parenthesis in `spec/install_test.md` I4 is true **for memory only**.
- **The memory asymmetry remains as it was.** `pr.max-running-containers: 15` stands on the arithmetic "ceiling 7G per preview × 15 = 105G", but that ceiling is **not enforced** (`memory` unset). It is the next thing to decide.
- **Builds get slower.** Median 2 min 38 s → an estimated 4–5 minutes. A bring-up is time a person waits, so it is felt. That is the price of what this decision bought (removing interference).
- **The concurrent-build cap of 2 does not bite today.** The §1-3 measurement is already ≤1, so no waiting arises. If the number of people grows and waiting does arise, it shows up in the `[pr-preview] 빌드 슬롯 대기 …` log — that is the point at which to look at this value again.
- **Existing containers do not get the cap.** `--cpus` is a flag at `docker run` time, so it applies from re-creation onwards (a start after an idle-stop is not a re-creation).
- **The tail has no effect until it is seeded.** If the directory does not exist, neither the mount nor the flag is attached and it degrades to the previous behavior. Filling it, and granting read permission to container uid 1001, is a separate operational step that needs daquv privileges. The path must follow `work-base-dir` — the first choice, `/var/q-play/…`, differed from the real prod path (`/srv/q-play/work`) and was a directory that did not exist. Since the design degrades quietly, it would not have blown up; it would simply have had no effect.
- **A re-measurement remains.** The effect of this decision is confirmed only by measuring again with the same method as #214. As the same earlier decision recorded, the 30-day distribution has still not been reconfirmed. **The process-build elapsed log that was a precondition for re-measurement was included in the same change** — after deployment, compose and process are aggregated the same way on both sides. But the §1-3 baseline itself is a compose-path-only value, so a before-and-after comparison has to be looked at with the paths separated.
- **What this ADR does not cover.** Multi-node itself, multiplexing claude accounts, the credential-mount isolation hole in the preview sandbox (`spec/install_test.md` :120, "a separate issue"), and who approves the cost (the request in the #215 comment).
