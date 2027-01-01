# sz49n6. `flow_api` attaches a sandbox file to a new Flow task — Decision Record

> Date: 2026-12-11
> Affects: `../spec/claude_agent_harness.md` (I19) · `server/src/modules/flow/FlowAttachments.ts` · `server/src/modules/flow/FlowApiService.ts` · `server/src/controllers/flow-mcp.controller.ts` · `server/src/modules/flow/FlowTurnService.ts`

## 0. Summary / TL;DR

[9ap4lk](9ap4lk-flow-api-attaches-a-sandbox-file-to-a-comment-by-path.md) (3) opened `flow_api`'s `files` on a comment and a
reply only, and kept tasks closed until one call showed the personal task endpoint takes them (#2061). The call showed it: `POST
/user/posts/projects/{projectId}/tasks` attaches `files` and `imageFiles`, with none of a comment's limits. `files` now also
goes to that endpoint. A task's files are held to Flow's name and extension rules and, together, to the app's existing bound on
files taken out of a sandbox; no count or per-file limit of the app's own is set.

## 1. Context

- **Measured 2026-12-11** on a test project, with a personal key: the small files through `flow_api` with the attachments written
  into the body, the sizes and counts by calling Flow's API directly.

  | Call | Flow's answer |
  |---|---|
  | `files` (a txt) and `imageFiles` (a png) | 200; the txt in `attachments`, the png in `imageAttachments` |
  | `a.csv` | 400 `VALIDATION_ERROR` 「허용되지 않은 파일 형식입니다.」 |
  | 2,097,152 and 2,097,153 bytes | 200 both, attached |
  | one file of 20,000,000 bytes | 200, attached |
  | two files of 12,000,000 bytes (a body of 32,000,244 bytes) | 200, both attached |
  | 6, 20, 50 and 100 `files`; the same of `imageFiles` | 200, all attached |

- So a task has no per-file 2 MiB and no five of each kind; the extension check is a comment's. No request-wide limit showed
  within those sizes; larger ones were not tried, and Flow's upper bound for a task is not known.
- A task's create requires `status` (`request`, `progress`, `feedback`, `complete`, `hold`); without it Flow answers 400.
- `AccessToolFiles` already bounds what any tool takes out of a sandbox at 25,000,000 bytes together when the tool names no bound
  of its own (`MAX_SEND_BYTES`), before a file is read into memory.

## 2. Decision

| Decision | Value |
|---|---|
| (1) Where `files` goes | A comment, a reply, and now a task's create: `POST /user/posts/projects/{projectId}/tasks`. A post, a subtask, a chat message and a schedule stay refused |
| (2) What a task's files meet | The name rules and the extension lists of a comment (Flow's own, the csv refusal measured); the files together within `AccessToolFiles`' default bound, 25,000,000 bytes. No per-kind count and no per-file size — Flow has none that was found, and a figure of the app's own would be a guess |
| (3) A task's own body | Not checked, as before: attachments written into it go as written and Flow answers for them. The body check of 9ap4lk (5) stays a comment's and a reply's |
| (4) The model's guidance | The tool's description says a task takes files without a count or per-file limit, the 25MB together, and that a task's body needs `status` |

## 3. Alternatives

- **A task held to a comment's five and 2 MiB.** It refuses what Flow is measured to take.
- **A count or per-file limit of the app's own.** No measurement supports one; the existing bound already keeps a call's memory
  and Flow's request size inside what was measured (32 MB of body took 24 MB of files).
- **Open posts with tasks.** No call has tried the post create with `files`.

## 4. Consequences

- A task can carry a file of up to 25 MB, where a comment takes 2 MiB; a report too large for a comment can go on a task.
- Flow's request limit for a task above the measured sizes is not known; the app's 25 MB stays under what was measured.
- Test tasks and posts are removed in Flow's own screen; the API has no route that deletes them.
