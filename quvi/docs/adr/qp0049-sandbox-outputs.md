# qp0049. Files a conversation turn writes to `outputs/` come back as download chips — Decision Record

> Date: 2026-09-28
> Affects: `../spec/console_chat.md`(I41 · §5 · §6 · §7) · `orchestrator/CLAUDE.md` · `service/orchestrator/SandboxOutputs` · `service/orchestrator/OrchestratorSandboxService`(`ensureDir`·`listFiles`·`copyOut`) · `service/orchestrator/OrchestratorTurnService` · `controller/WebChatController`(`/webchat/output`) · `static/js/chat.js`

## 0. Summary / TL;DR

A conversation turn used to return text only. Now the files the sandbox writes under `outputs/` during a turn are
attached under the answer as download chips (#603). The sandbox lists its own `outputs/` before and after the turn, and
the app keeps what was created or changed. Nothing is copied anywhere: a chip records the session, the path, the size and
the modification time, and a download takes that one file out of the session's sandbox as a tar over `docker exec` and serves it
only while it still matches — otherwise 404. Downloads go to the sandbox's owner only, always as `attachment` +
`nosniff`, never rendered. Caps: 20MB a file, 10 chips and 100MB a turn.

## 1. Context

Since the one sandbox harness a person can clone and run any tool in their sandbox, and what such a tool makes is
usually a file — an HTML diagram, a chart, a CSV, a patch. The turn had no way to hand a file back. #559 asked for one
tool (archify) to be vendored with its own result path; it was closed on 2026-09-28, and the part that is not
tool-specific moved to #603.

A first version (PR #607) read the result files from the person's host work directory. It was closed before merging
because qp0048 replaced that directory with a volume per session, and because reading a path the sandbox could still
change had a hole: the app checked the real path and then opened it, and `NOFOLLOW_LINKS` covers only the last
component, so a sandbox that swapped an intermediate directory for a link between the two could make the app read a
host file — its own credentials, for one — and hand it out.

What qp0048 gives this decision:

- **The working directory is the session's volume, not a host path.** The host cannot see it; the app puts files in and
  takes them out as a tar stream over `docker exec` — `docker cp` cannot resolve a path in the session volume under
  the sandbox runtime (#615, measured on the prod host).
- **It holds the session's earlier turns.** "The files of this turn" cannot be read off the directory's contents.
- **It goes with the session.** `/clear`, `/use` and the reaper remove it.

## 2. Decision

1. **Convention, not a tool.** The model gets no upload tool. The orchestrator `CLAUDE.md` tells it to write files meant
   for the person under `outputs/`; the app creates the directory every turn, as the sandbox account.
2. **Before/after comparison, listed by the sandbox.** Right before the turn runs and right after it, the app asks the
   sandbox for its regular files under `outputs/` — `find -type f`, which does not follow links — with size and
   modification time, and keeps the files that are new or whose size or time changed. A cancelled turn, or one answered
   with the failure reply, attaches nothing. If `outputs/` cannot be made or listed, the turn goes on without result
   files.
3. **No store of its own.** The files stay in the session's sandbox and live as long as it does. The chip carries the
   session, the path, the size and the modification time.
4. **Taken out as a tar over `docker exec`, one file, checked.** `GET /webchat/output` names the container from the **logged-in
   person's** email and the chip's session, so another person's sandbox is not reachable. `tar -c` in the container resolves the path
   inside the container — a link the sandbox made cannot point the app at a host file. The tar it writes must hold
   exactly one entry, a regular file named like the request, with the chip's size and modification time (whole
   seconds, as tar carries them); anything else — a link, a directory, a rewritten or deleted file, a sandbox that is
   gone — is the same 404. The requested path is checked first: relative, under `outputs/`, no `.`/`..` segment.
5. **Download only.** `application/octet-stream`, `Content-Disposition: attachment`, `X-Content-Type-Options: nosniff`,
   not cached. An HTML result is never rendered on the app's origin, where its script would reach the login session.
6. **Caps** — a file over **20MB** is a chip marked "너무 큼" with no download; past **10** chips or **100MB** of
   downloadable chips in a turn, the remaining files are not attached and their names are appended to the answer as
   "싣지 못함".

### The numbers

| Value | Grade | Ground |
|---|---|---|
| 20MB a file | decided 2026-09-28 | The same value as the chat upload cap (`console_chat.md` I17), chosen when asked |
| 10 chips a turn | decided 2026-09-28 | Chosen when asked, together with the total |
| 100MB a turn | decided 2026-09-28 | Chosen when asked, together with the count |

## 3. Alternatives

- **Read the file from a host path** (PR #607, before qp0048). The check-then-open gap above; and after qp0048 there is no
  host path to read.
- **Copy each turn's results out of the sandbox into an app store** — would keep chips working after `/clear` and after a
  rewrite, but is a store and a retention policy of its own, and the copy would need the same care as the download.
  #603 rules a store out.
- **Serve whatever is at the path now** — an old chip would hand over a later turn's different file under the old
  message. Rejected when asked (2026-09-28).
- **Treat the whole `outputs/` as the result** — would re-attach the session's earlier results every turn.
- **Empty `outputs/` at the start of each turn** — would make the comparison unnecessary, but would delete the files an
  earlier message's chips point at.
- **filebox as the target** — filebox is the project-material store. Scratch results would flood it, and an agent upload
  would record the agent, not the person. Keeping a result there is a deliberate later step a person asks for.
- **The #559 design (closed PR #601)** — only `.html`, a separate store for 7 days, opened in the browser under a CSP
  sandbox. A store of its own, and rendering on the app's origin needs that header to stay right forever.

## 4. Consequences

- A chip stops working while its message stays when the file is rewritten under the same name, deleted, or the session
  ends (`/clear`, `/use`, the sandbox removed after `stopped-ttl`). The orchestrator `CLAUDE.md` tells the model so.
- The chips reach the screen a moment after the answer: the answer is sent first and the chips are attached to it as a
  change.
- A download from an idle, stopped sandbox starts it (measured 0.81 s including the take-out) — `exec` needs it running.
  That also restarts its idle clock; the reaper stops it again later.
- Each turn costs two `docker exec` calls (`mkdir` + `find`) before and one `find` after.
- What a sandbox can already read (its slot mount, the `/use` tree) it can also put in `outputs/`; the download adds no
  reach the sandbox does not already have. The slot mount itself is qp0048's open item.
