# eom4eo. An answer is reported through quvi's RegisterVoc, not an app button — Decision Record

> Date: 2026-12-07
> Affects: `../spec/quvi_link.md` (I22–I25 emptied; §1 · §3 · §5 · §6 · §7) · `../cp_share/deployment.md` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/quvi/quvi.module.ts` · `server/src/modules/chat/chat.module.ts` · `server/src/config/{env,InternalQuviProperties}.ts`

## 0. Summary / TL;DR

The 🚩 답변 신고 button under an internal-quvi answer, its reason dialog, and the client that filed the report into
web_quvi are removed. quvi's data MCP surface now has a `RegisterVoc` tool
(quvi#9544, merged 2026-12-07): the agent writes the VoC text freely, the person reviews, edits and confirms it in the MCP
client's form, and nothing is stored until they confirm. The internal quvi is attached to every turn through that same
surface, and q-play already asks a form elicitation as the conversation's question card
([akvdmy](akvdmy-an-mcp-servers-form-elicitation-is-asked-as-the-conversations-question-card.md)). The agent can therefore
leave a VoC by itself, and the app's own path is a second door to the same record.

## 1. Context

- The report button was given to a conversation answer because the conversation had no way to reach quvi's VoC record
  (#591). The button carried quvi's `workflowId`, opened a dialog with one of four fixed reasons and optional details,
  filed the report into web_quvi as the person who pressed it (`POST /api/report`), and told them the receipt by DM.
- quvi#9544 (with #9540) gave quvi's data surface the `RegisterVoc` tool. It takes a `workflowId` of the user's own
  answer and the text the agent wrote; the person's confirmation is an elicitation form the MCP client draws.
  In q-play that form is the conversation's question card (#1916, #1919, #2036), so the confirmation already has a place
  in the conversation.
- The four fixed reasons are what #9544 removed on quvi's side: the VoC is now free text.
- The only readers of `QPLAY_WEB_QUVI_URL` and of the quvi `workflowId` the stream parser pulled out of the `AskData`
  result were the report button (measured 2026-12-07 by search of `server/src`, `web/src`, `contracts/src`).

## 2. Decision

The app has no report path of its own. Removed: the report button and its card, the reason dialog and the DM of the
result, the card action that handled them, the client that filed the report, the stream parser's extraction of the quvi
`workflowId`, and the web_quvi address setting. A wrong answer is reported by the agent through `RegisterVoc`, which the
internal quvi's own surface offers; q-play adds no code for it. The database holds nothing for the report (the app kept
no report table), so no migration.

## 3. Alternatives

- **Keep both** — rejected. Two doors lead to one record, and the button's four fixed reasons are exactly what #9544
  removed in quvi: the same VoC would be filed in two shapes.
- **Keep the button as a shortcut that calls `RegisterVoc`** — rejected. The person's words belong to a conversation with
  the agent, which knows the question, the SQL and the steps; a button filing a fixed text on its own would be a
  second author of the report.

## 4. Consequences

- The reporter is the person whose `AskData` answer it is — `RegisterVoc` takes a `workflowId` of the user's own. A
  person no longer reports another person's answer from a shared space, as the button's presser could.
- The reason line is gone with quvi's fixed reasons.
- The DM of the result is gone. The agent says in the conversation whether the VoC was registered.
- A VoC is left only when the agent offers it after the person objects to an answer; there is no standing button under
  every answer to press without a word.
- The person's review shows as the conversation's question card, which is where a form elicitation is already asked.
- `QPLAY_WEB_QUVI_URL` is read by nothing in the app. An environment that still sets it is harmless (unknown variables are
  ignored); control-plane can drop it from the box's configuration.
- The report path's own failure modes leave with it: a 401 from web_quvi after an API key rotation, and a new hire who
  could report only after the gateway's nightly run.
- Not touched and not verified: the gateway's VoC provisioning of quvi users and the `triaging-voc` skill that reads the
  queue (`gateway/`) are quvi-side and may be obsolete now; that is for the gateway's owners to decide.
