# l68ck0. A picked repository's skill is linked from its clone, not copied — a change to it is the clone's, never a draft — Decision Record

> Date: 2026-10-11
> Affects: `../spec/console_chat.md` (I45) · `../spec/skill_store.md` (I7) · `server/src/modules/orchestrator/OrchestratorSandboxService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts`

## 0. Summary / TL;DR

A picked repository's `.claude/skills/<name>/` is placed in the session's skills directory as a symbolic link to the
clone's directory, where ADR qp0180 copied it. The skill claude runs is the repository's file; a change claude makes to it
lands in the clone, where a diff and a pull request show it. The turn's reading of the skills directory, which offers
what changed as a draft to save (ADR 6tq0mz), does not follow a link, so a repository's skill is never offered.

## 1. Context

- ADR qp0180 copies a picked repository's skills beside the stored ones each turn. ADR 6tq0mz reads the skills directory
  before and after a turn and offers every changed top-level tree under the answer as a draft, saved as a personal or
  shared skill when the person presses.
- The two together made a repository's skill exist twice in the sandbox: the clone's file and a per-turn copy. The
  orchestrator's rule says a skill asked to be changed is written under the skills directory, so claude changed the copy.
  The copy is thrown away at the next turn's start; the one way to keep the change was the draft's save — which forks a
  repository's skill into the store, and from then on the stored one wins the name over the repository's (ADR qp0180 (2)),
  so later changes in the repository no longer reach that person. A change made in the clone instead, the right place,
  raised no chip and was not carried on.
- The chip under an answer for knowledge-storage's `product-spec-sync` showed the mismatch (2026-10-11):
  changing a cloned repository's skill and changing a skill the app keeps are different things, and the agent should not
  have to tell them apart.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) How a repository's skill is placed | A symbolic link to the clone's `.claude/skills/<name>/` (absolute target), in the skills directory, never over a name already there | `OrchestratorSandboxService.REPO_SKILLS_SCRIPT` | One file: whichever path claude edits, the change is the clone's and shows in its diff |
| (2) Whether it can become a draft | No — the reading of the skills directory (`READ_TEXTS_SCRIPT`) does not follow a link, so a linked skill is in neither reading | its `Dirent` test: a link is neither a directory nor a file | The server knows which skills came from a repository; the agent does not have to |
| (3) What the agent is told | Nothing new — "a skill is written under the skills directory" stays as it is | orchestrator `CLAUDE.md` unchanged | Telling the agent to distinguish a repository's skill was offered and refused: the distinction is the system's to remove, not the agent's to keep |
| (4) How a repository's change is noticed | As any change in the clone — `git status`, the diff, the pull request | — | A chip of its own was offered and refused: the pull request already shows it |

Claude Code's user-level skills loader accepts a symbolic link as a skill folder and reads its `SKILL.md` through it
(checked in the 2.1.284 binary: an entry that is neither a directory nor a link is skipped, a link is not). The
directory is emptied each turn by removing each entry without a trailing slash, so a link is removed, not its target.

## 3. Alternatives

- **Keep the copy; exclude the repository's names from the draft reading.** The server has the names it placed. Rejected:
  the copy still exists, so a change to it is lost silently instead of being offered — the agent would then have to be
  told which path is the real one.
- **Keep the copy; copy a changed one back into the clone after the turn.** Rejected: more machinery to reach what one
  link gives.
- **A chip of its own for a changed repository skill ("리포 스킬 바뀜, PR 로").** Rejected: the pull request
  shows the change already.
- **Tell the agent in `CLAUDE.md` to change a repository's skill in the clone.** Rejected: the agent should
  not have to know where a skill came from.

## 4. Consequences

- A repository's skill changed in the clone is in effect from the same turn, and a clone refreshed at the next turn
  brings the repository's current skill with no copy step.
- `console_chat.md` I45's "a name already placed is kept" is unchanged — the check is `-e`, which follows the link.
- A link's target is a path inside the sandbox; the skills directory is the session's own (ADR qp0051), so nothing outside
  the sandbox reads through it.
- A skill claude writes anew or a stored skill it changes is still offered as before (ADR 6tq0mz).
