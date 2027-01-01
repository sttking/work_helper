# qp0028. A plain utterance goes to the orchestrator of a conversation sandbox — the wall is the permission list, `/use` is optional context — Decision Record

> Partly superseded 2026-09-28: (1) `/use` as a read-only context and the code-exploration switch, and (6) the read-only installation token in the wall.
> Partly superseded 2026-09-28 by [qp0048](qp0048-a-sandbox-per-session.md): (3) one container per person over a host working directory — a sandbox is now per conversation session, its state in a volume. The rest stands.
> Partly superseded 2026-09-28 by [qp0058](qp0058-ask-user-question-by-deferral.md): "the only deny inside the wall is `AskUserQuestion`" (Accepted) — it is now on, deferred by a hook and answered by the person.
> Partly superseded 2026-10-01 by [v7k2qd](v7k2qd-a-turn-has-no-length-limit-and-a-drain-hands-it-over.md): (9) "a turn cap of 30 minutes" — a turn has no length limit; one silent for 15 minutes is stopped. The rest stands.
> Date: 2026-09-22
> Affects: `../spec/code_exploration.md`(I2·I2a·§5·§6) · `../spec/claude_agent_harness.md`(I19·§5 `chat.sh`·§6) · `../spec/conversation_model.md`(I1a·I2·I17·§6) · `../spec/console_chat.md`(I13a·§5·§6) · `../spec/github_pr.md`(the read-only token) · `service/orchestrator/OrchestratorSandboxService`·`OrchestratorTurnService` · `service/command/QPlayEventService.routeReadOnly`·`SlashCommandService`·`SkillCatalog`·`SlashCatalog` · `chat.sh` · `orchestrator/` · `db/migrations/20260922_chat_session_orchestrator.sql` · `deploy.sh`

## 0. Summary / TL;DR

**Plain text typed in Chat or console goes to the conversation orchestrator, not to code exploration** — inside a
conversation sandbox, one per person, claude runs with no tool restrictions, and the first capability is `gh` reads
(the completion criterion "나한테 할당된 이슈 조회해줘", issue #441). `/use` has become optional context rather than a
gate (if there is a pin, that tree is attached inside the wall read-only). The wall is the same one as the PR sandbox
but with no preview stack, and the conversation carries claude's own session on with `--resume`, pinning an account
slot per session. The speaker's identity is put in by the server, and the only GitHub credential inside the wall is one
read-only installation token (the write key is outside the wall). Skills live in the user-level `skills/` of
the assigned slot directory and appear as a "스킬" section among console's `/` candidates. The previous path
(exploration + the `/use` gate) comes back with a single switch.

## 1. Context

- **The direction is #398** — claude code is the orchestrator and every utterance goes to claude. #441 is its first piece;
  it was first written as "an experiment putting a gh tool in" and was rewritten on 2026-09-21 as "the entrance is the
  main thing": left as it was, plain text goes to code exploration, and exploration refuses without `/use`
  (`code_exploration.md` I2), so the completion criterion sentence is unreachable in the first place.
- **The previous structure.** Plain text → read-only code exploration (`explore.sh`) — the tools were a `Read/Grep/Glob`
  whitelist, `Bash` was blocked entirely, and the target was one deploy tree pinned with `/use`. The one place claude held
  `gh` was the docmill document conversation.
- **PR mode already moved from "safe by blocking" to "safe by enclosing" on 2026-07-22** (`docs/preview-sandbox-plan.md`).
  The container is the permission list and the allow/deny in `pr.sh` was deleted. That plan's scope was PR mode from the
  start and exploration is not mentioned — exploration remaining as a read-only tool envelope is a leftover, not a design.
- **Measured cost of the wall** (§4 of the same document, 2026-07-22): of the ~9.5-minute cold boot, the only overhead
  specific to the container is the 1–2 minutes of base image pull, and all the rest is the preview stack (build 363s · quvi
  boot 173s · web 28s). claude works immediately through a mount of the host executable and the login is done by mounting
  the configuration directory. On a host where the pull has finished, a wall with no preview stack is a few seconds.
- **The credential premise** (2026-09-21): GitHub calls are one App installation token and personal tokens are on
  hold. Measured in the #441 comments — the org default permission is `read`, so members already read every non-restricted
  repo (`projects` too: collaborators = members). Nothing new is opened through the bot, and "issues assigned to me" needs
  not a personal token but the speaker email → GitHub login mapping (the q-play member sync, ADR qp0007).
- **The account slot premise** (ADR qp0003): claude's login, session (`--resume`) and plan are in one configuration directory,
  and the sandbox mounts only the one assigned slot (decision 6). Exploration picks a slot per call, but only one slot goes
  inside the wall.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) Where plain text goes | **The conversation orchestrator** (switch `qplay.orchestrator.enabled`, on by default). `/use` is optional context, not a gate — if there is a pin, that tree is mounted RO and the path is given, and without one nothing is refused. Turned off, the previous exploration (including the `/use` gate). `/read-only <query>` is exploration regardless of the switch | measured | It is the direction of #398, and the completion criterion sentence is unreachable as long as the `/use` gate exists. There is still no silent default target — with no pin there is no code tree inside the wall. The switch is the rollback path |
| (2) The wall | **The same runtime and the same dedicated network** as the PR sandbox, no tool restrictions (`--dangerously-skip-permissions`), **no preview stack** — no inner dockerd, traefik or quvi key directory, and the entrypoint only waits (`--init` + process mode). The mounts are the conversation working directory (RW), the one assigned slot (RW), the claude executable (RO), the host `gh` static binary (RO) and the `/use` pinned tree (RO, if there is one) | measured | The cost of the wall is entirely the preview stack (§1 measurement). Blocking by a tool list cuts away what can be done along with it and still leaves gaps — exactly the grounds on which PR mode switched. Mounting only one slot is decision 6 of ADR qp0003 |
| (3) Lifetime | One container **per person** (named `q-play-chat-<이메일 slug>-<6hex>`), reclaimed after **2 hours** idle (`qplay.orchestrator.idle-ttl`), with a reclaim cycle of 5 minutes. There is no state inside the container — the conversation record is in the slot directory and the working directory is a host mount. If the slot or the pinned tree changes it is rebuilt on the next turn (by label comparison) | per person is measured / **the 2 hours decided 2026-09-22** / the 5 minutes is arbitrary | A PR sandbox is 1:1 with a workspace so the reconciler clears it, but a conversation has nothing to be bound to, so it is bound to the speaker — the same axis as `/use` pinning being per email. With no state inside, deleting it loses nothing and recreating takes seconds. The TTL is a value picked without measurement |
| (4) Conversation continuity | claude's own session is carried on with **`--resume`** (the session id = the conversation session id; the record is the session file in the slot directory). The DB history is not rewound into the query. The slot is **pinned to the session** (`chat_session.claude_slot`) — on a limit, an expired authentication or a manual stop it moves to another slot, copying the session file to carry on, and starts afresh if the copy fails | measured | Rewinding carries only text, whereas a session keeps skill calls and tool results in the context too. There is only one slot inside the wall, so if the slot changes between turns the resume cannot find the session — the same rule as `pr_workspace.claude_slot` for a PR workspace (ADR qp0003). That on a failed copy a PR stays on the limited slot while a conversation starts afresh is decided (2026-09-22) — a conversation is not an editing context and loses little by being cut |
| (5) The speaker's identity | **The server puts it in through env** — email, display name and GitHub login (the user row's `github_login`, the q-play member sync ADR qp0007). The system prompt nails down "'내' and '나한테' mean this person", and with no login it is told to say there is none rather than guess. It is not carried in an argument | measured | If "내" is wrong, it quietly answers with someone else's list. Carried in an argument, the model could pick someone else's name (the same transport-layer principle as for GitHub credentials) |
| (6) The GitHub credential inside the wall | A **read-only installation token** (exchanged narrowed to `contents·issues·pull_requests·metadata·discussions: read`, `github_pr.md`) as `GH_TOKEN`. On a failed issuance, **empty** — it is not substituted with the write token. Writes (push, PR, comments) are q-play outside the wall only | measured | "The key is outside only" — exactly the principle by which the PR sandbox does commit and push outside the wall. With a write token inside the wall, whatever the prompt asks for becomes a push or a comment. Substituting removes the "read-only" guarantee |
| (7) Where skills live | The source of truth (SoT) is the repository's `orchestrator/skills/<name>/SKILL.md` (the catalog = that directory; the server reads only the name and the description). The place they run is the **user-level `skills/` of the assigned slot directory** — overwritten wholesale every turn. It is not cwd. The conversation rules (`CLAUDE.md`) and `chat.sh` are copied to cwd every turn | measured | Where cwd is a customer tree, `/use` sync's `reset --hard` deletes it. Copying every turn is the same contract as the PR one that makes a deploy reach existing directories too from the next turn. The first skill is "내 업무목록" (the identity comes from env) |
| (8) console `/` candidates | Two sections, "명령" and "스킬". A skill word is a known command for the bubble and input box coloring but does not enter the server's slash decision, so it reaches inside the wall **as plain text**, and claude understands a `/<스킬>` opening as running that skill. `/help` gets a skill section too | decided 2026-09-22 | Making a skill an app command would create server code per skill — adding a skill has to be one file and no more. Google Chat also sends an unregistered `/x` as plain text, so the two channels are the same |
| (9) The other numbers | A turn cap of 30 minutes (`qplay.orchestrator.turn-timeout`) · 1 concurrent turn per session · the immediate reply "생각하고 있어요." · a 6-character container name hash | **the 30 minutes decided 2026-09-22**, the immediate reply wording and the 6-character hash are arbitrary (1 turn per session is the same contract as exploration I9) | The 30 minutes is a cap to keep a conversation turn from hanging indefinitely. The hash prevents collisions between namesakes under the 12-character email slug cap |

## 3. Alternatives

- **Stacking the orchestrator on top of code exploration (`explore.sh`).** Exploration blocks `Bash` entirely and whitelists
  `Read/Grep/Glob`, so neither `gh` nor a skill's script runs. Widening that envelope ends up stacking allow/deny again and
  returns to the "safe by blocking" that PR mode abandoned on 2026-07-22. Exploration is left as it is (switch off,
  `/read-only`) and the conversation went to the wall.
- **A container per session.** A cold start on every `/clear`, and nothing gained — the state is in the slot directory (the
  session file) and the host mount (the working directory), not the container, so the wall is the same across a session
  change. It is kept per person and only the session id changes.
- **History replay (rewinding the recent DB turns in front of the query).** This is exploration's approach. It carries only
  text, so skill calls and tool results drop out of the context, and the input grows every turn as the history lengthens. A
  claude session `--resume` gives both of those for free — the price is the slot pinning (decision 4).
- **Picking a slot per call (the exploration approach).** It does not hold, because only one slot goes inside the wall — if
  the next turn is a different slot there is no session file.
- **Putting the skills in cwd (`.claude/skills/`).** Where the pinned tree is taken as cwd they are deleted by sync's
  `reset --hard`. The slot directory has nothing to do with sync.
- **The speaker's own GitHub token.** On hold. What this path needs is not "only what that person can see" but
  "who that person is", and identity mapping is enough for the latter (§1 measurement — the org default permission is
  `read`). The only case where a personal token would have to come first is someone outside the org using the bot.
- **Putting the write token inside the wall and saying "do not write" in the prompt.** A prompt is forgotten as the context
  grows and is kept to differing degrees by different models (`claude_agent_harness.md` §2). The token itself was narrowed so
  it cannot.

## 4. Consequences

- **What has to be done by hand in operations.**
  - Releasing NOT NULL on `chat_session.project_name`/`version` and adding the `claude_slot` column requires **running**
    `db/migrations/20260922_chat_session_orchestrator.sql` **directly** on the dev and prod DBs — q-play does not use
    Flyway/Liquibase and only verifies the schema at boot, so the boot fails without it.
  - The GitHub App must have been granted the read permission set (read on contents·issues·pull_requests·metadata·discussions).
    Without it the token exchange fails with 422 and `GH_TOKEN` inside the wall is empty — the conversation works but `gh` is
    401 and the model writes that fact into its answer. It is not substituted with the write token (decision 6).
  - The host must have the `gh` static binary at `qplay.orchestrator.gh-cli-path` (default `/usr/bin/gh`) — it is mounted RO
    rather than baked into the image.
  - The conversation rules, `chat.sh` and the skills are packed into the JAR (`pom.xml` resources `orchestrator/`) and
    `OrchestratorAssetService` extracts them to `<work-dir>/_assets` at boot. They are not put in the operational .sh sync
    (`deploy.sh` SYNC_SCRIPTS) — that list lives in the deploying side's script copy, so a new file was left out of it (the
    first deploy on 2026-09-22 was rolled back), and this follows the precedent of the dojo image context going to the
    classpath for the same reason. If extraction fails the orchestrator is as good as off (plain text goes to code
    exploration). If the assets disappear after boot, the next turn extracts them again (`ensure`) — the conversation root is
    under the PR workspace root, so it is explicitly skipped by the reconciler's orphan reclaim (`preview_lifecycle.md` I8,
    #500).
- **Zero-downtime deploy.** The number of conversation turns in progress enters the drain gauge as `chats` and, like
  exploration, blocks the old slot's shutdown.
- **Rollback.** With `qplay.orchestrator.enabled=false`, plain text returns to the previous exploration path. Sessions already
  open with no target stay as they are, and that person's next plain text gets the `/use` prompt.
- **Accepted.**
  - The only deny inside the wall is `AskUserQuestion` — not for permission reasons but because there is nobody to answer `-p`
    (`claude_agent_harness.md` I11).
  - The model is stated inside the wall too, through the turn env's `QPLAY_CLAUDE_MODEL` (`qplay.claude.model`). The PR sandbox
    does not carry that variable and runs on the account plan's default model — that is outside this ADR's scope and is left as
    it is.
  - A conversation turn is also recorded as a workflow row but is not read back as LLM input. `/history` still shows the
    question, answer and tool history.
  - READ_ONLY sessions with no target and sessions whose `claude_slot` is NULL are mixed in one table
    (`conversation_model.md` §6).
  - If a person changes `/use`, the container is rebuilt on the next turn. `/use` also opens a new session, so if the new
    session's first turn arrives while the old session's turn is still running, the rebuild deletes the container of the
    running turn — 1 turn per session is serial only within a session and does not prevent this case. It has not been measured
    and is left open.
- **Input to stage 2 of #398.** The experiment measuring "how far can it answer with gh alone" on this path (#441 D) is not in
  the code — the record of which questions were and were not answered is left on the issue, and only knowledge that is not in
  gh goes to the quvi data plane. The conditions for revisiting personal tokens hang on judging whether this path
  widened the read scope, and the measurement so far is "it did not" (§1).
