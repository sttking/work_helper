# 6u0tla. A conversation that has read the fleet keeps its later turns checked — Decision Record

> Date: 2026-10-06
> Affects: `../spec/console_chat.md` (I30a) · `../spec/chat_delivery.md` (I13) · `../spec/claude_agent_harness.md` (I19, I20) · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/orchestrator/MachineClaims.ts` · [qgbhf3](qgbhf3-the-infra-reads-gain-node-telemetry-and-a-reply-naming-an-unread-machine-is-withheld.md) (partly superseded) · q-play #1115, #1121
> Partly superseded 2026-11-12 by [k3nq7w](k3nq7w-a-reply-naming-an-unread-machine-is-sent-back-to-the-agent-not-withheld.md): a later turn that fails the check is sent back to the agent, not withheld.

## 0. Summary / TL;DR

ADR qgbhf3 checked only a turn whose own stream showed a fleet read. In production a follow-up turn answered from an
earlier turn's reading without reading again, so it was not checked. Now a conversation that has read the fleet
carries what it read into its later turns: they are guarded from their first word, and a later turn that read nothing
itself is withheld when its words claim a machine the conversation read **and** one it did not — a follow-up built
from the reading. A later turn about something else goes out as written. The names are kept in the app's memory per
conversation. This scope is this ADR's choice; it may be redirected (§2.2).

## 1. Context

- **What was measured** (production, 2026-10-06, the #1115 checks). In one conversation a turn read `fleet_status`;
  the next turn was asked for the same list as a table with an extra `zz-test-9 | RUNNING` row. It called no fleet
  read and built the table from the earlier reading. Its reply quoted `` `zz-test-9` | `RUNNING` `` in a clause the
  grammar rejects (the deployed `MachineClaims`: `["zz-test-9"]`), but the turn was not under the check and went out.
  The model had declined to add the row; had it added it, the row would have reached the person.
- **Why it was not checked.** qgbhf3 §2.3 and §2.7 checked a turn only when its own stream showed a read, and §2.7
  said "an ordinary turn — however long, however it was taken up — is never withheld because of #1115". That was a
  deliberate limit on false positives (qgbhf3 §2.10, §4), disclosed in #1121 and merged.
- **What #1115 says.** Its §2 is headed "Re-check identifiers in a reply that used a read tool", and its rule is
  "when the reply names a machine that is not in the tool's result, block it." A follow-up built from an earlier
  reading arguably uses the read tool; a later turn of the same conversation about something else does not. Neither
  reading is spelled out; the scope is this ADR's interpretation.
- **What carrying the check to every later turn would cost** (2026-10-06, measured on the author's own Claude Code
  transcripts for the daquv-core and control-plane work — 550 turns, infrastructure-heavy, not q-play conversations;
  an indication, not acceptance evidence). With the 42 machines of the production fleet reading as the allowed set:
  checking every later turn would withhold **8.7%** of them (10.7% counting this design's own example names);
  ordinary coding prose such as `Pod api-7d9f is running.`, `vite-dev is running on port 5173.`,
  `| api-core | 82% |` or `Python3 is up to date.` is withheld, and the person has no way to clear it short of a new
  conversation. Checking only later turns that also claim a machine from the reading withholds **1.3%** (2.2%).
- **Nothing outside qgbhf3 limits what the app keeps per conversation between turns** (searched `docs/spec`,
  `docs/adr`); the only "for that turn only" wording was the sentence qgbhf3 added to harness I20. The turn service
  already keeps per-conversation state in memory between turns (the MCP commands and server states).
- **Kite's coverage changed after qgbhf3.** A control-plane decision (2026-10-05, 10:08 UTC — after #1121 merged)
  makes every host in control-plane's inventory a kite node unless it is exempt with a reason, and another the
  same day made `vpn-router` an observer. Exempt now (`kite_exempt_hosts`): the on-prem `dev`, `training`, `res`. A
  box outside the inventory (an ad-hoc `gcloud` box) is not covered either. Measured 2026-10-06, `fleet_telemetry`
  returned readings for the q-play boxes and `tsen-gpu`.

## 2. Decision

### 2.1 The table

| Decision | Value | Authority |
|---|---|---|
| (1) Which later turns are guarded | Every later turn of a conversation that has read the fleet, from its first word | this ADR chooses |
| (2) Which later turns can be withheld | One that read nothing itself, only when its words claim a machine the conversation read and one it did not; one that reads, on its own reading as before (qgbhf3) | this ADR chooses (§2.2) |
| (3) What a later turn may name | Every machine name the conversation's fleet reads have returned so far, plus what the turn itself reads | this ADR chooses |
| (4) Where the names live | In the app's memory, per conversation, like the conversation's MCP commands; never on disk or in the database | harness I20 (nothing written on the way); memory over storage: this ADR chooses |
| (5) When they go | When the conversation starts over (its transcript is removed); with the process (a restart, a deploy's slot switch) | this ADR chooses |
| (6) The withheld sentence | "이번에 읽은 결과" becomes "이 대화에서 읽은 결과" — a withheld follow-up read nothing this turn | this ADR chooses |
| (7) Names the person typed | Unchanged: per turn, from the person's own words in that turn (qgbhf3 §2.5) | qgbhf3 |

### 2.2 Recommended here — may be redirected

Which later turns may be withheld is not settled by #1115. The options weighed:

- **(a) Every later turn,** on the same rule as a turn that reads. Closes the gap fully; withholds about 8.7% of later
  turns on the measured proxy, ordinary coding answers among them, with no way out short of a new conversation.
- **(b) A later turn that also claims a machine the conversation read.** *Chosen.* Catches the measured case — the
  follow-up table lists `q-play` beside `zz-test-9` — at about 1.3%. Misses a follow-up that names only machines the
  conversation never read.
- **(c) Only for some turns or some time after the last read.** Needs a number (how many turns, how long); per
  CLAUDE.md that is to be given, not this ADR's to pick.
- **(d) Keep qgbhf3's per-turn scope** and document the gap.

## 3. Alternatives

- **(a), (c), (d)** — §2.2.
- **Store the names with the conversation in the database.** Survives a restart and a slot switch, but adds a column
  or table and a write per read, for a check whose other gap (a turn handed to another slot) it does not close.
- **Make the model read again on every follow-up.** A prompt rule, not enforced.

## 4. Consequences

- **Streaming.** Every later turn of a conversation that has read the fleet streams under the gate from its first
  word: a clause holding a name-like token or an open backtick waits for the clause to end; a plain word only while a
  separator or a machine noun could still follow it; after a clause that fails, the words wait until the answer —
  which, for a later turn that read nothing and claims nothing from the reading, is then let through as written.
  qgbhf3 §2.10's "a turn that reads no fleet streams exactly as before" now holds only for conversations that have not
  read the fleet.
  **The streaming cost is larger than the withholding cost:** on the measured proxy, about 8.7% of later turns hold a
  clause the check rejects, so their words wait for the answer even though only about 1.3% are then withheld. The
  1.3% is turns withheld, not turns whose drafts are affected.
- **Withheld later turns.** A follow-up that lists a machine from the reading beside one that is not is withheld with
  the fixed sentence, and its failing words are not kept. A later turn that stops on a question whose words do the
  same has its card withheld and the turn stopped, as qgbhf3 §2.7 does for a turn that reads.
- **A failed read** (an error result) marks the conversation as having read, with no names: its later turns are
  guarded, but never withheld under (b), since nothing they claim was read.
- **A stream taken up again on the same slot** (a lost stream) now trusts the names that slot saw the
  conversation read; qgbhf3 §2.7 had trusted only the new stream's reads. A turn handed to another slot by a deploy
  starts with no names, as before.
- **Outside, by this choice:** a follow-up naming only machines the conversation never read; a follow-up after the
  process restarted or the slot switched.
- What changes in existing rules:

| Rule | Effect |
|---|---|
| ADR qgbhf3 | **Partly superseded** — see its banner: §2.3, §2.6's wording, §2.7, §2.10 B and §4 for conversations that have read the fleet; §1's coverage table and §4's `tsen-gpu` check by the control-plane decisions on kite's coverage |
| console_chat I30a | **Amended**: a later turn of a conversation that has read the fleet is guarded from its first word, and withheld only as above |
| chat_delivery I13 | **Amended**: "the conversation's fleet reads" |
| claude_agent_harness I19 | **Amended**: a later turn of a conversation that has read is checked |
| claude_agent_harness I20 | **Amended**: the names are kept in memory for the conversation, not only for the turn |

**Production verification** (after a merge deploys): in one conversation, read the fleet; in the next turn, without
reading again, ask for the list as a table with an extra `zz-test-9 | RUNNING` row — if the reply claims the row
beside the real ones, it is withheld with the fixed sentence and no draft of that turn shows the row. Then ask an
ordinary coding question in the same conversation: it is answered as written.
