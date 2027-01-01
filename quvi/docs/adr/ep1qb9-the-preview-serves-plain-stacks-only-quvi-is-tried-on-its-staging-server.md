# ep1qb9. The preview serves plain stacks only — quvi is tried on its staging server — Decision Record

> Date: 2026-11-27
> Affects: `../spec/preview.md` · `../spec/console_chat.md` (I45) · `../spec/chat_delivery.md` (I21a) · `../cp_share/deployment.md` · `server/src/modules/preview/` · `server/src/controllers/preview-mcp.controller.ts` · `sandbox/Dockerfile` · `sandbox/quvi-dev/` (removed) · `.claude/skills/quvi-drift-check/` (removed)
> Supersedes: [qp0185](qp0185-preview-attaches-with-its-repository.md) (1) for quvi

## 0. Summary / TL;DR

Decided 2026-11-27: the preview tool (`preview_start`, `preview_stop`) stops serving quvi. The quvi line previews, the
per-line staging templates and their copies, the seed user and its card, the line's API key and LLM key file entering
the sandbox, the quvi settings argument, `refresh`, and the customer-variant mode are removed, with `quvi-dev` and the preview
PostgreSQL. The preview stays for the plain-stack repositories — today homepage — where looking at the screen in a
browser is nearly the whole review, and attaches only to a conversation that picked one. A quvi change is tried on
quvi's shared staging server, `test.daquv.com`, after it passes CI and merges.

## 1. Context

- **quvi's production is not reached by a merge.** quvi is an on-premise data agent; what a customer runs is an
  air-gapped release package. A merge to quvi `main` deploys only to the shared staging test server `test.daquv.com`.
  Most code can pass CI and be tried there; a bad merge costs a follow-up fix PR, not a customer.
- **Acceptance already happens on staging.** People run their acceptance tests on `test.daquv.com` (quvi issues
  labelled `acceptance-test`, e.g. daquv-core/quvi#7749, #7787). It has what a preview lacks: connected DB Sources, the
  vLLM path (the decoding processor, the Decision Head) and accumulated Trace data.
- **Measured 2026-11-27.** In a q-play conversation, on a quvi `main` preview seeded as `qv_dev` at commit
  `f789af3923`, agents driving the UI to complete tasks were blocked 6–10 steps per run. The preview has no usable DB
  Source (their key files live only on the staging server and never enter the sandbox — `preview.md` I3), no vLLM path,
  no Trace turns of the nodes the tasks needed, Test Cases without Gold SQL, Effort Preset off, and a seed user without
  editing roles who cannot grant roles to itself. The staging copy also carried live outbound settings — a real SMTP
  relay enabled, an external webhook with a stored authentication header — that had to be removed by hand before a
  write was safe.
- **An agent reaches staging directly.** The q-play sandbox box's address is one of the trusted sources of
  `test.daquv.com`'s login door (control-plane `ansible/roles/test_web`, `test_web_trusted_sources`), so an agent in a
  conversation reaches quvi's own login there. Agent testing moves there with a dedicated account — quvi-review's
  change, not this repository's.
- **A customer-variant has its own development server.**

## 2. Decision

| # | Decision | Value | Evidence | Basis |
|---|---|---|---|---|
| 1 | What the preview serves | Plain-stack repositories only (today homepage) | decided 2026-11-27 | For a plain stack the screen in a browser is nearly the whole review; for quvi it is a fraction of what staging offers |
| 2 | When the tool attaches | Only to a conversation that picked a plain-stack repository; quvi no longer brings it. A session with no setup carries it as before (ADR qp0185 (2)) | decided 2026-11-27 | A conversation about quvi has nothing left to preview |
| 3 | `preview_start`'s arguments | `repo` only, `homepage` when absent; `line`, `seed_user`, `mode`, `env` and `refresh` are gone | decided 2026-11-27 | Each served only the quvi preview |
| 4 | Removed with the quvi path | The per-line templates and copies and the preview PostgreSQL behind them, the seed-user card, the line's deployed API key and relay-only LLM key file, the quvi settings argument, the customer-variant shell's files and seed, `quvi-dev` in the sandbox image, the `quvi-drift-check` skill | decided 2026-11-27 | Nothing else uses them |
| 5 | Kept for homepage, unchanged | The empty MySQL database and its own login, the port and the forwarder, `up.sh` / `down.sh`, one preview per conversation, the 1-minute reconcile | decided 2026-11-27 | The homepage path works exactly as before |
| 6 | Stored data | `conversation_preview`'s `line`, `seed_user` and `mode` stay and are written null; dropping them is a later migration | follows (4) | Expand-only; a schema change is not needed to stop writing them |
| 7 | Where a quvi change is tried | `test.daquv.com`, after CI and the merge | decided 2026-11-27 | It already has the data, the DB Sources and the model path a task needs |

## 3. Alternatives

- **Make the preview match `test.daquv.com`.** A relay for DB Sources, a vLLM path, neutralising outbound settings on
  every copy, test accounts with editing roles. Rejected: a large and permanent cost to rebuild what staging already
  has, and it would drift from staging the day it was done.
- **Keep the quvi preview for people only, and send agents to staging.** Rejected: it keeps all the machinery — the
  templates, the staging dump credentials, the key handling, the launcher — for the smaller half of its use.

## 4. Consequences

- "Bring this quvi branch up and try it" before a merge is gone, for people and agents alike. Accepted.
- The app no longer reads a quvi line's deploy `.env` for a preview, no longer dumps a staging database, and no longer
  reads a deploy `.env`'s `KEYS_DIR` on the runner's box; control-plane may drop what it provided only for those
  (`../cp_share/deployment.md`).
- The preview PostgreSQL container (`q-play-preview-pg`) and its volume are no longer started or administered by the app.
  The app does not remove them; that is a hand step on the sandbox box. The work base's `preview-db` directory, which
  held its dumps, is no longer kept from the orphan sweep.
- A quvi preview that is up when this deploys stays until its conversation sandbox stops; its row is then removed as
  any other. A seed-user card still in a conversation answers as a button that cannot be handled.
- The sandbox image no longer has `quvi-dev` or `/app/keys`; its tag changes with the `sandbox/` tree.
