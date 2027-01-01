# zb6vj6. The app uploads a sandbox file to filebox by path — Decision Record

> Partly superseded 2026-12-13 by [mssfft](mssfft-the-app-reads-one-general-filebox-file-into-the-sandbox.md): §2.2 "No read … stay on filebox's own MCP" — the same server now also reads one general filebox file into the sandbox (`filebox_read_file`). Retracting stays on filebox's own MCP; the rest stands.

> Date: 2026-10-01
> Affects: `../spec/claude_agent_harness.md`(I19) · `server/src/modules/filebox/FileboxUploadService.ts` · `server/src/controllers/filebox-files.controller.ts` · `server/src/modules/filebox/FileboxTurnService.ts` · `server/src/config/filebox.properties.ts` · `server/src/modules/orchestrator/SandboxOutputs.ts` · `server/src/modules/orchestrator/OrchestratorSandboxService.ts`(`takeOut`) · `server/src/app.ts`

## 0. Summary / TL;DR

A conversation could put only a tiny file into filebox: `filebox_upload` takes the content inline, and a model can write
out about 13KB as a tool argument (filebox issue #6). Now a turn that picked filebox also gets
`filebox_upload_file`, a tool the app answers itself: it takes **paths** in the sandbox's working directory, the app takes
each file out of the sandbox as a tar over `docker exec` and posts the batch to filebox's `POST /upload` from the host.
The bytes never pass through the model. No size cap of the app's own; the call has 30 minutes.

## 1. Context

- **The ceiling is the model's, not filebox's.** filebox accepts 48MB in a tool call and 2GB a file over `/upload`; the
  inline route stops at what a model can emit (#6, a 2.57MB PDF that could not be sent).
- **The agent door is per box, and only this box holds it**. The sandboxes behind the app
  cannot reach filebox (the wall, [qp0028](qp0028-conversation-sandbox-orchestrator.md)); the app on the host can.
- **control-plane's review on #6** recommended this shape (option 2, extended to the agent's own outputs) and noted it
  does not reopen filebox #1's objection to a path parameter: that was filebox reading arbitrary host paths; here the
  path is confined to the sandbox's own files, which the agent could already send inline.
- **The app already takes a file out of a sandbox safely** — the result chip's download
  ([qp0049](qp0049-sandbox-outputs.md)): a tar written inside the container, which must hold exactly one regular file.

## 2. Decision

1. **A second server on the filebox turn**, `filebox-files` at `/mcp-relay/filebox-files`, answered by the app (the frame
   of the facts and preview tools). It rides on the turn's filebox token, so a turn holds both filebox servers or neither,
   and it is refused on any other token.
2. **One tool, `filebox_upload_file`** — `project`, `paths`, `restricted`. Several paths make one batch. No read, no
   retract, no audience: those stay on filebox's own MCP, and the box is in no audience.
3. **Anywhere in the working directory** (decided 2026-10-01) — relative to it, or absolute under it. What the
   sandbox holds the model could already send inline; restricting it to `outputs/`·`attachments/` was the alternative.
4. **Taken out the chip's way.** `tar -c` by the sandbox account inside the container, resolved there; the archive must
   hold one regular file named like the path. A link, a directory or a missing file is refused with one sentence.
5. **Posted from the host as the box.** `POST /upload` on the same door as `qplay.filebox.mcp-url` (its last segment
   replaced), no credential and no identity added — filebox records `agent-q-play-sandbox`, as for the relay.
6. **filebox's limits, not the app's** (decided 2026-10-01). The one bound is time: taking every file out and
   posting the batch share **30 minutes** (decided 2026-10-01). The tars sit in a host temp directory for the
   call and are deleted after it.

### The numbers

| Value | Grade | Ground |
|---|---|---|
| no app cap (filebox's 2GB a file, 10GB a batch) | decided 2026-10-01 | Chosen when asked over 500MB and 100MB a call |
| 30 minutes a call | decided 2026-10-01 | Offered with "filebox's limits as they are" |

## 3. Alternatives

- **The relay forwards `/upload`** (#6 option 1) — the sandbox would send the bytes through the public edge, capped at
  22MB there, and above that needs a large-body entrance from the internet. control-plane's review preferred this one.
- **Inject the tool into filebox's own `tools/list` on the relay** — one server instead of two, but the relay stops being
  a pass-through and would have to rewrite filebox's answers, including streamed ones.
- **Only `outputs/` and `attachments/`** — keeps the roster file and cloned repositories out of reach of this tool, but
  not of the inline one. Not chosen (2026-10-01).

## 4. Consequences

- **The host's temp directory holds a batch while it is sent** — up to filebox's batch limit, on the app's disk.
- **The uploader is still the box**, not the person ([vjcn49](vjcn49-filebox-reaches-a-conversation-through-the-apps-relay-when-it-is-picked.md) §4).
- **filebox's tool description** names `filebox_upload_file` for a file that cannot be inlined (filebox #6); without it
  the model would still look for `POST /upload`.
- **On staging** the call fails as the relay's does, with "filebox is not reachable".
