# t4vq9s. An image in an MCP tool result is shown to the model — Decision Record

> Date: 2026-12-23
> Decision: an image block in an attached MCP server's tool result is shown to the model, under the rules `view` already follows — a user message after the tool results in the self-run loop, the tool result itself through the relay.
> Rejected: images inside the provider's tool result — some providers take only text there; saving the image into the workspace for the model to `view` — a second call for every look, and nothing for a turn with no workspace; a switch per server — the person's image floor already answers it
> 영향 도메인: sandbox, orchestrator_adapter

## 1. Context

MCP lets a tool answer with an image. quring read only the text of a result and put `[IMAGE image/png, N bytes]` in the image's place, so a
server that answers with a screenshot or a drawn chart could be attached but not used: the model saw the size of a picture. The one way an
image reached the model was the shell's `view` on a workspace file.

## 2. Decision

- The self-run loop shows the images of a result the way `view` does: in a user message after that iteration's tool results. The message says
  the image is the tool's output, so a picture's words are not read as the person's.
- An orchestrator with tools of its own receives the images as MCP image blocks in the relay's result; it knows how to show them.
- The gates are the ones `view` has: the person's image floor, and in the self-run loop whether the model takes images. A result whose images
  are not shown says so in its text.
- Three images a result, 5MB each. A turn of the self-run loop keeps at most 20 images and 20MB; past either the oldest become placeholders
  until half is left.
- The format is decided from the bytes, not from the server's `mimeType`.

## 3. Why

- Reusing `view`'s path keeps one rule for what a picture may do: where it stands, how long it lives, and who may close it.
- `view` rarely opens more than a few files in a turn. A server that drives a screen answers every step with a picture, and each stays in every
  later request of the turn. Past the provider's request limit the turn cannot continue at all, so the loop drops the oldest itself. It drops
  half at once, not one per look, because each change to an earlier message loses the provider's prompt cache from there on.
- A provider refuses the whole request for one image whose bytes do not match its declared format. The image stays in the conversation, so every
  later call of the turn would fail for a reason the model cannot see.

3, 20 and 10 are chosen without measurement; 5MB and the 20MB total follow the providers' limits (5MB an image, 32MB a request with base64).

## 4. Consequences

- **`sandbox.md`** — SBX-I9 covers a tool result's images beside `view`.
- **`orchestrator_adapter.md`** — AGH-I29 names the `image` block among what a server declares.

## Appendix

### Changelog
- **2026-12-23** — Written.
