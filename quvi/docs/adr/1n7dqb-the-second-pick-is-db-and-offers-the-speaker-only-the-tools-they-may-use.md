# 1n7dqb. The second pick is 「DB」, a choice of DBs, and offers the speaker only the tools they may use — Decision Record

> Partly superseded 2026-11-17: the key the catalog and the writes were read on — 회사 DB has no service key; the catalog is the list mcp-fuse gives for the speaker's own token, of which the app takes the tools the gateway's company-DB resource marks (not the door's `?actor=` catalog). Of §2 (5), the `QPLAY_FINANCE_TOOLS_*` variables do not stay: 회사 DB has no key and no switch, and its one setting is `QPLAY_MCP_FUSE_URL`; the other internal names stay.

> Date: 2026-11-13
> Affects: `../spec/access_tools.md` (§1, Vocabulary, I4, I14, I17, I20, I21, Contracts, Out of scope) · `../spec/console_chat.md` (I40, I45) · `../cp_share/deployment.md` (the second key's lines) · `server/src/modules/access-tools/AccessToolSlots.ts` · `server/src/modules/access-tools/AccessToolsClient.ts` · `server/src/modules/access-tools/DbWriteGroups.ts` · `server/src/controllers/access-tools-mcp.controller.ts` · `server/src/modules/access-tools/AccessToolWriteCard.ts` · `server/src/modules/webchat/ChatSetupService.ts`·`texts.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `web/src/chat/setup.tsx` · #1638
> Partly supersedes [l6ti6g](l6ti6g-finance-tools-are-a-pick-of-their-own-on-a-second-key-and-a-triggered-conversation-writes-through-the-same-card.md): the second pick's name as a person sees it, and which of its key's tools a turn offers.

## 0. Summary / TL;DR

The setup's second gateway pick, 재무 도구, is shown as **DB**: inside it the person picks the DBs the conversation
writes to — today one, **회사 DB** — and beside each sees what they can write there. A turn offers 회사 DB's tools as the
gateway's catalog **asked for the speaker** answers, so a tool on a table the speaker holds no grade on is never
attached. Every write still waits on the same [실행] card, now titled `DB 쓰기 · 회사 DB`. The internal names stay.

## 1. Context

- **The pick was named after one kind of table.** 「재무 도구 (회사 DB)」 left a person asking which pick registers a
  customer, whether equipment goes there too, and whether they could write at all (#1638).
- **What a person may write is the gateway's grade per table**. The key's catalog listed
  every act the key was granted, so a person without a grade was offered tools that could only refuse them.
- **The gateway can answer its catalog for one actor** — `GET …/act` with the actor the service vouches for, as a call
  names it, each write naming the tables it writes.
- **Every company-DB write is meant for this key** — the registry's writes, the finance tools and the load tool, so the pick is no longer about finance alone.

## 2. Decision

Decided 2026-11-13 on #1638.

1. **The pick is shown as 「DB」, a choice of DBs.** The person picks, inside it, which DBs the conversation writes to. There
   is one, 회사 DB (the access gateway's company DB); it is drawn as a list of one, so another DB is one more row.
2. **Beside each DB, what this person can write there** — the kinds of write (재무, 고객사·담당자, 구성원, 장비, 적재)
   named from the catalog asked for them; when there is none, the row says so.
3. **Every company DB write goes through the [실행] card**, unchanged; the card is titled `DB 쓰기 · 회사 DB`.
4. **A tool for a table the speaker holds no grade on is never attached.** The turn, the press and the setup ask 회사
   DB's catalog with the speaker as actor; each reading is kept per key and actor, for as long as a reading was kept
   before. GWS 도구 keeps asking without one: the Google tools are each person's own.
5. **Internal names stay**: the setup's id `finance-tools`, the stored pick `finance`, the server's name, the relay path,
   the `QPLAY_FINANCE_TOOLS_*` variables. A saved setup that picked 재무 도구 has picked 회사 DB.

## 3. Alternatives

- **Keep the key's catalog and let the gateway refuse.** No new reading, but the model is offered tools that cannot
  succeed for this person, and the setup cannot say what they can do.
- **A new setup field for the chosen DBs.** Each DB is one MCP id already, so the setup's `mcp` list holds the choice;
  a field would hold the same thing twice.
- **Merge 사내 quvi into the DB pick.** Not decided; it stays as it is.

## 4. Consequences

- **The setup reads the gateway when it opens** — one catalog reading per person, reused for a minute; when it cannot
  be read the row says so and the DB can still be picked.
- **The app names kinds of write by the tables the catalog says each write writes** (`writes`), not
  by the tool's name — a tool may write two tables, and for a person the catalog names only those they may write. The
  load tool (`registry_load`) is its own kind, 적재. `contract_documents` counts as 재무 (one of the eleven tables the finance grade reads),
  `document_provisions` as 고객사·담당자 (which customer was given which document), `grade_members` as 구성원. A write whose
  tables no kind holds is shown by its own name until a kind is added.
- **A grade given or taken shows in a turn within a minute** — the life of a catalog reading.
