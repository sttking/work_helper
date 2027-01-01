# qp0180. A picked repository brings its own skills — every `.claude/skills/` skill, the app's picked skills winning a shared name — Decision Record

> Partly superseded 2026-10-11 by [l68ck0](l68ck0-a-repositorys-skill-is-linked-from-its-clone-not-copied.md): the skill is placed as a link to the clone's directory, not a copy — §2 (1)'s placing and §2 (3)'s "filled". The rest stands.
> Partly superseded 2026-09-30 by [aaben1](aaben1-the-status-line-shows-the-repositories-skills.md): §4's `/` candidates listing only the app's skills — under a setup they list the skills the conversation carries. The rest stands.
> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I45) · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/orchestrator/OrchestratorSandboxService.ts`

## 0. Summary / TL;DR

A repository picked for a conversation brings its own skills: after its clone, every `<repository>/.claude/skills/<name>/`
that has a `SKILL.md` is placed in the session's skills beside the app's picked ones. A name already there is not
overwritten — the app's picked skill wins, and among repositories the one picked first wins.

## 1. Context

- ADR qp0162 carries a picked repository's `CLAUDE.md` but not its skills. The skill picker lists only the app's own
  catalog, so a repository's skills (q-play's `write-spec`, `intent-review`, …) were in the clone but not loaded — the
  conversation runs one directory above the clone, where Claude Code does not look for project skills (2026-09-30).
- A repository's skills are written for its developers the way its `CLAUDE.md` is, and the `CLAUDE.md` is already carried
  as it is.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Which | Every skill under the picked repository's root `.claude/skills/` (a directory with a `SKILL.md`), with no pick of its own | decided 2026-09-30 | "리포 스킬 전부 자동" |
| (2) A shared name | The app's picked skill wins; between repositories, the one picked first | decided 2026-09-30 | The app's skill is the one the person picked by name |
| (3) When | Each turn, after the clone step, into the skills directory the setup has just emptied and filled | — | A repository taken out of the setup takes its skills with it from the next turn, as ADR qp0162 (5) |
| (4) A failure | Warned; the turn goes on with the skills it has | — | As a failed clone (ADR qp0162 (2)) |

This partly supersedes [qp0162](qp0162-a-conversation-picks-what-it-works-with.md) §2 (5) (only the picked skills are placed).

## 3. Alternatives

- **The repository's skills as candidates in the skill picker, placed only when picked.** Offered; automatic
  was chosen. It would need the server to read skills out of a clone that exists only inside a sandbox.
- **The repository's skill winning a shared name.** Offered; the app's won.

## 4. Consequences

- The console's `/` candidates and `/help` still list only the app's skills; a repository's skill typed as `/<name>` is
  handed on as natural language and run inside the wall (console_chat I11), like any skill word.
- Nested `.claude/skills/` (such as `gateway/.claude/skills/` in q-play) are not placed — only the repository root's.
