# 9ap4lk. `flow_api` attaches a sandbox file to a Flow comment by path — Decision Record

⚠️ **Partially superseded** (2026-12-11) — the 2,000,000-byte limit of (5) and (6): a call measured Flow's limit as 2,097,152 raw bytes, and that is the limit now.

⚠️ **Partially superseded** (2026-12-11) — (3): a task's create now takes `files` too, measured to have none of a comment's limits.

> Date: 2026-12-09
> Affects: `../spec/claude_agent_harness.md` (I19) · `server/src/modules/flow/FlowApiService.ts` · `server/src/modules/flow/FlowAttachments.ts` (new) · `server/src/controllers/flow-mcp.controller.ts` · `server/src/modules/flow/FlowTurnService.ts`

## 0. Summary / TL;DR

Flow takes an attachment only as Base64 text in the request body, which a model cannot write for a file of any size (#2061: a
1.6 MB report could not be put on a task comment). Following [3xmrlr](3xmrlr-flow-is-called-with-each-persons-own-key.md), `flow_api`
gets one optional argument, `files`: **paths** in the conversation's working directory. The app takes each file out of the sandbox
the way `filebox_upload_file` does ([zb6vj6](zb6vj6-the-app-uploads-a-sandbox-file-to-filebox-by-path.md)),
puts it into the comment's `files` or `imageFiles`, and sends it as that person. Only a comment or a reply takes it; more than
five of either kind, a file over 2,000,000 raw bytes, or a name Flow would refuse is refused **before** any call — also when the
attachments are written into the request's own `body` — and nothing is shortened, renamed, recompressed or sent by another route.

## 1. Context

- **What Flow's developer documentation says** (api.flow.team, read 2026-12-09 from its page bundles — the pages are drawn by
  script):
  - `POST /user/comments/{postId}` and `POST /user/comments/{postId}/replies/{commentId}`: `contents` required; optional `files` and
    `imageFiles`, **at most 5 items each**, each `{fileName, fileContents}`; "each attachment can be up to **2MB**"; `fileName` 1–100
    characters without `\ / : * ? " < > |`, with an allowed extension; `fileContents` Base64. `files` and `imageFiles` take disjoint
    extension lists (a PNG is only an image file; a CSV is neither). The answer carries no file information.
  - `POST …/posts` and `POST …/tasks` list `files` and `imageFiles` of the same shape, without the 2MB, the 5, or the extensions.
    That the personal `/user/…` task endpoint takes the same body is inferred from how the page is built, not stated.
  - Subtasks, chat messages, schedules and to-dos take no file. The drive route is two calls around a direct S3 PUT and files
    into the person's "My Drive"; no field links a drive file to a post or a comment.
  - A subtask's `taskId` is the parent task's own number (example: `/tasks/319001/subtasks`, whose `parentPostId` is 319000), not
    its post number. It does not matter here — a subtask takes no file.
- **Not verified**: whether the 2MB is measured on the decoded bytes or on the Base64 text; what Flow answers to an attachment
  over a limit; that the documented request works as written. No call was made with a key.
- A model can emit about 13 KB of tool argument; the bytes must not pass through it, which `filebox_upload_file` already solved for
  filebox.

## 2. Decision

| Decision | Value |
|---|---|
| (1) The argument | `files` on `flow_api`: an array of paths in the sandbox's working directory. Empty or absent is no files. `body` must not carry `files` or `imageFiles` itself when `files` is given. Without `files`, a comment's or a reply's `body` that carries them itself meets the rules of (5) — valid ones go out as written, so writing them there is no way around the rules; for any other path the body is untouched, as before |
| (2) How the bytes move | The existing `AccessToolFiles.takeIn`: anywhere in the working directory, one regular file, taken out as a tar the sandbox account wrote; a link or a directory is refused. The bytes pass through neither the model nor the log |
| (3) Where it goes | A comment or a reply only: `POST /user/comments/{postId}` and `POST /user/comments/{postId}/replies/{commentId}`. Any other path is refused with the sentence saying so. Posts and tasks are not opened: their limits are undocumented and the personal endpoint's body is inferred; they wait for one verified call |
| (4) Which field | By the extension of the file's name: Flow's list for `files`, or its list for `imageFiles` — the lists are disjoint, so a file has one place. An extension in neither is refused by name |
| (5) What is refused before any call | More than five documents or more than five images (ten in all); a name over 100 characters or with a character Flow forbids; an extension in neither list, or an image in `files` and a document in `imageFiles`; `fileContents` that is not Base64; a file over 2,000,000 raw bytes, counted on the bytes `AccessToolFiles` took out of the sandbox (or the decoded `fileContents`), never on the name. Each says which file and why. Nothing is shortened, renamed, recompressed, split or sent by the drive route |
| (6) The numbers | 5 of each kind: Flow's documented limit per field. 2,000,000 raw bytes a file (decided 2026-12-09): Flow says "2MB" and states neither whether it is decimal or binary nor whether it is measured on the raw bytes or on the Base64 text — **none of that is verified**; the app takes the conservative decimal figure on raw bytes and leaves the rest to Flow's own answer. 100 characters: Flow's |
| (7) The answer | Flow's status and body as they come, as for every `flow_api` call |
| (8) What is logged | Counts only (`files` and `images`). Never the key, a name or a byte of an attachment; a failed call logs the error's name and code, not its message |

## 3. Alternatives

- **Flow's drive upload** (presigned URL, S3 PUT, finalize). The file would reach the person's drive, but no documented field attaches
  it to a comment, so it would not answer #2061. Not a fallback either: a file the comment cannot carry is refused, not diverted.
- **Let the model write the Base64.** Impossible beyond a few kilobytes; a file of 100 KB is 130 KB of text.
- **Shorten, rename or recompress to fit.** The person asked for that file. A silent change reports success for a different thing.
- **Open posts and tasks now, with the documented shape.** The shape is documented; the personal endpoint taking it and its limits
  are not. A write in a person's name should wait for one verified call.

## 4. Consequences

- The attachment path is **not exercised against Flow**: it needs a call with a test key on a throw-away comment, which no
  session has authorisation for. Until then the first real use may be refused by Flow, whose answer comes back as it is.
- A file between about 1,500,000 and 2,000,000 raw bytes is sent and may still be refused by Flow if it measures the Base64 text; its answer returns as it is. The app does not claim to know which reading is right.
- The extension lists are copied from the documentation and may change; Flow's own refusal is the answer when they do.
- A file type in neither list (a CSV, a Markdown file) cannot be attached; zipping it is the person's step.
- Revisit when a verified call settles the basis of the 2MB and whether the personal task endpoint takes `files`; then the figure can be set to what Flow measures.
