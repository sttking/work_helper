# qp0173. Every sandbox gets a memory ceiling, and the box has no count cap — Decision Record

> Date: 2026-09-30
> Affects: `../spec/claude_agent_harness.md` (§ the conversation sandbox's lifetime) · `server/resources/application.yml` (`qplay.orchestrator.sandbox-memory`, `qplay.pr.sandbox.memory`) · `server/src/config/QPlayProperties.ts` · `server/src/modules/orchestrator/OrchestratorSandboxService.ts`

## 0. Summary / TL;DR

Every sandbox now has a memory ceiling: 6 GB for a conversation sandbox and 10 GB for a preview outer. There is no
cap on how many sandboxes run, in total or per person. The company expects about 100 sandboxes at once and up to
20 for one person, and the box is sized for that rather than the count held down to fit the box.

## 1. Context

Measured on `q-play-sandbox` (n2-standard-16: 16 vCPU, 62 GB RAM, 500 GB disk) on 2026-09-30 at 08:01 UTC:

- **Memory**: 12 GB used and 49 GB available. Memory pressure (`/proc/pressure/memory`) was 0.
- **Disk**: 22% used.
- **CPU**: load average 10–12. `/proc/pressure/cpu` `some` avg300 was 30%, meaning some task was waiting for a CPU
  30% of the time. CPU is the tight resource.
- **Containers**: 55 running, 43 of them conversation sandboxes. By person: 13, 6, 5, 4, 4, 3, 3, 2, 2, 1. Most were
  idle. The largest were a preview outer at 5.4 GB and a conversation sandbox at 1.35 GB.
- **Limits**: every conversation and preview container ran with `--cpus 4` and **no memory limit** (`HostConfig.Memory`
  0). `qplay.pr.sandbox.memory` had been left empty on purpose when the CPU cap was added
  ([qp0002](qp0002-preview-sandbox-resource-cap.md): "memory is out of scope this time").

The app's own serving slots (`qplay-app-*`) run on the same box. One runaway sandbox without a memory limit can push
the whole box into memory exhaustion and take the service down with it.

**Expected scale (stated 2026-09-30):** about 100 sandboxes at once across the company, and up to 20 for one person.
The box's size is being raised for that. It is not measured yet; it is what the ceilings here must hold up under.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Conversation sandbox memory | `qplay.orchestrator.sandbox-memory: 6g`. It replaces `qplay.pr.sandbox.memory` for this sandbox; empty = that value | measured (largest 1.35 GB) + arbitrary headroom | The sandbox runs Claude and what the conversation clones and runs, with no preview stack. 6 GB is over four times the largest measured |
| (2) Preview outer memory | `qplay.pr.sandbox.memory: 10g` | decided 2026-09-30 on a measured ceiling | The stack's ceiling is quvi 6 GB + web 1 GB (the `max-running-containers` note), plus 3 GB for a build beside it. The largest outer measured was 5.4 GB |
| (3) Existing containers | A conversation sandbox made with another memory value (the label `qplay.chat.memory`) is replaced at its session's next turn, keeping its volume | decided 2026-09-30 | The same path as an image change ([qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md)): the conversation is in the volume. A preview outer takes the value when it is next created |
| (4) No count cap, in total or per person | — | decided 2026-09-30 | 100 sandboxes and 20 per person are normal use. A ceiling is not a reservation: an idle sandbox holds a few hundred MB whatever its ceiling, so 100 of them fit in memory. What runs out first is CPU and memory for the ones that *work* at the same time, and the answer to that is the box's size |

## 3. Alternatives

- **A per-person running cap (5), stopping the person's longest-idle sandbox.** Implemented in the first draft of this
  change and removed: 5 was arbitrary, and the expected use is up to 20 per person.
- **A total cap on the box.** It refuses or evicts on a count that does not track the resource.
- **One memory value for both sandboxes.** A value large enough for a preview stack lets a conversation sandbox take
  10 GB, and one small enough for a conversation kills previews.
- **Lower `--cpus` per sandbox.** A build needs its cores ([qp0002](qp0002-preview-sandbox-resource-cap.md): surefire
  alone reached 680%), and the CPU cap is a ceiling, not a reservation.

## 4. Consequences

- A conversation sandbox or build that goes past its ceiling is killed by the kernel inside that container, instead of
  pressing on the box.
- Every conversation sandbox made before this decision is replaced once, at its next turn.
- The ceilings add up to far more than the box: 100 × 6 GB. That is intended, and it is safe only while few sandboxes
  work at once. How many do is what control-plane now samples every 10 minutes (`/proc/pressure/{cpu,memory}`,
  flagged when CPU wait is over 30% in more than half a day's samples or memory `full` is ever non-zero).
- `max-running-containers: 15` for previews was sized for a 125 GiB box. Check it against the box once it is resized.
