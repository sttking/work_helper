# qp0048. A sandbox per conversation session — its state lives in it, and it goes with the session — Decision Record

> Partly superseded 2026-10-02: (2)'s mount point — a session opened from then on mounts its volume at `/work` and records it; one opened before keeps the person's old workspace path. The rest stands.

> Date: 2026-09-28
> Affects: supersedes [qp0028](qp0028-conversation-sandbox-orchestrator.md) (3)'s per-person container · `../spec/claude_agent_harness.md`(I19 · §5 `chat.sh` · §7) · `service/orchestrator/OrchestratorSandboxService`·`OrchestratorTurnService` · `service/chat/ChatSessionService` · `application.yml` `qplay.orchestrator.idle-ttl`·`stopped-ttl`
> 2026-09-28: §4 "Still open" — the slot's session files mounted into every sandbox — is decided for this sandbox by [qp0051](qp0051-slot-login-shared-session-state-not.md); (4) "the Claude login unchanged" stands, and the mount carries only that now.

## 0. Summary / TL;DR

The conversation sandbox is **one container and one docker volume per conversation session**. Before this, it was one
container per person over a host directory. The first turn of a session starts the sandbox. `/clear` and `/use` end the
session and remove its container and volume. Everything the session touches (clones, files it writes, attachments) is
in the volume. Nothing of it is on a host path. The Claude login is shared exactly as in the PR sandbox, by mounting the
assigned slot.

## 1. Context

- **What ran before.** qp0028 gave each person one container over a host directory, `/srv/q-play/work/chat/<person>/`.
  - The container was removed after two idle hours.
  - The directory was never removed.
  - The one sandbox harness decision kept that shape: "a writable workspace per person that survives the container (a host mount)".

  The container was a shell. The state lived in the host directory, and nothing pruned it.
- **Measured on the app host (2026-09-28).** The directory held people's clones of private repositories, for example a
  `control-plane` clone. Their mode was `755`/`644`, so every other account on the box could read them. They outlived
  the person's session, their GitHub access and their employment.
- **What a new sandbox costs.** Measured on the same host with the same image, runtime (`sysbox-runc`) and network, over
  five runs:
  - From `docker run` to an exec that answers: 0.61–0.82 s. Removal: 0.65 s.
  - A clone of quvi from GitHub: 8.1 s with `--depth=1`, 15.0 s with `--filter=blob:none`.

  A first turn already spends seconds starting Claude and waiting for the model. A new sandbox per session adds under a
  second to that, and a clone is paid only when `/use` asks for one.
- **Also measured:** a named volume under the sandbox runtime.
  - `chown` to the sandbox account works.
  - `docker cp` works in and out, including overwrite — on a bare test container. On the sandbox as the app runs it, `docker cp` into the volume fails ("Could not find the file", first deploy 2026-09-28), so the app uses a tar stream through `docker exec`, which works there.
  - The contents survive `stop`/`start`.
  - The volume cannot be seen at the mount path on the host.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Unit | One container and one named volume per conversation session. The name is `q-play-chat-<person>-<session 8>`, and both are labelled `qplay.chat.session` | decided 2026-09-28 | A session is the unit of context. `/clear` is where a person says the context is done |
| (2) State | The volume is the working directory. It is mounted at the person's old workspace path, so Claude's session files keep their project directory. The app puts files in as a tar stream through `docker exec`: the orchestrator `CLAUDE.md`, `chat.sh`, the member roster and the turn's attachments. Nothing is written to a host path | decided 2026-09-28 | The state of a sandbox is inside the sandbox. A host directory is a copy that nobody prunes |
| (3) Lifetime | `/clear` and `/use` end the session and remove its container and volume. A running sandbox with no turn for `idle-ttl` (2 h) is stopped and keeps its volume; the next turn starts it again with its files. A stopped sandbox is removed with its volume `stopped-ttl` (7 days) after it stopped. A sandbox whose session is ended or unknown is removed. The reaper runs every 5 minutes, on the slot that runs the scheduler | the unit and "the removal is the prune" decided 2026-09-28; 2 h is qp0028's; 7 days is arbitrary | Removing the sandbox is the prune, so there is no second cleanup to forget |
| (4) Claude login | Unchanged, and the same as the PR sandbox: the assigned slot directory is mounted, and switching slots carries the session as before | decided 2026-09-28 | The login works. This decision is about where the session's own state lives |
| (5) `/use` tree | Unchanged for now: the pinned tree is mounted read-only. Cloning into the volume is a later phase and a separate change | arbitrary (one contract per change) | |

## 3. Alternatives

- **Keep one container per person and add permissions and a prune job for the host directory.** This manages, outside
  the sandbox, state that should not have left it. The prune job is one more thing that can stop running unnoticed.
- **A host directory per session, deleted at session end.** While it lives, it is still on the host and readable by the
  host's accounts. A crash between the session end and the delete leaves it behind. A volume is removed with the sandbox
  and is not a path anyone browses.
- **Remove on idle instead of stopping.** This loses a session's files after two quiet hours while the conversation is
  still open.
- **Change how the Claude login reaches the sandbox** (a long-lived token in env, or a copied credentials file). The
  login works as it is. The PR sandbox shares it the same way, so this decision leaves it alone.

## 4. Consequences

- **Gained:**
  - No conversation state on a host path.
  - The prune is the removal.
  - Two sessions of one person no longer share a working tree, so the worktree concern of the earlier sessions-are-directories shape goes away for
    conversations.
- **Cost:** a session's files do not carry into the next session. `/clear` means a clean workspace.
- **More containers exist at once:** one per open session rather than one per person. Stopped ones use disk only.
- **After this deploys:** the old per-person directories under `/srv/q-play/work/chat/` are unused. The operator
  (control-plane) deletes them. `_assets/` stays.
- **Still open:** the slot directory holds the session files of everyone who used that slot, and it is mounted
  read-write into every sandbox on it. This applies to this sandbox and the PR sandbox alike, and is a decision of its
  own.
