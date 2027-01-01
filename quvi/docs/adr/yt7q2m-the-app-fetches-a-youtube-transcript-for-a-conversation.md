# yt7q2m. The app fetches a YouTube transcript for a conversation — Decision Record

> Date: 2026-10-05
> Affects: `../spec/claude_agent_harness.md`(I19) · `../cp_share/deployment.md` · `server/src/modules/youtube/` (new) · `server/src/controllers/youtube-mcp.controller.ts` (new) · `server/src/db/schema/youtube_fetch.ts` (new, migration 0049) · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/ChatSetupService.ts`

## 0. Summary / TL;DR

A conversation that picks **YouTube 자막** gets one tool, `youtube_transcript`, answered by the app. The app fetches the
video's transcript and page details over ssh from a host the box names — YouTube refuses a cloud address — counts the
fetch in one budget everyone shares, and writes `<id>.txt` and `<id>.meta` into the sandbox's working directory. The
answer says where the files are, not what is in them. The sandbox holds no ssh key and no host name.

## 1. Context

- **YouTube serves a transcript by the address that asks.** A cloud address is refused outright; an on-prem address is
  served until its cumulative volume is too high — knowledge-storage's proxy address was blocked on 2026-08-14 after
  bursts of 24–40 fetches a day, and has run under 20 a day and 8 seconds apart since
  (`knowledge-storage/scripts/yt_transcript.py`).
- **That script is the last thing holding knowledge-storage's work on a host of its own.** It scps itself to an on-prem
  host, runs there and scps the result back, and keeps its budget in a file beside the checkout. A conversation
  sandbox has neither the ssh path nor a checkout that outlives it, so there the budget would start from zero every
  time — which is the outcome the cap exists to prevent.
- **The app server's box already reaches those hosts.** Its account's key is accepted on `res`, and the app's
  container carries that account's `~/.ssh` (measured 2026-10-05: `ssh -o BatchMode=yes res` answers from inside
  `qplay-app-<port>`). The knowledge-storage host's own key is not accepted there (the same day), so the script had
  not been able to fetch since that host was rebuilt on 2026-09-27.
- **The app already answers tools of its own and already puts files into a sandbox** — `filebox_upload_file`
  ([zb6vj6](zb6vj6-the-app-uploads-a-sandbox-file-to-filebox-by-path.md)) and the turn's attachments.

## 2. Decision

1. **A server of the app's own**, `youtube` at `/mcp-relay/youtube`, in the frame of `filebox-files` and
   `access-tools`: its own turn token, pinned, refused on any other.
2. **Only a conversation that picked it, only where a host is named.** It is an MCP choice in the setup, listed when
   `QPLAY_YOUTUBE_SSH_HOSTS` names a host. The budget is small and shared; a conversation that did not ask for the tool
   does not carry it.
3. **One tool, `youtube_transcript`** — `url` (an address or the 11-character id) and `dir` (a directory of the working
   directory, default `youtube`).
4. **Fetched over ssh, nothing left on the host.** `ssh <host> <python> - <id>` with the program on stdin and one JSON
   object on stdout. The hosts are tried in order; a host failing says something about its address, not the video. The
   only part of the call on the command line is the id, checked to be one. The program is knowledge-storage's, kept to
   the letter: the transcript in Korean, else English, else whatever there is; title, channel, upload date and
   description read off the page.
5. **One budget, in the database.** Every fetch is a row (`youtube_fetch`), written before the request goes out — a
   refused request counts at YouTube as a served one. A call past the cap is refused with when one frees; a call inside
   the interval waits it out. Both slots and every conversation count against the same rows.
6. **Written into the sandbox, not answered.** `<id>.txt` and `<id>.meta` (JSON), the names and shapes
   `knowledge-storage/sources/youtube/` holds, put into `dir` the way a turn's attachments are. The answer is the two
   paths, the character count, title, channel and upload date.

### The numbers

| Value | Grade | Ground |
|---|---|---|
| 20 fetches in any 24 hours | carried over | What knowledge-storage has run under since the 2026-08-14 block |
| 8 seconds between fetches | carried over | The same source (it added up to 4 seconds of jitter; not carried) |
| 90 seconds a host | arbitrary | — |

## 3. Alternatives

- **An MCP server on the on-prem host, registered as a shared server** ([6tq0mz](6tq0mz-what-was-in-the-repository-is-context-data-registered-mcp-and-skills-from-a-conversation.md)) —
  no app code, but new software and an open port on a host that has neither, and the transcript would come back through
  the model: tens of kilobytes to be written out again by hand, slowly and not necessarily the same.
- **A forward proxy on the on-prem host, the fetch in the app** — narrows the app's reach to YouTube instead of a shell,
  but changes the host and needs the fetch rewritten for Node. The host is left as it is (decided 2026-10-05).
- **Keep the script and give the sandbox an ssh key** — a shell on an on-prem host inside a wall whose point is that it
  holds no credential, and a budget file that starts empty in every sandbox.

## 4. Consequences

- **The app account's ssh reach is used by a model's tool call.** What crosses is one checked id; the program is the
  app's. The key itself opens a shell on that host, as it did before this.
- **The budget is everyone's.** One person's sweep leaves none for the others that day; the refusal says when one
  frees. The tool's description and hint tell the model not to fetch what is already on disk.
- **A box that names no host has no such tool** — staging, a developer's machine.
- **`youtube_fetch` grows by at most the cap a day** and is not pruned.
