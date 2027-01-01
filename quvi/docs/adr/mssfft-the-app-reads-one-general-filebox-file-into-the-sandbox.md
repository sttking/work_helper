# mssfft. The app reads one general filebox file into the sandbox — Decision Record

> Date: 2026-12-13
> Affects: `../spec/claude_agent_harness.md`(I19) · `server/src/modules/filebox/FileboxReadService.ts` · `server/src/controllers/filebox-files.controller.ts` · `server/src/modules/filebox/FileboxTurnService.ts` · `server/src/config/filebox.properties.ts` · control-plane #925 (item 2)

## 0. Summary / TL;DR

A conversation could put a file into filebox but not take one out: the read stayed on filebox's own MCP, which serves
no bytes ([zb6vj6](zb6vj6-the-app-uploads-a-sandbox-file-to-filebox-by-path.md) §2.2). Now the app's `filebox-files`
server has a second tool, `filebox_read_file`: given one filebox file URL as FILES.md or an upload answer prints it, the
app GETs `/files/<project>/<batch>/<name>` from filebox's agent door, from the host, and writes the bytes into the
conversation's working directory (`attachments/` unless the call names a directory), overwriting nothing. The model gets
the path, the size and the content type, never the bytes. filebox's nginx decides what may be read; the app refuses
first what nginx would refuse anyway. One file per call, 100 MB at most, 30 minutes, and the same gate as the filebox
pick.

## 1. Context

- **The need** (control-plane #925 item 2): seminar decks and similar material already sit in filebox; a conversation
  asked to work on one had no way to get it into its sandbox. The sandboxes cannot reach filebox (the wall,
  [qp0028](qp0028-conversation-sandbox-orchestrator.md)); the app server's box can.
- **The agent door already serves files.** filebox's internal listener, the one only `q-play-app` may knock on,
  serves `/files/` as static files and answers
  403 for `/files/<project>/restricted/…`, `/files/<project>/private/…` and any caller its address map cannot name, and
  404 for a dot-prefixed path. filebox itself needs no change.
- **The upload by path set the shape** (zb6vj6): a tool the app answers itself, riding on the filebox turn token, moving
  bytes between the sandbox and filebox without the model carrying them, with no credential and no identity added — the
  door names the box, `agent-q-play-app`.

## 2. Decision

1. **A second tool on `filebox-files`**, `filebox_read_file` — `url`, and an optional `dir` inside the working
   directory. Nothing else moves: the same server, the same token, so a turn has both tools or neither.
2. **The agent door is fetched, not the URL given.** The URL is taken apart and rebuilt on the agent door's origin (the
   filebox MCP address with its path dropped) as `/files/<project>/<batch>/<name>`, each segment re-encoded. One plain
   GET from the host, no credential, no identity header.
3. **nginx is the authority; the app's checks are defence in depth.** Before any request the app refuses: a host other
   than `https://files.daquv.com` or the agent door's own origin, userinfo, a query, an encoded slash or a backslash, a
   path not under `/files/`, and — after percent-decoding — any segment that is empty, `.`/`..` or dot-prefixed, holds a
   control character, or is `restricted` or `private`. It checks the raw text, before a URL parser would resolve `..`
   for it. A refusal from the door (403) or a missing file (404) is passed to the model as an answer and not retried.
   **No redirect is followed** — a 3xx is answered as such.
4. **Single files only** (decided 2026-12-13). Exactly three segments after `/files/`: project, batch, file. A batch URL
   (two segments, or a trailing `/`) is refused with a sentence telling the model to find the file URLs in FILES.md or
   through `filebox_projects` and read them one at a time. No directory listing and no parsing of nginx's autoindex.
5. **100 MB a file** (decided 2026-12-13), counted as 100 × 1024 × 1024 bytes. A `Content-Length` above it is refused
   before the body is read; without one, the body is streamed to a host temp file and cut off the moment it passes the
   cap. The whole call has **30 minutes**, the upload's bound.
6. **Written the way an access-tool file result is**:
   under the directory asked for, under the file's own name made safe, beside an existing one as `name (2).ext`, put
   into the sandbox as a tar extracted by the sandbox account. The answer is `{path, size, content_type}`.
7. **The same gate as the filebox pick** (decided 2026-12-13): a turn whose setup picked filebox, on a server with the
   filebox address, on the turn token pinned to filebox. No role or list check of its own — what the box may read is
   what anyone in such a conversation may read.
8. **Logged without content**: the speaker's email, the session, the URL as given, the bytes and the status.

### The numbers

| Value | Grade | Ground |
|---|---|---|
| 100 MB a file | decided 2026-12-13 | Large enough for decks and documents; bounds the app host's temp disk and the sandbox's volume per call |
| one file a call | decided 2026-12-13 | A batch read would need a listing, which the door only offers as HTML |
| 30 minutes a call | mirrors zb6vj6 | The upload's bound, so the two directions behave alike |

## 3. Alternatives

- **Leave reading on filebox's own MCP** (zb6vj6 §2.2) — it has no tool that hands over bytes, and inlining a file into a
  tool answer would put it through the model, the ceiling #6 ran into the other way.
- **Let the sandbox reach the agent door** — breaks the wall, and the door would name every sandbox as the app's box.
- **Read a whole batch** by parsing the autoindex page — ties the app to nginx's HTML and multiplies the size question.
  Not chosen.
- **Trust nginx alone** — it is the authority and stays so; the app's checks cost nothing and keep a URL nginx would
  refuse from ever leaving the app, and they still hold if the door's rules were ever loosened by mistake.
- **A role or list check** in addition to the pick — not chosen; filebox's general grade is readable by any agent the
  door admits.

## 4. Consequences

- **A file downloaded is on the app host's disk for the call** (up to 100 MB), then in the sandbox's volume.
- **What the door serves is what any conversation that picked filebox can read** — the general grade of every project.
  Confidential material stays out of reach only by being uploaded restricted or private.
- **Staging**: a server with the address but without the door's grant gets 403 or a connect failure, answered as such.
- **zb6vj6 §2.2's "no read … stay on filebox's own MCP"** no longer holds for reading a file; retracting does.
