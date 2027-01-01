# qp0035. A capability is a skill, not a mode — the `/spec server` sizing conversation is folded into an orchestrator skill — Decision Record

> Date: 2026-09-23
> Affects: `orchestrator/skills/spec/`(new) · `../spec/claude_agent_harness.md`(§1·§3·I16·I17·§5) · `../spec/async_jobs.md`(I7·§6) · `../spec/code_exploration.md`(I17·§6) · `../spec/ui_ux.md`(I1a·§6) · `../spec/chat_delivery.md` · `../spec/console_chat.md` · `SpecCommandService`·`SpecVersionActionService`·`resources/spec/server-spec-system.txt`·`spec-sessions/`(deleted) · `SlashCommandService`·`SlashCatalog`·`QPlayEventService`·`ChatOrderRouter`·`WebChatController`(call sites removed)

## 0. Summary / TL;DR

Server spec sizing (`/spec server`, #141) is "an instruction + reading two documents + a conversation". The dedicated
service, the version card, the disk session, the direct tool-call form, the drain exception and the holding of a tag
tree path that were attached for it are all stripped out, and it becomes **one skill on top of the orchestrator (ADR
qp0028)** (`orchestrator/skills/spec/SKILL.md` + a document-fetching script). The source documents are read **from quvi
GitHub at a ref (a tag, a line branch or main)** rather than from a version tree on the deploy disk, and when no version
is stated the **latest formal tag is the default** and is stated in the first line of the answer. The word `/spec`
remains as the skill's name, so `/spec server …` works as before. This shape is the precedent — the next candidate of the
same kind is the docmill document conversation (issue #466).

## 1. Context

- **On 2026-09-01 (#141) there was no general conversation entrance to put a skill on.** Natural language could go only
  to code exploration (the `/use` gate, `Bash` blocked) or the PR agent (1:1 with a workspace), so a new capability had to
  build its own entrance and its own session. That is how the sizing conversation became a 562-line dedicated service +
  a 115-line version card + disk session replay + direct JVM tool calls (the sixth call form,
  `claude_agent_harness.md`) + the drain opt-out + "a feature that holds a path for 4 hours".
  `/spec` had neither an ADR nor a spec of its own and its grounds were only code comments.
- **On 2026-09-22, #441 (ADR qp0028) removed that cause.** Plain text goes to a claude inside a per-person conversation
  sandbox, skills live in the slot's user-level `skills/`, and a `/<스킬>` opening does not enter the server's slash
  decision but reaches inside the wall as plain text where claude understands it as a skill. The conversation is claude's
  own session (`--resume`), so no history replay is needed either.
- **There is no code tree inside the wall.** That tree is attached RO only when there is a `/use` pin (qp0028 decisions 1
  and 2). Moving the old way (the deploy disk's version tree as cwd) across as it is would mean typing `/use` before every
  sizing. The `gh` inside the wall is the read-only installation token (contents·metadata read), which can read quvi files
  at a ref — measured 2026-09-23: the tag list and `docs/spec/system/SERVER_SPEC_*.md` on `release/v3.1`, `main` and
  `v3.1.14` are all readable through the API.
- **Every quvi release is a draft** (measured 2026-09-23). "The latest release" has to
  be taken from git tags rather than releases, and the tags include names outside the form, such as `v.3.0.4`, so only the
  `vX.Y.Z` form is counted.

## 2. Decision

| # | Decision | Value | Evidence grade | Grounds |
|---|---|---|---|---|
| 1 | Where the capability lives | An **orchestrator skill**, not a dedicated service or mode. `orchestrator/skills/spec/SKILL.md` carries the instructions of the old system prompt (`server-spec-system.txt`) over as they are and rides the JAR-packed → slot `skills/` copy path (qp0028 decision 7) | decided 2026-09-23 | The request of #466. "An instruction + reading documents + a conversation" is exactly the shape of a skill, and the service, session, call form and drain exception for it were the cost of the days with no entrance |
| 2 | Where the source documents come from | **Read from quvi GitHub at a ref** (`gh api … contents/<path>?ref=<ref>`, the skill's `fetch-docs.sh`). The tag tree on the deploy disk is not used | decided 2026-09-23 | There is no tree inside the wall, and even if there were it would force `/use`. The entanglement with the tag tree reclaim also goes away. That the read-only token suffices is measured (§1) |
| 3 | Choosing the version | The version the user said — `main` · the line `vX.Y` (→ `release/vX.Y`) · the tag `vX.Y.Z`. If none is said, the **latest formal tag** (the highest of the `vX.Y.Z` form) is used as the default and stated in the first line of the answer as `산정 근거: quvi <버전>`. For a version that does not exist or a ref with no sizing spec, it says so and asks back (it does not substitute) | the default and the notation decided 2026-09-23, the tag form filter is measured | From #466's "either ask back or use the latest release tag as a default and state it in the answer", the latter — the same direction as the old instruction's "do not stop producing". Every release is a draft and tags outside the form are mixed in (§1), so a filter is needed |
| 4 | The word `/spec` | The skill is named `spec` so that `/spec server …` works as it did. It is taken out of the server's slash list (`SlashCommandService.COMMANDS`·`SlashCatalog`) — a skill word reaches inside the wall as plain text (qp0028 decision 8) | decided 2026-09-23 | No separate alias code. The `server` sub-verb remains by convention and the argument is a description of the situation |
| 5 | What is stripped out | `SpecCommandService`·`SpecVersionActionService`·the session files (`spec-sessions/`)·the system prompt resource·the version card click routing·the interception of follow-up turns in a thread·the acknowledgement immediate-reply decision·the `/spec` slash entry · the `/spec` share of direct tool calls in the documents (harness)·the drain opt-out (`async_jobs.md`)·the path holding (`code_exploration.md`)·the egress list (`chat_delivery.md`) | measured | All of it existed for this one capability, and a skill inherits the orchestrator turn's discipline (the slot, the fault exit, the model, the drain count) as it is |
| 6 | Continuing the conversation, and caps | No separate session, TTL or turn cap — it uses the orchestrator conversation session's | measured | The old 4-hour TTL and 20-turn cap were caps set because "history replay is charged in full every turn" (mirroring the docmill conversation session), and a `--resume` session does not have that cost |

## 3. Alternatives

- **Using the `/use` pinned tree as the source.** It is the only way to read from disk inside the wall, but it would demand
  `/use quvi <버전>` before every sizing and make the exploration target pin be changed because of sizing. It amounts to
  putting one more gate in front of a feature that takes sales input ("30 concurrent users").
- **Keeping the dedicated service and routing only the call through the orchestrator.** The session, the card and the drain
  exception all remain. Not one of the costs #466 pointed at is reduced.
- **Always asking back for the version.** That is what the old card did. Production stops until an answer is settled, and it
  conflicts with the old instruction's "produce even with insufficient information". With a default + a statement, it starts
  with no asking back, and if the version is wrong it is changed on the next turn.
- **Alias code that leaves the `/spec` slash in the server list and hands it to the skill.** A skill word is already carried in
  `/help` and the `/` candidates and reaches inside the wall as plain text (qp0028). Alias code would put the same job in two
  places.

## 4. Consequences

- A sizing turn is one orchestrator turn — the slot is pinned to the session, and the fault exit, the model and the drain count
  are the turn's. `qplay.orchestrator.turn-timeout` applies instead of the old 5-minute cap.
- The sizing result arrives as a chat bubble (markdown rendered). The old SummaryView card ("산정을 마쳤어요") is gone.
- The skill reads quvi with the `gh` inside the wall — if the read-only token's permissions (contents·metadata) are reduced,
  sizing stops with "the documents could not be fetched". The script's message then goes straight to the user.
- The old `spec-sessions/` directory was a runtime artifact inside the per-account clone — if it is still there it is deleted by
  hand. No DB change.
- The next candidate of the same kind is the docmill document conversation (`docmill-chat.sh`, sessions, replay). This
  ADR is the precedent.
