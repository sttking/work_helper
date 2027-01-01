# 2y2bz9. Flow's attachment limit is 2 MiB of raw bytes — Decision Record

> Date: 2026-12-11
> Affects: `../spec/claude_agent_harness.md` (I19) · `server/src/modules/flow/FlowAttachments.ts` · `server/src/controllers/flow-mcp.controller.ts`

## 0. Summary / TL;DR

[9ap4lk](9ap4lk-flow-api-attaches-a-sandbox-file-to-a-comment-by-path.md) refused a file over a conservative 2,000,000 raw
bytes, because Flow's "2MB" had no stated basis, and said to set the figure to what Flow measures once a call settled it. A call
settled it (#2061): Flow takes a file of **2,097,152 raw bytes (2 MiB)** and refuses one byte more, counting the raw bytes, not
the Base64 text. `flow_api` now refuses a file over 2,097,152 raw bytes, before any call. Nothing else of 9ap4lk changes.

## 1. Context

- **Measured 2026-12-11** on a throw-away post in a test project, with a personal key: four calls through `flow_api`'s `files`
  (a comment with a text file and an image, a comment with 1,600,000 and 2,000,000 bytes, a reply), the size boundary by calling
  Flow's API directly.

  | File | Flow's answer |
  |---|---|
  | 2,000,001 bytes | 200, attached |
  | 2,097,152 bytes (2,796,204 characters of Base64) | 200, attached |
  | 2,097,153 bytes (2,796,204 characters of Base64) | 400 `VALIDATION_ERROR` 「첨부파일 한 개의 크기는 2MB를 초과할 수 없습니다.」 |
  | 3,000,000 bytes | 400, the same sentence |
  | 10,000,000 bytes (13,333,336 characters of Base64) | 500 `INTERNAL_SERVER_ERROR` 「요청 데이터 최대 크기를 초과했습니다.」 |

- 2,097,152 and 2,097,153 bytes have Base64 of the same length and were answered differently, so Flow counts the raw bytes, and
  "2MB" is binary.
- The documented request works as written: both endpoints answered 200 and the files were attached, a PNG as an image.
- The request as a whole has a limit of its own, somewhere between about 4 and 13.3 million characters of Base64. It was not
  measured; whether five files of 2 MiB in one call pass is not known.

## 2. Decision

| Decision | Value |
|---|---|
| (1) The limit a file | 2,097,152 raw bytes — Flow's own, measured 2026-12-11. Counted as before, on the bytes `AccessToolFiles` took out of the sandbox (or the decoded `fileContents` of a body that carries them itself); a file over it is refused by name before any call |
| (2) The limit a request | None in the app. Its value is not known, and a figure of its own would refuse calls Flow takes or pass calls Flow refuses; Flow's answer comes back as it is, as for every `flow_api` call |

## 3. Alternatives

- **Keep 2,000,000.** It refuses files of 2,000,001–2,097,152 bytes that Flow is measured to take, for no reason left.
- **Refuse a call whose files add up past a guessed total.** The total is not measured; a guess is a number nobody can defend.
  Measure it first if a refusal before the call is wanted.

## 4. Consequences

- A call carrying several large files may be answered by Flow with a 500 「요청 데이터 최대 크기를 초과했습니다.」; it returns to the
  model as it is, and sending fewer files a call is the way through.
- Posts and tasks are still not opened ([9ap4lk](9ap4lk-flow-api-attaches-a-sandbox-file-to-a-comment-by-path.md) (3)): no
  call has tried the personal task endpoint with `files`.
- Flow's API has no route that deletes a post or a comment; test content is removed in Flow's own screen.
