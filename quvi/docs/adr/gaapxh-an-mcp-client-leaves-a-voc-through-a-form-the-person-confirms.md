# gaapxh. An MCP client leaves a VOC through a form the person confirms — Decision Record

> Date: 2026-12-07
> Decision: The MCP data surface offers one write tool, `RegisterVoc`, that opens a VOC through the same register path as the chat screen. The call stores nothing: the person picks the reason from the fixed list and writes the content in a form the client shows (MSF-C8), and only that confirmation registers it. The tool description, not the server, decides when an agent offers it: only after the user objects to an answer, and only after asking them.
> Rejected: a link in the answer to a VOC page — needs a new page and a way to sign the person in, and a client that cannot show a form usually cannot open a link either (MSF-C9), so it does not widen reach; kept as a later fallback. Offering the tool on every answer — it reads as asking for a rating, which VOC-I14 forbids. Letting the agent pass the reason — the reason is the person's judgement of the answer and must be the one they confirmed. A second operator surface for VOCs from MCP — a VOC is an Issue and stays on the Issue list (VOC-I15).
> 영향 도메인: voc, mcp_server_forward, ui_ux

## 1. Context

A user who gets a wrong answer from `AskData` in an MCP client has no way to leave a VOC: registration existed only on the chat screen and in the response link of a Notification mail. The wrong answer passed as a successful run (VOC-I14's reason for VOC existing). Users also often do not know VOC exists, so a button or command they must already know does not reach them.

## 2. Decision

- `RegisterVoc(workflowId, content?)` on the data surface (`/mcp/data`), not the operator surface: the callers are the users who ask questions, not operators.
- The first call checks that `workflowId` is a finished `AskData` answer of the caller's own and returns a form: the three reasons of the chat screen plus cancel (the default), a free-text content field, and the question and answer shown as a summary. Nothing is stored.
- The confirmed form runs `ChatVocService#create` as the token's person, so VOC-C1 holds unchanged: only a turn the reporter can see, in the Universe the reporter stands in. The VOC body and utterance are built by the server from the stored turn, not taken from the agent.
- A client that cannot show a form gets the result with a line that nothing was written, as every MSF-C8 tool does.
- The chat screen keeps its own entry. A write has at most one outlet per channel (UX-I1): the screen on the browser channel, this tool on the MCP channel. Both go through one core path (UX-I2).
- The chat Orchestrator does not see the tool: its user has the screen's button, and the form needs a client in front of a person.

## 3. Why

The form is the one place a person, not the agent, chooses the reason and states what was wrong; elicitation is how QUVI asks a person through a client (MSF-C8), already used for `ExecuteSql` writes on this surface. Putting the "when to offer" rule in the tool description keeps the server free of a trigger heuristic and keeps the offer an answer to the user's own complaint, never a prompt to rate.

## 4. Consequences

- **`voc.md`** — VOC-C12 (register from an MCP client); VOC-C1 and VOC-I14 unchanged.
- **`mcp_server_forward.md`** — MSF-C8 now also covers `RegisterVoc` on the data surface; MSF-DC2 lists the tool.
- **`ui_ux.md`** — none: UX-I1 already allows one outlet per channel.
- Not decided here: where an MCP-only user reads an operator's answer. The VOC lists on the user screen (VOC-I9, VOC-C9) are where it is read; whether a user with no way into that screen needs another place waits for a deployment that has one.

## Appendix

### Changelog
- **2026-12-07** — Written.
- **2026-12-07** — Amended after review: the MCP form carries no reason list. The agent writes the VOC text freely and in full (it has the conversation), the person confirms and may edit it, and the VOC has no reason line, so its title is the text's first line and a notification carries no reason (VOC-I8). The "Rejected: letting the agent pass the reason" entry above no longer applies; `RegisterVoc` takes `workflowId` and `content`, both required.
- **2026-12-07** — Amended: chat's Orchestrator is offered `RegisterVoc` too (the earlier "chat's Orchestrator does not see the tool" no longer holds). Chat cannot show the form, but it has its own human-in-the-loop: the call leaves the agent's text as a card at the end of the answer and the person sends it from the report form the card opens (VOC-C12 row 3). The tool is also offered only to people the chat screen's VOC entry is open to.
