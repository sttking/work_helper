# snx6yd. A conversation attachment is up to 100MB — Decision Record

> Date: 2026-11-13
> Affects: `../spec/console_chat.md` (I17) · `../spec/business_document_ledger.md` · `../cp_share/deployment.md` · `server/src/modules/webchat/WebChatUploadStore.ts` · `server/src/controllers/webchat-upload.interceptor.ts` · `server/src/modules/chat/ChatAttachmentService.ts` · `server/src/modules/ledger/LedgerFileRules.ts` · `web/src/chat/composer.tsx` · `web/src/ledger/api.ts`

## 0. Summary / TL;DR

One file a conversation takes is now at most 100MB, not 20MB. The ledger's file, whose cap was defined as the chat
upload's, follows it. The 100MB reaches a person only once the edge's and the box's nginx (control-plane's) let a
102 MiB body through on the two upload paths. The other 20MB caps in the app — a turn's result files, the canvas, a
원격 디렉토리's files — are not this decision, nor is the person messages' screen.

## 1. Context

- 20MB was set by [ADR qp0022](qp0022-console-chat.md) row 11a as "the same value as the existing caps": the dev console's
  store and document generation's attachments. Neither exists now — the dev console went with #487, and docmill takes
  files from the conversation's sandbox (`docmill_integration.md`). Nothing measured the number.
- The decision on ledger files, row (4), took the chat upload's cap for a ledger file.
- A conversation is to load data files into the company DB in bulk (the tool is a separate change). Such a file is
  routinely over 20MB.
- What holds an attachment whole in memory, read from the code on 2026-11-13 (derived, not measured):
  - the upload route: multer's memory storage, so one upload is in memory up to the cap plus one byte until the store
    writes it to disk;
  - the turn: each attachment is read whole from the store and written into the turn's attachment directory, one at a
    time; from there to the sandbox is a file copy and a tar stream, never a whole buffer;
  - the ledger: an upload is buffered whole, about twice its size, and a download arrives from the driver as hex text,
    roughly five times the file.
- The request limit in front of the app is the edge's and the box's nginx, 22 MB on 2026-11-13 — control-plane's,
  not this repository's.

## 2. Decision

| # | What | Decision | Basis | Why |
|---|------|----------|-------|-----|
| (1) | One file of a conversation attachment (the chat's upload store) | 100MB | decided 2026-11-13 | Data files for bulk loading into the company DB |
| (2) | The upload route's read | Stops at the store's cap | follows (1) | A larger file is refused with the store's own words before it is held whole (#1178) |
| (3) | A ledger file | 100 MiB | decided 2026-11-13 | Every conversation attachment, and the ledger's cap was the chat upload's |
| (4) | The body the edge and the box's nginx let through on `/webchat/upload` and `/ledger/documents/<id>/files` | 102 MiB | follows (1) | The file plus the same 2 MiB headroom for the multipart headers that 22 gave 20. control-plane applies it (`../cp_share/deployment.md`) |
| (5) | A turn's result files (20MB, ADR qp0049), the canvas (20MB), a 원격 디렉토리's files (20MB, ADR rd7pcn), mail sent with a file (25MB, Gmail's), dictation | Unchanged | — | Not conversation attachments: outputs to the person, the canvas's own, another network path, Google's limit |

## 3. Alternatives

- **Stream the upload to disk instead of memory.** Removes the 100MB held per upload, but changes the route's read
  (multer's storage and the store's write) beyond a limit. Left for when memory shows it.
- **Keep the ledger at 20 MiB.** Its files are documents, not data files, and each stored megabyte costs about 15 MB
  of the database's disk. Not chosen: the decision covers every conversation attachment, and the ledger's
  cap was defined as the chat upload's.

## 4. Consequences

- Until control-plane raises the two paths' body limit, a file over about 22 MB still fails at the edge with a 413 and
  no app log — the screen shows only that the upload failed.
- Up to 100MB of the app's memory per upload in progress, and up to 100MB per attachment while a turn starts. Several
  at once add up; not measured.
- A 100 MiB ledger file is about 1.5 GB of the database's disk with its dumps, and its download peaks at about 500 MB of
  memory (derived ratios, not measured).
- A larger attachment takes longer to put into the sandbox; the put's 90-second timeout was not measured at 100MB on a
  remote runner.
- The person messages' screen keeps its own 20MB check. The store it shares with the conversation and the urgent
  alert now takes 100MB, so a request that skips the screen can attach a larger file to a message or an alert.
