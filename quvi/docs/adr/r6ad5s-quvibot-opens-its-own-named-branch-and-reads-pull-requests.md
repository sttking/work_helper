# r6ad5s. QuviBot opens its own named Branch on a protected main, and reads Pull Requests — Decision Record

⚠️ **Partially superseded by ADR [b9w36g](b9w36g-quvibot-reads-issues-and-versions-by-object-and-the-event-check-tool-goes.md)** (2026-11-13) — §2 item 4's "one read op over quvi's own REST" (`ReadApi` and its allow-list of GET paths): QuviBot reads Issues with `ReadIssues` and Versions with `ReadVersions`, one tool per object with named arguments, always in the conversation person's Universe. Reading Pull Requests, why the Issue read ops were merged, and every other decision here stay in force.

> Date: 2026-11-08
> Decision: A QuviBot conversation on main is protected: edits are rejected until the agent opens a Branch, named after
> the work, with a new op that rides with the edit ops whether linked or not. QuviBot also reads Pull Requests (list and
> detail: verdicts, blockers, changes). A turn tells the agent when its session's Branch moved between turns. The MCP
> forward surface keeps its silent fork.
> Rejected: keep the console's silent fork and tell the agent where it went — a fork the agent did not ask for still
> carries a machine name nobody can tell apart; give the agent switch, review or merge ops — a switch writes into
> someone else's work, and an agent's approval would fill the second person of the approval rule with no person;
> put the current Branch in the system prompt — every move breaks the conversation's prompt cache, and the move is
> left unrecorded in the conversation; apply the change to the MCP forward surface too — its outside agent stands in
> the agent's seat with no Branch op by ADR 0051, and that surface already reports the forked Branch in the write result.
> 영향 도메인: quvibot (BOT-I1, BOT-I2, BOT-I11, BOT-I14, BOT-A3, BOT-A13, BOT-A25, §1, §6) · issue (ISS-A2) ·
> mcp_server_forward (MSF-I2 wording) · survey · test_infrastructure

## 1. Context

Since ADR 0051, "the agent does not know the Branch" was the organizing rule. On the console QuviBot forked a Branch
from main at its first write (BOT-I1), named `quvibot-<user>-<date>-v<NNNN>`, and the agent was never told.

Three things went wrong with that:

- **The names say nothing.** Pull Requests and the Branch picker list `quvibot-…-v0003` beside `quvibot-…-v0004`.
  People reviewing could not tell whose work was which, or what it was about, without opening each one.
- **The agent did not know where it wrote, and made it up.** A model that does not know a fact it is asked about
  writes a plausible one. The same week a QuviBot claimed a date had been "injected into its system prompt" when nothing
  had been (issue #2947). Asked "what did you change, and where?", an agent with a silent fork answers the same way.
- **Pull Request work was out of reach.** A customer asked QuviBot "which open Issues have a Pull Request, and is it
  ready to merge?" (issue #2942). QuviBot had no op to read a Pull Request, and nothing linked Issues to the work that
  resolves them, except a link someone added by hand.

ADR 0051 had considered "reject the auto-fork and force createBranch", and rejected it: the agent would know about
Branches either way, and each session would cost one more round trip.

## 2. Decision

1. **A QuviBot conversation on main is protected.** On the console, the web transport, a Conversation Trigger's turn and
   a Question answer run, an edit op (or an op that raises a writing card) on main is not executed. Its result names the
   op that opens a Branch.
2. **The agent opens the Branch.** The open op creates a Branch from main under the agent's name for the work, in
   lowercase words joined by hyphens, and moves the session onto it. It may name an Issue the work resolves; that Issue
   is linked to the new Branch, so the merge closes it (ISS-I6). On a session already on a Branch it opens nothing and
   names that Branch.
3. **The open op rides with the edit ops.** Existing deployments link new tools only by hand (BOT-C29). With main
   protected, a node whose edit ops are linked but whose open op is not could write nothing. So the open op stands on
   every QuviBot node that carries an edit op, linked or not.
4. **Pull Requests are readable — through one read op over quvi's own REST.** Instead of a read op per question, one
   op reads an allow-list of the GET paths the screens use, the way `gh api` reads GitHub: Issues, main and its history,
   Branches, Pull Requests, review status (verdicts, approvals against what is required, Model Owner requirements,
   blockers), conflicts with main and diffs. It calls the screens' controllers as the conversation's person, so the
   scope and role checks are the screen's; GET paths outside the list (trace, logs, results) stay closed. A long body is
   cut and read on by offset. It replaces the Issue read ops (ListIssues, GetIssue, ListIssueAssignees): two ops that
   both fit "show me Issue #14" leave the agent to pick between them. Opening, approving, declining,
   merging and closing stay with people (BOT-I2).
5. **A move between turns is told once.** When a turn starts on a Branch other than the one the session's agent last
   knew, one line after the person's words in that turn's model input names both. The transcript is untouched.
6. **The MCP forward surface is unchanged.** It keeps the fork at the first write. It already reports the forked
   Branch in that write's result, and a person moves its Branch by the MCP prompt.

## 3. Why

**What tipped the balance against ADR 0051's rejection.** ADR 0051 weighed explicitness against one round trip, and
judged that the agent "knows about Branches either way". Two costs it did not weigh are now visible:

- the name — a fork the agent does not ask for cannot carry a name about the work;
- the made-up answer — an agent that does not know where it wrote invents it.

The round trip is small. The prompt names the open op, so a model usually opens before its first edit; the rejection
is the safety net, not the path.

**Why rejection, not a sentence in the prompt.** The tool-authoring rule is to enforce a checkable condition, not to
ask for it. A protected main is the same discipline people know from Git hosts: a model that meets "main is protected"
opens a Branch without being taught.

**Why only open, not switch.** Opening a Branch from main starts this session's own work. Switching to an existing
Branch would write into someone else's work, and is a person's choice of what the conversation is about (BOT-I2, BOT-A13).

**Why reading Pull Requests is safe.** Reading changes nothing (BOT-I5's reversibility and blast radius). The verdict
stays a person's: SV-I13 requires a second person, and an agent's approval would fill that slot with no one.

**Why a note per move, not per call or in the system prompt.** ADR 0051 rejected a Branch banner on every tool result
as constant context pollution, and that still holds. A line at the turn the move happened costs one line per move. It
stays in the conversation as the record of when the move happened. And it leaves the system prompt (the cache prefix)
alone.

**On "a write has one outlet per channel" (UX-I1).** The admin version screen still creates Branches for people. The
open op is not a second person-facing outlet for that. It replaces the silent fork that already came with every QuviBot
edit, and is reached only through the agent's own edits, as QuviBot's Semantic Layer edit tools already sit beside the
Semantic Layer screen.

## 4. Consequences

- **`quvibot.md`**
  - BOT-I1 gains the protected-main row and the open op's rules. MCP keeps the fork row.
  - BOT-I2 allows reading Pull Requests and names what stays a person's: switch, review, merge, close.
  - BOT-I14 is new: the note on a move between turns.
  - BOT-I11, BOT-A3, BOT-A13, BOT-A25, §1 and §6 follow in wording.
- **`issue.md`** — ISS-A2: QuviBot links an Issue to the Branch it opens for that Issue's work.
- **Seed tools** — ListIssues, GetIssue and ListIssueAssignees are removed; the next boot deactivates them and
  detaches them from every node. `/issue` is now a handle on ReadApi's `/issues` paths.
- **`mcp_server_forward.md`** — MSF-I2's context sentence no longer says the console auto-forks.
- **`survey.md`, `test_infrastructure.md`** — wording only.
- **ADR 0051** — partially superseded. §2-1 ("the agent does not know the Branch") no longer holds on the console. The
  rejection of "reject the auto-fork and force createBranch" is reversed for the console. Everything about the MCP
  channel pointer and prompt stays in force.
