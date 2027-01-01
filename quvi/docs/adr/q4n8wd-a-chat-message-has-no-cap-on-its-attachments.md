# q4n8wd. A chat message has no cap on how many files it carries — Decision Record

> Partly superseded 2026-11-13 by [snx6yd](snx6yd-a-conversation-attachment-is-up-to-100mb.md): row (3)'s file size — one file is 100MB. The rest stands.

> Date: 2026-10-28
> Affects: `../spec/console_chat.md` (I17) · `server/src/modules/webchat/WebChatUploadStore.ts` · `server/src/controllers/web-chat.controller.ts` · `server/src/modules/chat/ChatAttachmentService.ts` · `web/src/chat/composer.tsx`

## 0. Summary / TL;DR

The chat screen no longer refuses a message for carrying too many files. Each file is still 20MB at most and is
still kept 7 days. The urgent alert keeps its own cap of 5 files (`../spec/urgent_alert.md`); this decision does not
reach it.

## 1. Context

- [ADR qp0022](qp0022-console-chat.md) row 11a set "5 per message" and called it the same value as the existing input
  attachment cap. Nothing in that row measures anything: the number was inherited.
- By the time of this decision the two places that held it pointed at each other. The upload store's constant said
  "the same value as the consumer's input cap", and the consumer (`ChatAttachmentService`) held 10 images and 10
  files, with a comment that the screen's 5 meant it was never reached. Neither was the reason for the other.
- The request limit at the edge nginx (22m, control-plane's) does not bound the count. The upload route takes one
  file per request and stops at the 20MB store cap; the 22MB is headroom for that one file's multipart headers
  (console_chat I17). A message with many files is many small requests.
- Storage does not bound it either. Measured in ADR qp0022 row 11b (2026-09-28): 8 successful uploads in a week and
  597GB of disk free, with a 7-day retention.
- A person asked for the cap to go ("this is illogical"), and the only reason found for it was that it had always
  been 5.

## 2. Decision

| # | What | Decision | Basis | Why |
|---|------|----------|-------|-----|
| (1) | The count of files on a chat message | No cap | decided 2026-10-28 | No constraint found in the code, the edge or the disk. The number was inherited, not derived |
| (2) | The consumer's own counts (10 images, 10 files) | Removed with it | follows (1) | Left in place they would turn the 11th file away, with a reason, on a screen that no longer says "5" |
| (3) | The file size (20MB) and the retention (7 days) | Unchanged | — | They have reasons (ADR qp0022 11a, 11b); this decision does not touch them |
| (4) | The urgent alert's 5 files | Unchanged, as a constant of its own | — | It was reading the chat's constant. The request was about the chat; the alert's number is a separate decision |

## 3. Alternatives

- **Raise it to 10 or 20.** The smallest edit, but it would only replace one number nobody derived with another.
- **Keep 5 and note it as arbitrary.** Honest, but leaves the refusal the person objected to with no reason behind it.
- **Share a single constant between the chat and the urgent alert.** That is how the alert came to carry the chat's
  number without anyone deciding it; the two are now separate.

## 4. Consequences

- A message with a great many files now reaches the sandbox with all of them. Each file is read only if the agent
  opens it, but the attachment block in the prompt lists every name, so a very long list lengthens the prompt. No cap
  was set for that; if it shows up in practice it is a new decision, with a measurement.
- The composer uploads each file as its own request, so a large batch is that many sequential-or-parallel uploads
  against the 7-day store. Not measured beyond the 2026-09-28 figures above.
- The strings "A message can carry up to N …" and their Korean counterparts are removed with the cap.
