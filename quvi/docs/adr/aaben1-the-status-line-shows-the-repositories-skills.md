# aaben1. The status line and the `/` candidates show the skills a conversation carries — a repository's included, as the last turn placed them — Decision Record

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I40 · I45 · §6) · `server/src/modules/orchestrator/OrchestratorSandboxService.ts` · `server/src/modules/webchat/ChatContextService.ts` · `server/src/db/schema/chat_session.ts` · `web/src/chat/composer.tsx`

## 0. Summary / TL;DR

The sandbox's copy of a picked repository's skills ([qp0180](qp0180-a-picked-repository-brings-its-skills.md)) reports
what it placed; the turn keeps that on the session. For a conversation with a setup, the status line's skill item counts
the picked skills plus those, and names them by where they came from when pointed at; the composer's `/` candidates and
its command marking use the same list instead of the app's catalog.

## 1. Context

- After qp0180 a conversation that picked q-play and knowledge-storage carried fourteen skills, and the status line said
  "스킬 0": it counted only the setup's own picks (2026-09-30, raised in conversation).
- The server did not know a repository's skills: they are copied inside the sandbox, from a clone that exists only there.
- The `/` candidates listed the app's whole catalog, so under a setup they offered skills the conversation did not carry
  and missed the repositories' ones — typed by hand they still ran (console_chat I11), but nothing showed they were there.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where the names come from | What the copy placed in the last turn, reported by the copy and kept on the session | decided 2026-09-30 | It is exactly what was carried — a collision or a failed clone shows as it happened |
| (2) What the item shows | The total, with the names grouped by where they came from (picked, then each repository) in its tooltip | decided 2026-09-30 | — |
| (3) The `/` candidates and marking | Under a setup, the skills the conversation carries; without one, the app's catalog as before | decided 2026-09-30 ("등록된 스킬들은 자동으로 슬래시 커맨드로") | A candidate that the turn would not carry is a false offer |
| (4) A repository taken out | Its skills drop from the list at once; one added shows from the turn after | — | Its skills are known only once placed |
| (5) A failed copy | Keeps the last record | — | What was placed is unknown; qp0180 (4) goes on with what it has |

A skill word stays natural language to the server (console_chat I11); nothing here makes it a command.

This partly supersedes qp0180 §4 (the `/` candidates list only the app's skills).

## 3. Alternatives

- **Read each repository's `.claude/skills/` from GitHub, as the speaker, when the status line asks.** Offered; it
  would show them before the first turn, but costs a call per refresh and can differ from what the turn actually placed.
- **Show the picked and the repositories' counts apart** ("0 + 리포 14"), or **the total alone** with no names. Offered; the
  total with names was chosen.
- **Make skill words server commands.** Not taken: a command per skill is server code per skill (console_chat §6).

## 4. Consequences

- Before a conversation's first turn, and for a repository picked since, the repositories' skills are missing from the
  count and the candidates until the next turn ends.
- The session gains a nullable column; the record is replaced each turn under a setup with repositories.
- `/help` still lists only the app's skills.
