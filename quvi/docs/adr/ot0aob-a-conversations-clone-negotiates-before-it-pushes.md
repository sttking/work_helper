# ot0aob. A conversation's clone negotiates before it pushes — Decision Record

> Date: 2026-11-02
> Affects: `../spec/console_chat.md` (I45) · `server/src/modules/orchestrator/OrchestratorSandboxService.ts` · `sandbox/Dockerfile` · #1502

## 0. Summary / TL;DR

A push from a conversation's sandbox sent the commit's whole tree when the remote's main had moved since the clone, and
the edge refused it with a 413 (22m). The clone now carries `push.negotiate=true` in its own config, set when the app
clones and again when it reuses a clone. A push finds the commits it shares with the remote and sends what changed.

## 1. Context

- **The symptom (#1502).** `git push` from the chat sandbox failed with `413 Request Entity Too Large` for small
  changes, repeatedly for two weeks and more often lately. q-play-edge nginx answered, at `client_max_body_size 22m`;
  the app never saw the request.
- **The cause is the clone being behind, not it being shallow.** A push leaves out what is reachable from the remote's
  advertised refs that the clone holds. A clone made earlier holds none of main's present tip, so nothing is left out and
  the commit's whole tree goes (quvi and q-play trees are over 22MB compressed).
- **Measured (2026-11-02, local, a 8MB tree, main moved on after the clones):** the same one-file push sent about 8MB
  from a depth-1 clone, from a full clone and from a `--filter=blob:none` clone alike, and about 12KB with
  `push.negotiate=true` or after a `git fetch origin main`.
- **A clone is reused for the life of the conversation's sandbox** (ADR qp0162), so the longer the conversation, the further
  behind main it is.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where the fix lives | In the clone's own config: `git config push.negotiate true`, run after the clone and after finding one already there. The clone stays `--depth=1` | decided 2026-11-02; measured above | The app sets it once; no instruction to the agent and no flag to remember |
| (2) Also in the image | `git config --system push.negotiate true` in `sandbox/Dockerfile`, beside (1) | decided 2026-11-02, after review of the first change | (1) reaches only the clones the app makes. The sandbox holds others (a PR's or CI's work space, a repository the agent cloned itself), and a 413 stops at the edge, so no relay log says which sandbox it came from. The image covers every clone whatever made it. The sandbox's git is 2.43.0 (the edge log's User-Agent), above the 2.30 the key needs |

## 3. Alternatives

- **`git fetch origin <base>` before each push.** The same effect, but it is a step the agent has to take every time;
  missed once, the push is a 413 again.
- **A full or `--filter=blob:none` clone (the issue's third option).** Measured to change nothing for a clone that is
  behind, and `blob:none` costs about 7 more seconds on quvi (8.1s → 15.0s, ADR qp0048). Not chosen.
- **Raising the 22m limit** (edge, relay, app). A bypass: three places, and tens of MB on every push.

## 4. Consequences

- A push first asks the remote which of the clone's commits it has — one extra round trip.
- Clones made before this change get the setting the next time a turn reuses them.
- `push.negotiate` needs git 2.30 or later; an older git ignores the key and the push is as before. The sandbox's git is 2.43.0.
- The image's setting takes effect when a sandbox starts from the new image; a sandbox already running keeps what it has, and (1) covers the clones the app makes in it.
- The check is the edge's `git-receive-pack` 413 count falling to 0 (#1502).
