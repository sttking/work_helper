# l6ti6g. Finance tools are a pick of their own on a second key, and a triggered conversation writes through the same card — Decision Record

> Partly superseded 2026-11-13: §2.2 — the second key is meant for every company-DB act (the registry's writes and the load tool), not the finance acts only.

> Partly superseded 2026-11-13 by [1n7dqb](1n7dqb-the-second-pick-is-db-and-offers-the-speaker-only-the-tools-they-may-use.md): the pick is shown as 「DB」, a choice of DBs holding 회사 DB, with what the person can write beside it, and offers the speaker only the tools the catalog asked for them lists. The second key, the card and the triggered conversation stand.

> Partly superseded 2026-11-17: §2.2, §2.4 and §4 — 회사 DB has no second service key and no switch of its own; it is called through mcp-fuse with the speaker's own token for it, and the app keeps no service-key mode for it (and no use of the service door). This record's rejection of mcp-fuse was about the confirmation card — mcp-fuse has none, and nobody answers the model in a triggered conversation — and that stands: the card stays the app's, and mcp-fuse only carries the call. The pick, the card and the triggered conversation stand.

> Date: 2026-11-12
> Affects: `../spec/access_tools.md` (Vocabulary, I12, I13, I17, Out of scope) · `../spec/console_chat.md` (I40, I45 — the pick) · `../cp_share/deployment.md` (the second key) · `server/src/config/access-tools.properties.ts` · `server/src/modules/access-tools/AccessToolsClient.ts` · `server/src/modules/access-tools/AccessToolsTurnService.ts` · `server/src/modules/access-tools/AccessToolWriteCard.ts` · `server/src/controllers/access-tools-mcp.controller.ts` · `server/src/modules/webchat/ChatSetupService.ts`·`chat-setup.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · #1638

## 0. Summary / TL;DR

A conversation reaches the company DB's finance write tools through a second pick, **재무 도구**, beside GWS 도구 and
never inside it. It is the access tools' machinery a second time — the gateway's catalog, a waiting write, the
confirmation card that only its person's press runs, 24 hours, 30 days — on **a second service key** granted the finance
acts only. A triggered conversation uses it the same way: its turn posts the card and answers; the trigger's owner
presses it, and the outcome goes on in the conversation. A card whose arguments are a long list shows the preview's
summary first and the list folded. The purchase trigger is meant to keep one conversation.

## 1. Context

- **#1638 has a business-team member load 경리나라's purchases into the company DB and confirm them after each payment
  day**, from a trigger they register, and record quotes, contracts, receipts and costs in conversation. The gateway's
  side is a finance grade and the write tools.
- **A triggered conversation is told not to ask its person anything** (`triggered_conversations.md` I3). The registry
  tools reached through mcp-fuse confirm by the model asking in words and calling again with `confirm: true`; in a triggered conversation that is a model confirming to itself.
- **The app already has a write only a press runs**: the access tools ([19p7dx](19p7dx-the-app-serves-the-access-gateways-tools-and-a-write-waits-for-its-persons-press.md)).
  The card names the tool, whose authority it runs with and every argument, and the press, which needs the person's
  login session, is the one step the model cannot take. The press's outcome enters the conversation as its next message
  and starts a turn.
- **GWS 도구 carries the Google tools only.** The registry's writes were taken off
  `qplay_acts`: a person's own mailbox and the company's master data are two kinds of tool, and an
  orchestrator picking from one server has to tell them apart from descriptions alone.

## 2. Decision

Decided 2026-11-12 on #1638.

1. **A second pick, 재무 도구.** The setup offers it beside GWS 도구, and a turn attaches it only when the conversation
   (or the trigger's setup) picked it. It is one more MCP server on the turn, answered by the app, on a turn token
   pinned to it; the access tools' token does not open it and its token opens nothing else.
2. **A key of its own.** The app calls the gateway's service door for this pick with a second service key, granted the
   finance acts and nothing else. `qplay_acts` stays the Google tools' key. Each pick offers exactly its key's catalog;
   the app keeps no list of either.
3. **The same machinery.** Everything 19p7dx and `access_tools.md` say of a write holds unchanged: the actor is the
   turn's speaker; a write is stored and carded, never run by the call; the preview is asked for with the dry-run
   argument and shown on the card; only the speaker's press runs the stored call; a card is good for 24 hours; a stored
   call is deleted after 30 days; an unreadable outcome is unknown. The app decides nothing about who may write — the
   gateway's grade does.
4. **Not mixed with GWS 도구.** Two picks, two servers, two keys: the reason the Google tools were separated from the
   registry's writes holds, and the finance tools are the registry's writes.
5. **A triggered conversation writes through the card.** A trigger whose setup picks 재무 도구 runs as its owner
   (`triggered_conversations.md` I2), so the cards are the owner's. Posting a card is not a question: the turn posts it
   and answers, and does not stop to wait. The owner's press — which needs their login session — is the confirmation; its
   outcome is the conversation's next message and starts the next turn, which may post the next card (a load, then a
   period's confirmation). The run's notice reaches the owner as for any trigger. Nothing in the app names who receives
   the cards: they go to whoever registered the trigger.
6. **A long list is folded (decided 2026-11-12).** A purchase load carries hundreds of entries, and the card shows every
   stored argument (`access_tools.md` I7). The card shows the preview's summary first — new, changed, unchanged — and a
   list argument folded under it, opened by the person. Nothing is left out: folded is still shown.
7. **The purchase trigger keeps one conversation (decided 2026-11-12).** Its cards then gather in one thread, and each run starts without the earlier
   runs' words (`triggered_conversations.md` I16). This is the registrant's setting on the 트리거 screen; the app forces
   nothing and the person who sets the trigger up is told.

## 3. Alternatives

- **Grant the finance acts to `qplay_acts`, in GWS 도구.** No new key or pick, but it undoes what was separated:
  one server again holding a person's mailbox and the company's books. Rejected.
- **mcp-fuse, as the other registry writes.** In a triggered conversation there is nobody to answer the model, and a
  press is not part of that path. Rejected for conversations; the tools stay there for 사내 quvi's own use.
- **A load without a press in a triggered conversation.** One press fewer per run, and a write the person never saw.
  Rejected (gateway 97ciui).
- **Split a long load into a card per day.** Many cards and many presses for one read. Rejected for folding.
- **A new conversation per run.** The cards of one month would spread over a thread each. Not the recommendation; it
  stays the registrant's choice.

## 4. Consequences

- **One more key to issue and place**, bound to the app server's box, as `qplay_acts`. control-plane issues it.
- **The trigger's owner needs three things**: the finance grade (given by an admin), the 경리나라 list
  ([s7rp4k](s7rp4k-serp-is-read-with-the-companys-one-client-by-the-people-on-a-list.md)), and the trigger with both
  picks in its setup.
- **A card not pressed in 24 hours expires**; a period left unconfirmed is carded again on the next run.
- **The outcome message is a turn**, as 19p7dx: every press spends a run of the owner's.
- `access_tools.md` changes in the implementation: the out-of-scope line on the registry's writes and the second pick.

### Not decided here

- **The switch.** Whether 재무 도구 has a switch of its own or is offered under the access tools' switch whenever its key
  is set.
- **The names**: the second key's, the server's on the turn, and the environment variables'.
- **How the card draws hundreds of items in practice**, and the service door's request size limit for a call that
  carries them — not measured.
- **Whether the trigger's cron can express a month's end** (97ciui).
