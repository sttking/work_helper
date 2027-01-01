# xf47ps. The chat screen accepts images when the Orchestrator's model takes them — Decision Record

> Date: 2026-11-16
> Decision: The chat screen's attachment picker offers png/jpg/webp/gif only when the model the person's Orchestrator
>   would use is known to take images; unknown or failing means no images. An image is at most 5MB and a session holds
>   at most 5 attachments, with no separate image total. No deployment environment variable switches it.
> Rejected: A deployment environment variable — operators already carry many, and it drifts from the model actually
>   served; keeping `allowImages: false` — a person's screenshots would stay unreadable to chat; opening only the
>   screen — the Orchestrator itself refuses every image today (see Context), so it must learn to look first;
>   a probe at every screen open — a model call per open; a poll or a restart to follow a model change — the probe cache
>   is keyed by model, a new model is a new key; offering images while the answer is unknown or failing — it turns a
>   missing feature into an error in front of the person.
> 영향 도메인: chat_workspace, llm_provider, web_quvi

## 1. Context

The chat screen refuses png/jpg (`allowImages: false`, and an `accept` list with no image types) while it accepts xlsx,
pdf and docx. No recorded reason survives; the chat attachment path predates ADR [p0z6jf](p0z6jf-image-input-is-decided-per-model-by-asking-it.md),
when image input was decided per provider and vLLM/Vertex did not take it.

Since then the Orchestrator opens attachments in its workspace (ADR [exsov2](exsov2-chat-attachments-belong-to-the-orchestrator.md)).
**But it does not look at images.** `ReadFile` shows an image for one turn only in QuviBot, when the node's model takes
images (ADR [h4wq2n](h4wq2n-pptx-opens-and-images-show-for-one-turn.md), `BOT-C33`); the Orchestrator's state answers
"no images" unconditionally, so `ReadFile` refuses every image there. The pieces it lacks already exist: the per-model
verdict, the one-turn follow-up message that the shared node loop drains, and the image cap. The QuviBot console accepts
images; chat neither accepts nor reads them.

Chat attachments are capped at 500KB per file and 1MB in total (`ChatAttachmentResolver`), which almost every photo or
screenshot exceeds, so opening the picker alone would turn most uploads into rejections.

## 2. Decision

- **Limits.** An image is at most 5MB (the narrowest provider limit, and `BOT-C33`'s cap); at most 5 attachments per
  session counting text files too, **fixed at 5** whatever the model. There is no separate total for images — 5 × 5MB
  already bounds it at 25MB. Text limits stay (500KB per file, 1MB in total) and images do not draw on them. Going over
  5 already answers with a message, on the screen (`shared.attachment.maxFiles`) and from the server
  (`CHAT_ATTACHMENT_COUNT_LIMIT`).
- **The Orchestrator learns to look at an image**, the way QuviBot does (ADR h4wq2n D2–D4): whether it can is its
  node's model's verdict, a read image follows the tool results as a message for that turn only, and the next turn keeps
  a placeholder. Without this the screen change would only turn uploads into refusals.
- **Whether the picker offers images follows the model, not a setting.** The server answers the screen with whether
  the person's Orchestrator model takes images, from the existing per-model verdict (`ImageInputSupport`, LLM-I11).
  No deployment environment variable.
- **Which model.** The one the Orchestrator node (not the QuviBot node) resolves for that person: personal override
  over node override over the Universe's language model (ADR [0109](0109-settings-follow-the-universe-axis.md) D6).
  Computing the verdict key `modelType|url|modelName` needs settings only, no model call — the same resolution
  `PipelineStepResolver` does at turn start, taken without a turn; where the deployment does not stand an Orchestrator
  for the person, there is no model to ask and the picker offers no images.
- **Reading the verdict never asks the model on the open path, and only a known "accepts" shows images.**
  - known "accepts" → the picker offers images; known "refuses" → it does not
  - no verdict yet (just restarted, or a model never asked) → **no images**; a background probe for that model
    starts, at most one in flight per model, and the next open of the screen shows what it found
  - a failed probe (unrelated to the image) records nothing, so images stay hidden and a later open asks again
- **A changed model needs no restart.** The verdict is keyed by model, so a new model is a new key with no verdict;
  the steps above run for it. The LLM connection test remains the way to refresh a verdict when the same name is
  served by a different model (ADR p0z6jf §2).
- **A file that still arrives for a model that refuses images** is answered by `ReadFile` as before ("the model does
  not take images").

## 3. Why

- The capability already exists end to end; the missing piece is the screen's own switch, so the cheapest correct fix
  is to let the screen follow the same per-model verdict the Orchestrator uses.
- The mic is the precedent: the server decides whether it stands (`DictationService#availableFor`) and the screen
  draws what it is told. The difference is that dictation is a pure function of settings (name present, provider
  kind), while image input depends on the model itself, hence the learned verdict.
- **Unknown or failing hides the feature, because blocking a feature is better than showing an error.** A person who
  attaches screenshots and gets an answer that the model cannot see them has spent effort for nothing; a button that is
  not there costs nothing. LLM-I11's own rule for an unknown answer ("accepts") serves a different reader — `ReadFile`
  at the moment an image is actually shown — and stays as it is.
- The environment variable would put a second source of truth beside the model actually served.
- **The limits follow how people will use it: several screenshots in one message.** Rough sizes (typical figures, not
  measured here): a full-HD screen capture is 0.3–1.5MB, a Retina or 4K full-screen capture 2–6MB, a phone screenshot
  0.5–2MB, a phone photo 2–5MB. Five ordinary captures fit well inside 25MB; a 10MB total would have rejected five
  Retina captures or a few photos for no system reason, because the frame limit that would justify 10MB does not apply
  to chat (below). The per-image 5MB is the provider's own ceiling and is not ours to raise.
- **Bytes are not what the model pays.** The model's cost is by pixels, not file size (this codebase budgets
  `PER_IMAGE_TOKEN_ESTIMATE` = 1600 tokens per image, ADR 0029), so 5 images are about 8,000 tokens worst case — harmless
  for a large context window, noticeable for a small one. The count is fixed at 5 anyway (see Open).

## 4. Consequences

- **`chat_workspace.md`** — a rule for what the chat picker offers and the image limits; the attachment limits that
  today say 500KB/1MB gain the image exception.
- **`llm_provider.md`** — LLM-I11 gains a reader that never probes on the open path and treats unknown as "no" (its
  blocking probe at the moment an image is shown, and its "unknown means accepts" for that reader, stay), a background
  probe for an unseen model, and an accessor that reads the verdict without asking.
- **`quvibot.md`** — `BOT-C33` says "opening an image" for QuviBot; the Orchestrator's reading of an image is the same
  behavior and is stated where the Orchestrator's file tools are (`nl2sql_runtime.md`), citing `BOT-C33`.
- **`web_quvi.md`** — the chat part learns the answer through quvi, as it does for dictation; it asks quvi, it does
  not decide.
- Code (not part of this record): `allowImages` and the `accept` list in the chat part, the image limits in
  `ChatAttachmentResolver`, a read-only verdict accessor in `ImageInputSupport`, one quvi endpoint beside `/dictation`.

## 5. Intended asymmetries / exceptions

- One verdict, two readers with opposite defaults for "unknown": the picker hides images, `ReadFile` tries them. That
  is deliberate — the picker answers before anyone has committed an upload, `ReadFile` answers after.
- Per-model verdicts live in process memory only (ADR p0z6jf), so after a restart the first open of the screen has no
  image button for a moment; the probe that open starts makes the next open show it.

## Checked after writing (2026-11-17)

- **Chat does not put attachment bodies in the WebSocket frame.** `stageForSession` streams each file to quvi and sends
  a handle, so QuviBot's frame limit does not bound chat. A total for images therefore has no frame reason, which is why
  there is none.
- **Every other size gate on the path already fits 5MB per image:** web_quvi multipart 12MB per file / 15MB per request,
  quvi staging 10MB per file (`quvi.attachment-staging.max-bytes`), the per-person upload inbox 50 files / 100MB.
- **The resolver does not yet tell kinds apart.** `ChatAttachmentResolver` checks every new file against 500KB and sums
  every adopted file into the 1MB total, so images must be classified by name there and given their own 5MB check. The
  screen's `AttachmentManager` has `maxImageBytes` (default 10MB, to be 5MB here).

## Open

- **Guidance by context size.** The requester expects that the picker or the answer should eventually say how many
  images the model's context window can take, as the report path does (`maxImages`); deferred, the count stays 5.

## Settled

- **Retry gap after a failed background probe: one minute per model, fixed.** It is the cooldown
  `ModelTokenCalibration.COUNT_RETRY_BACKOFF` uses for a failed token-count probe, on top of one probe in flight per
  model. It is a cooldown, not a timer: the next open of the screen after the gap asks again. While it runs, images
  stay hidden. Agreed by the requester on 2026-11-17.

## Appendix

### Changelog
- **2026-12-28** — Superseded for quring's conversation by CW-I20 and CW-I21 (#12786): an image is attached as a file whatever the
  model takes, and no count or size limit stands until the deployment sets one; a model is sent a reduced copy of a large image.
- **2026-11-17** — Retry gap settled at one minute; implemented (Orchestrator image reading, the `orchestratorImages`
  ui-policy key, the image limits in the chat attachment check) with specs CW-I20, CW-I21, LLM-I20 and BOT-C33.
- **2026-11-17** — Corrected a wrong premise: the chat Orchestrator did not open images (only QuviBot does); added the
  Orchestrator's image reading to the decision and fixed which node's model is asked.
- **2026-11-17** — Added "Checked after writing" and the retry-gap proposal. Dropped the 10MB image total (screenshots
  several at a time) and recorded the size reasoning. Count fixed at 5, context-size guidance deferred. Changed
  unknown/failing from "offer images" to "hide images" at the requester's direction: block the feature rather than show
  an error.
- **2026-11-16** — Written. Limits and "no environment variable" were chosen by the requester; the model-resolution path
  was settled from the code.
