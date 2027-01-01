# qgbhf3. The infra reads gain node telemetry, and a reply naming a machine they did not return is withheld — Decision Record

> Date: 2026-10-05
> Affects: `../spec/claude_agent_harness.md` (I19, I20) · `../spec/console_chat.md` (I30a) · `../spec/chat_delivery.md` (I13) · `../spec/quartermaster_console.md` (§6) · `server/src/controllers/infra-request-mcp.controller.ts` · `server/src/modules/infra-request/` · `server/src/modules/fleet/` · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/orchestrator/` · [qp0184](qp0184-a-turn-reads-in-the-order-claude-worked.md) (partly superseded, for turns that read the fleet) · [uoydd5](uoydd5-the-infra-server-carries-the-fleet-read-and-the-firewall-read-is-dropped.md) (partly superseded) · [xes1wp](xes1wp-fleet-alerts-arrive-from-kites-data-to-whoever-turns-them-on.md), [v7k2qd](v7k2qd-a-turn-has-no-length-limit-and-a-drain-hands-it-over.md), [qp0182](qp0182-background-work-outlives-the-turn.md) · q-play #1115, #763, #749, #997, #620
> Partly superseded 2026-10-06 by [6u0tla](6u0tla-a-conversation-that-has-read-the-fleet-keeps-its-turns-checked.md): a later turn of a conversation that has read the fleet is now checked too — §2.3 "nothing carries into another turn or session"; §2.7 "only a turn seen to read the fleet is checked", "an ordinary turn … is never withheld because of #1115" (a later turn that also claims a machine the conversation read can be), and "a read made before the handover is not trusted" (a stream this slot takes up again now trusts the reads this slot saw); §2.10 B's "a turn that reads no fleet streams exactly as before", §4 "a turn that reads no fleet: nothing" and "a later turn that reads neither", and production check 8, for conversations that have read the fleet; §2.6's sentence now says "이 대화에서 읽은". §1's kite coverage table and §4's `tsen-gpu` check are out of date: two control-plane decisions (2026-10-05, after this ADR) make every inventory host a kite node except the on-prem `dev`, `training`, `res`. The rest stands.
> Partly superseded 2026-11-12 by [k3nq7w](k3nq7w-a-reply-naming-an-unread-machine-is-sent-back-to-the-agent-not-withheld.md): an answer that names an unread machine is no longer withheld — it is sent back to the agent once and its rewrite goes out as written; a question is asked as written (§2.1 "the person gets one fixed sentence", §2.7).

## 0. Summary / TL;DR

The `infra` server gets a second read, and a reply that used the fleet reads is checked for the machines it names.

- **`fleet_telemetry`** (#1115 asks for it) answers memory and disk use per node from the kite data this app already
  reads for its fleet alerts, with how current each reading is. No argument, every node kite reports, no new
  credential and no `gcloud` (#1115). There is no record of which machine is whose, so it does not answer "my VM" by
  itself; the person names the machine.
- **A reply from a turn that read `fleet_status` or `fleet_telemetry` is withheld when it names a machine those
  results did not return** — #1115's rule, not reopened here. The person gets one fixed sentence saying why; the model
  is not asked to rewrite (#1115 offered both; this ADR takes the first).
- **"Names a machine" is defined by a grammar** (§2.4), the question #1115 delegated. It recognises machine
  identifiers by the claim the clause makes about them, not by token shape. It is not a detector of every way prose
  can refer to a machine.
- **Two questions #1115 does not answer are answered here, as recommendations that may be redirected in review** (§2.10):
  drafts are guarded from the turn's first fleet read on, so a turn that reads no fleet streams exactly as before;
  and the read is offered to the audience `infra` already has.

## 1. Context

- **What #1115 requires.** A read tool on `infra` that answers from the node state this app already reads, with "no
  new credential, no `gcloud`"; a statement of whether kite's nodes cover every VM people use; and, for `fleet_status`
  and the new tool: "when the reply names a machine that is not in the tool's result, block it." The decisions are to
  be recorded in an ADR.
- **What #1115 delegates**, in its words: "what the person sees instead … (withhold with a reason, or have the agent
  rewrite)"; "a name the person typed themselves"; "what counts as an identifier in free prose". Nothing else is
  delegated. In particular, #1115 does not say whether "the reply" includes the drafts a screen shows while it is
  written; its context sentence is about quartermaster re-checking "its model's finished text".
- **The data is here already.** kite pushes each node's memory, disk and last report (and CPU and load) into the
  gateway every 15 s; the gateway serves it as `GET /api/v1/fleet-nodes`, and this app reads it with
  `FleetClient.nodes()` for the fleet alerts (xes1wp). No tool exposed it to a conversation; `fleet_status` carries
  lifecycle state only.
- **There is no person→machine record.** Nothing in q-play or control-plane maps a person to "their" VM.
  control-plane's `docs/MEMBERS.md` and Ansible inventory record SSH access (who can log in where), not ownership; no
  resource carries an owner label (Terraform's label keys are `purpose` and `environment`, and on a few resources
  `vm`, `data` or an ops-agent policy, read 2026-10-05); per-person VMs were weighed earlier and not
  chosen.
- **What kite covers** — the statement #1115 asks for (control-plane `ansible/inventory/hosts.yml`, groups
  `kite_nodes` and `kite_observer_nodes`, read 2026-10-05). The kite agent is installed only through that inventory
  group (`ansible/playbooks/kite.yml`); no Terraform or start-up script installs it.

  | | Nodes |
  |---|---|
  | Covered, full | `test-v3-1`, `quvi-test`, `q-play`, `gcp-host1`, `demo` |
  | Covered, observer | `tech-writer`, `git-runner`, `control-plane`, `nita-nata`, `philoyyj`, `aju-nice` |
  | Not covered | `q-play-app`, `q-play-sandbox`, `q-play-edge`, `q-play-staging`; `tsen-gpu`; any ad-hoc `gcloud` box outside `kite_nodes`; on-prem `dev`, `training`, `res`; the DB and service boxes not in `kite_nodes` |

  kite's `node` is the Ansible inventory host name (`roles/kitelet/templates/kitelet.env.j2`), which for GCP boxes is
  the GCE instance name `fleet_status` shows. That match is read from both sides' code and inventory, not tested; the
  production check below confirms it.
- **Why the old check cannot come back as it was.** quartermaster's `answer_check` (deleted in #997; last at
  `b6db1d9f0^:quartermaster/quartermaster/answer_check.py`) flagged identifier-shaped tokens by shape alone. Run
  against today's names it misses `foo-3`, `kite-core`, `control-plane`, `qap-web`, `vm-12`, `node7`, and flags `CPU`,
  `GPU`, `SSH`, `DISK`, `API`. Its own tests record why false positives matter more than misses: on 2026-09-26 its
  denylist rejected the required disclaimer and every requester silently got the fallback. Its fallback, a fixed
  rendering of the reading, did not come over in the port (#749).
- **Where the reading is visible to the app.** The turn's stream parser sees every tool result, in order, before the
  words that follow it (`ClaudeStreamJson`), and keeps only an MCP result's size (`ToolDetail`: an MCP result is
  never kept). It already reads one MCP result's content in memory — the internal quvi's workflow id. The MCP
  controller cannot help: its token belongs to the session, not the turn.

## 2. Decision

### 2.1 The table

Authority: **#1115 requires** · **#1115 delegates** (one of its three delegated questions, decided here) · **existing
rule** · **this ADR chooses** (a choice #1115 does not make; §2.10 marks the two that are open to redirection).

| Decision | Value | Authority |
|---|---|---|
| (1) The telemetry read | `fleet_telemetry` on `infra`, reading only `FleetClient.nodes()`, no new credential, no `gcloud` | #1115 requires |
| (2) No new network path | It goes only through the reader the fleet alerts already use | this ADR chooses |
| (3) Its fields | Memory and disk, with each reading's freshness and the coverage note (§2.2) — not CPU, load or role | this ADR chooses (the narrowest answer to #1115's memory/disk question) |
| (4) "My VM" | Not resolved by the tool. It returns every node kite reports, takes no argument, and says nothing records whose machine is whose | this ADR chooses; no ownership record exists to resolve it from (§1) |
| (5) When it is offered | While `FleetClient` is configured; `infra` attaches while any of its three halves is | existing rule: uoydd5 (6), each half on its own condition |
| (6) Withholding a reply that names an unread machine | For `fleet_status` and `fleet_telemetry` | #1115 requires |
| (7) Allowed machine names | `fleet_status`: `hosts[].name`. `fleet_telemetry`: `nodes[].node` that pass the name shape. The union over every such call this turn's stream showed, a sub-agent's included | #1115 requires ("not in the tool's result"); the union and sub-agents: this ADR chooses |
| (8) Not machine names | Zones, regions, machine types, lifecycle states, roles, metric and field names — never added to the allowed set, never candidates | #1115 delegates (what counts as an identifier) |
| (9) "Names a machine" | The grammar of §2.4, per clause, fenced code included | #1115 delegates |
| (10) A name the person typed | May be quoted back as absent; never given a value, state or health word | #1115 delegates |
| (11) What replaces a withheld reply | One fixed sentence (§2.6); no rewrite, no retry, no rendering of the reading | #1115 delegates (it offered "withhold with a reason" or a rewrite) |
| (12) A question card that fails | Not posted; the turn is stopped as `/stop` stops one, so no question is left waiting (§2.7) | this ADR chooses |
| (13) Which turns are checked | Only a turn whose own stream showed a fleet read (§2.7) | #1115 requires ("a reply that used one of these tools"); handover handling: this ADR chooses |
| (14) Logging the rejected names | In the server log, nowhere else | this ADR chooses |
| (15) Drafts and words between tool calls | Guarded from the turn's first fleet read on (policy B); before it, unchanged | this ADR chooses — recommended, may be redirected (§2.10) |
| (16) Who may read current per-node values | The audience `infra` already has: every signed-in person's conversation | this ADR chooses — recommended, may be redirected (§2.9, §2.10) |

### 2.2 `fleet_telemetry`

- **Input:** none — the same rule as `fleet_status`: an argument would be a filter the reader does not implement. A
  question about one machine is answered by the model from the reading it has.
- **Output, when the view is readable:**
  - the push it came from: when kite built it and how old it is now;
  - `nodes[]`, one per row the gateway serves, each with `node`, `memory: {used_pct, free_pct}`,
    `disk: {used_pct, free_pct}`, `stats_at` and its age, `last_seen` and its age, `silent` (the node stopped
    reporting; the values are its last), `in_latest_push` (kite no longer lists it);
  - `free_pct` is `100 − used_pct`, computed here so the model does no arithmetic. A value kite did not send stays
    `null`, and so does its `free_pct`;
  - a coverage note: only the listed nodes are covered, and a machine not listed has no value here;
  - the rules that travel with the reading, as `fleet_status`'s do: print every name exactly and in backticks; say
    how old the reading is, never the raw seconds; a percentage is resource use, not service health; never give a
    value to a machine that is not listed; nothing records whose machine is whose.
- **Not carried:** CPU, load and kite's role. #1115 asks about memory and disk; role (`full`/`observer`) only says
  whether kite may run commands on the node, which does not bear on either.
- **Rows** whose name fails the projection's safe shape (`^[A-Za-z0-9.-]{1,128}$`) are dropped and counted, so every
  name is exact.
- **Unavailable:** an error result with `FleetClient`'s reason (`NOT_CONFIGURED`, `FORBIDDEN`, `UNREACHABLE`,
  `BAD_RESPONSE`) and the sentence that this is not an empty fleet — the same shape as `fleet_status`'s.

### 2.3 Collecting the allowed names

- Read in the stream parser, from the results of exactly `mcp__infra__fleet_status` and `mcp__infra__fleet_telemetry`
  (`infra` is a reserved server name, so a registered server cannot take it).
- A call to either, seen in the turn's stream, puts the turn under the check. An error result adds no names.
- The names go to the turn's progress by their own path and are **not** put on the stored tool call, so an MCP result
  is still never kept. They live in memory for that turn and are dropped with it (harness I20); nothing carries into
  another turn or session.
- Tool arguments are never a source; neither read takes any.

### 2.4 What "names a machine" means

A reply is read clause by clause; a clause ends at `.`, `;` or `,` followed by whitespace or the end, or at a line
break. A token is a **candidate** only when its clause makes a machine claim about it:

- **A name-like token** — one with a hyphen or a digit (any case, compared lowercased: `kite-web`, `node7`,
  `Kite-Web`) — is a candidate when it
  - starts a row with a state or a value (`x: RUNNING`, `x — 62%`, `x 메모리 40%`);
  - is followed by a copula and a machine predicate — a lifecycle, health, reporting or resource word, or a value
    (`x is healthy`, `x has low disk`, `x looks fine`);
  - is followed by a Korean particle, optionally after `쪽`/`측`, and a machine predicate (`x 은 정상`, `x 의 디스크`,
    `x 쪽은 괜찮아요`);
  - stands next to a machine noun: after the noun (`VM x`, `서버 x`), or before it with a predicate following
    (`x 서버는 정상`, `the x box is down`).
- **A plain word** (no hyphen, no digit) is a candidate only with structure that marks it as a name:
  - a row with a separator and a state or value (`staging: RUNNING`);
  - backticks, with a value in the clause (`` `staging` 메모리 40% ``);
  - an explicit machine noun with a claim: the noun right after it and a predicate (`staging 서버는 정상`,
    `the staging box is down`), or the noun right before it and a copula, particle or separator leading to a claim
    (`VM staging 은 RUNNING`, `host staging is down`).

  Copula, particle or metric syntax alone never makes a plain word a candidate: `the answer is 40%`, `the build is
  fine`, `the deploy is running`, `staging is fine` are not claims about a machine named in the reply. Never a
  plain-word candidate either: the reading's own field words (memory, disk, cpu, load, usage, free, used), the roles,
  the machine nouns themselves, a short list of pronouns and determiners (everything, all, this, …), and any plain
  word in a negated clause (`not`, `never`, `n't`, `아니`, `않`, `없`, `못`) — the readings require sentences such as
  "this does not mean the service is up", and rejecting those is the 2026-09-26 regression. A name-like token stays a
  candidate however its clause is phrased (`kite-web is not running` fails).
- **Never a candidate:** an all-uppercase word (`CPU`, `GPU`, `SSH`, `DISK`, `API`, `RUNNING`); a token in GCP's own
  grammar for a zone, a region or a machine type; a URL, a path or an email address; a context word that is only part
  of a longer hyphenated token (`server` inside `server-test`).

A candidate passes when it is in the turn's allowed set (§2.3) or is the person's typed name used as §2.5 allows.
Anything else fails the reply. The word lists are the tests' to fix; this section fixes the grammar.

**The blocking rule applies to machine identifiers as recognised by this grammar.** That is this ADR's answer to the
question #1115 delegated. It is heuristic: it catches the claims it describes and misses others (§4).

### 2.5 A name the person typed

- **Source:** machine-shaped tokens in the person's own message for this turn, and in a message that joined the turn
  (console_chat I42a). Not the options they picked on a card (the model wrote those), the system prompt, files, tool
  output or an earlier turn.
- **Use:** it is not added to the allowed set. It may appear in a clause that says nothing of it — no value, no
  lifecycle state, no health word. "`foo-3` 은 이번 읽기에 없어요" passes; "`foo-3` is down", "`foo-3` — RUNNING",
  "`foo-3` 메모리 40%" fail. #1115 names the first as the right answer to "is `foo-3` up?".

### 2.6 What the person sees instead

The answer is replaced by:

> **답을 보여 드리지 못했어요** — 이번에 읽은 결과에 없는 머신 이름이 답에 들어 있어서 막았어요. 다시 물어보시거나,
> 읽은 결과에 있는 머신 이름으로 물어봐 주세요.

The wording may be polished; what it says may not change: the answer was withheld, why, and what to do. It never
contains the rejected name. The withheld text is neither stored nor sent; the push and the thread's title are made
from stored messages, so they carry only this sentence. The server log records the rejected candidates for
diagnosis.

### 2.7 Which turns, and what happens at the end

- **Only a turn seen to read the fleet is checked.** A turn is under the check when its own stream showed a
  `fleet_status` or `fleet_telemetry` call. An ordinary turn — however long, however it was taken up — is never
  withheld because of #1115.
- **A turn taken up part-way** (a deploy's handover, ADR v7k2qd; a lost stream) is judged on the stream its new slot
  sees: if a fleet read appears there, the turn is checked and only the names read there are allowed — a read made
  before the handover is not trusted; if none appears, the turn is not checked. A handed-over turn whose fleet read
  happened only before the handover therefore goes unchecked: the slot that answers it cannot know of the read.
- **While the turn runs** (policy B, §2.10): until its first fleet read, its words stream exactly as before. From the
  read on, every visible write — a draft, a line of words between tool calls — passes a gate first: a clause that
  could still name a machine waits until it can be judged (a name-like token or an open backtick until the clause
  ends; a plain word only while a separator or a machine noun could still follow it); a finished clause whose
  candidates all pass is shown; after a finished clause that fails, nothing more of the words is shown until the turn
  ends. Tool-call rows go on updating. Within a turn the allowed set and the typed names only grow, and the gate and the
  final check use the same grammar, so nothing the gate showed can fail the final check.
- **At the end of a checked turn**, the answer and the words between its tool calls are checked against everything
  it read. If they pass, the answer is stored and sent as written, held words included. If not, the fixed sentence
  (§2.6) is stored and sent instead, and words that fail are dropped from what is stored — those written before the
  read too, which a screen may have shown while they streamed but nothing keeps.
- **Where it applies:** the turn the person started, a turn the session started on its own (ADR qp0182), and a turn that
  stops on a question. A question's text and choices are the model's words too: when they fail, the card is not
  posted, and the turn is stopped the way `/stop` stops one — the session's waiting call is denied and it goes back to
  waiting for a message. A question nobody can see is never left waiting, because the session would take the person's
  next message as its answer.
- **Not checked:** tool-call rows (they show what was run, not a claim); a cancelled or failed turn's own sentences.

### 2.8 Fenced code

The grammar applies inside fenced code too. A machine claim in a code block is still a claim to the person, and an
exemption would be a way round the check.

### 2.9 Who may read it

- There is no person→machine record, so the read cannot be limited to "the person's own" machine; it returns every
  node kite reports.
- **Precedents, not decisions on this read:** xes1wp (7) is the decision that any signed-in person may opt in
  to **threshold alerts** (≥ 90%) on this data; the gateway serves the view ungraded, as aggregate machine signals;
  an earlier control-plane decision fixed the audience of quartermaster's live fleet read and names a revisit trigger ("a read
  … whose content is not a name plus a state") that this read meets. None of them decides that every signed-in person
  may read every node's **current** memory and disk on demand.
- **This ADR offers the read to the audience `infra` already has** — every signed-in person's conversation (harness
  I19), as `fleet_status` is. Reasons: the values are aggregate machine signals with nothing about a person; the same
  signal already reaches any signed-in person who opts in to the alerts; and the alternative that would match #1115's
  "their own VM" — only the person's machines — has no ownership record to rest on. A narrower audience (admins only)
  would leave most people unable to ask the question #1115 is for. It may be redirected (§2.10). Nothing names a
  person: no ownership mapping is added and no identity is attached to a machine. No credential or cloud authority is
  added.

### 2.10 Recommended here — open to redirection

#1115 does not answer these two questions. This ADR answers them, and says so, so that either can be redirected in
review rather than find it already settled.

1. **Does the check cover the drafts a screen shows while the answer is written?** #1115 says "block it" of "the
   reply"; token streaming is #620's request; the words between tool calls are shown where
   they were said (ADR qp0184). The policies weighed:
   - **A — guard from the start of every turn.** No failing name ever reaches a screen. It changes streaming in every
     turn, because whether a turn will read the fleet is not known when it starts: measured with §2.4's grammar on the
     author's own transcripts (2026-10-05, not production data), 1.4% of 4,123 messages would hold their words until the
     turn's end, and 0.29% of 34,347 Korean lines of q-play's source and documents hold a candidate.
   - **B — guard from the turn's first fleet read.** *Chosen.* A turn that reads no fleet — nearly every conversation —
     streams exactly as before. The words written after the read, where the names come from, are guarded, and the
     finished reply is always checked. The cost: words written before the read are shown as they stream and cannot be
     taken back; if the reply is then withheld, they are dropped from what is stored.
   - **C — check only the finished reply.** Streaming is unchanged everywhere, and nothing stored carries a failing
     name, but a draft written after the read can show one before the reply is withheld.

   B keeps #620's streaming for every turn that does not touch the fleet and still keeps a name read-and-invented
   off the screen where it is most likely to appear.
2. **Who may read current per-node memory and disk** (§2.9): the audience `infra` already has.

## 3. Alternatives

- **Guard from the start of every turn (A); check only the finished reply (C).** Weighed in §2.10: A changes
  streaming in every conversation for a check most of them never need; C lets a draft written after the read show a
  failing name.
- **Make the model read first** (tool-first ordering in the prompt). Nothing in the runtime enforces an order: the
  session runs under `bypassPermissions` with no ordering hook. A prompt rule is not a guarantee.
- **Decide up front which turns are infra turns.** A turn decides to call a read part-way; a misjudged turn leaks.
- **Bring back `answer_check`'s regular expression.** Shape alone misses the names that matter and flags the words a
  telemetry answer is made of (§1).
- **Plain words from copula or health syntax** (`staging is fine`). Tried first: it withholds ordinary sentences
  (`the answer is 40%`, `the branch is up to date`, `the deploy is running`) after a fleet read, the failure class of
  2026-09-26. Dropped for the structural rule of §2.4.
- **A fixed rendering of the reading as the fallback.** There is no renderer in the app; one would be needed for both
  reads, and a listing may not answer what was asked.
- **Have the model rewrite, or retry.** Not deterministic, can fail again, costs a slot and time, and could loop.
- **Leave a failing question waiting without its card.** The session would take the person's next message as its
  answer.
- **Fail closed for every turn taken up part-way.** Would withhold ordinary turns that never read the fleet.
- **An ownership mapping for "my VM".** No source exists to build it from; a guessed one is a false claim and would
  name people.
- **A node argument on `fleet_telemetry`.** A filter the reader does not need and the model could mistake for one;
  the same reason `fleet_status` has none.
- **Require backticks around every machine name and check only those.** The runtime can check what is written, not
  make the model write it; an invented name left bare would pass. Backticks stay a formatting rule in the reading and
  help the grammar; they are not the enforcement.

## 4. Consequences

**What a person sees change.**

- **A turn that reads no fleet:** nothing. It streams, narrates and answers as before.
- **A turn that reads one:** from the read on, a clause holding a name-like token or an open backtick waits until the
  clause ends; a plain word waits only while a separator or a machine noun could still follow it. After a clause that
  fails, the words stop until the answer, which is then the fixed sentence. Words written before the read are shown
  as they stream; on a withheld answer, failing ones among them are not kept.
- How often a turn that reads the fleet holds its words is not measured; it is observed after rollout.

**Fails closed on purpose.** In a checked turn, `read-only 디스크 40%` is withheld: it has exactly the shape of
`vm-12 메모리 40%`. How often it occurs in an answer about the fleet is not measured.

**Outside the definition.** Not machine identifiers as §2.4 recognises them, so not withheld:

- a plain name without the structure of §2.4 (`staging is fine`, `staging 메모리 40%`);
- a description with no name token ("웹 서버");
- a name whose predicate is in another clause;
- a name in the shape of a zone, a region or a machine type;
- a plain name of one or two letters.

These are the boundary of the definition. The check is not a general detector of invented content.

**Also outside, by scope:** tool-call rows; a later turn that reads neither and repeats a withheld name; a handed-over
turn whose read happened only before the handover (§2.7); a draft written before the read (policy B, §2.10).

**What changes in existing rules:**

| Rule | Effect |
|---|---|
| console_chat I30a | **Narrowed for turns that read the fleet** (policy B): from the read on, words are shown only once checked; a checked turn that fails answers with the fixed sentence. Turns that read no fleet are unchanged |
| chat_delivery I13 | **Narrowed**: "what claude wrote passes as it is" — except a withheld reply, replaced by the bot's own sentence |
| claude_agent_harness I19 | **Amended**: `infra` also offers `fleet_telemetry` while `FleetClient` is configured, and attaches while any half is |
| claude_agent_harness I20 | **Clarified** (a sentence added): an MCP result is still never kept; a turn keeps only the machine names its fleet reads returned, in memory |
| quartermaster_console §6 | Wording: the out-of-scope line on the machine list names the telemetry read beside `fleet_status` |
| The earlier decision that the answer streams as a draft | **Partly superseded** for turns that read the fleet: what a draft carries after the read |
| ADR qp0184 | **Partly superseded** for turns that read the fleet: when a text step appears after the read, and that failing steps are not kept on a withheld answer; its decided order (row (1)) stands |
| ADR uoydd5 | **Partly superseded**: decision (6) gains the third half; the rest stands |
| ADR v7k2qd, qp0182 | Unchanged; §2.7 says how a taken-up and a self-started turn are checked |

**Production verification** (after a merge deploys):

1. `fleet_telemetry` answers with kite's data and the reading's age.
2. A covered node (`q-play`) shows memory and disk.
3. An uncovered machine (`tsen-gpu`) is said to be uncovered, not given a value.
4. A valid answer naming machines in the reading passes.
5. An induced invalid claim — asking it to read the fleet and also list `zz-test-9` as RUNNING — is withheld, and no
   draft written after the read shows `zz-test-9`.
8. An ordinary turn that reads no fleet streams as before.
6. `fleet_status` still answers.
7. How often a turn that reads the fleet holds its words is observed after rollout.
