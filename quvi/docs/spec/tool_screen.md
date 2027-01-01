# Tool Screen — Business Intent

> ID prefix: TSC
> Related: `orchestrator_adapter` (AGH-I29 — how a conversation meets a server) · `quvi_app` (QAP-I13 — what is an App; QAP-I16 — opening a link) · `quring_identity` (PID-I36 — registering a server) · ADR w8pw39

## 1. Purpose / Why

Customers attach different MCP Servers, and few servers bring a screen for their results. A Tool Screen lets an admin decide how one tool's result looks, as configuration and not as code, so that a list a person has to act on is drawn as one instead of being retold by the model.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| attached | The tool has a Tool Screen now. |
| kept | The result a server gave to one call is stored with that call. |
| needs a check | The output schema the server declares now differs from the one stored when the Tool Screen was attached. |
| previewed | A page not attached yet stands on its confirmation card, drawing a result file. |
| could not draw | The last time the page did not come up or its script failed. |

### Actions

| Action | Meaning |
|---|---|
| draw | Show a result to a person in the conversation. |
| keep | Store the result of a call, whole. |
| give | Answer a request for a kept result. |
| attach | Make a page the Tool Screen of a tool, new or in place of the one before. |
| remove | Leave the tool without a Tool Screen. |
| restore | Attach an earlier version again. |
| save | Write what one call gave as a result file. |
| ask | Have the agent put a question to the person and wait for the answer. |
| refuse | Say why and change nothing. |
| do nothing | Leave everything as it was. |

### Other terms

- **result file**: what one tool call gave, saved whole as a file of the conversation (TSC-I8).
- **Tool Screen**: one HTML page attached to one tool of one registered MCP Server, which draws that tool's result.

## 3. Invariants

#### TSC-I1 · What draws a tool's result
- **Applies to**: a finished tool call in a conversation of the self-run loop
- **Evaluation**: first matching row, top to bottom

| # | Condition | draw |
|---|---|---|
| 1 | the call failed | the call alone, no screen |
| 2 | the tool has a Tool Screen **and** the call's result is kept **and** the person looking started the turn | the Tool Screen attached now, handed the kept result |
| 3 | the server names a screen for the tool | that screen (QAP-I13) |
| 4 | otherwise | the model's text and tables |

- **Also**:
  - the tool is found by the name its server was registered under and the server's own name for the tool, also when it stands as `<server>__<name>` (AGH-I29).
  - of several calls of one tool in one answer only the last stands open; each earlier one is one line of the tool's name and its arguments, and opens when pressed.
  - the model is told that the person sees the result on a screen, so it writes the point and the next step and does not list the result again.
  - the confirmation before a write is always quring's own and shows the values that will run; no Tool Screen changes it.
- **See**: TSC-I2 · TSC-I3 · AGH-I29 · QAP-I13
- **Why**: a page an admin attached says more about this deployment than the one a server ships. What a person approves must be what runs, so nothing attached may draw it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/ToolScreenHandler.java` · `quvi-agent/src/main/java/com/daquv/quviagent/toolscreen/TurnToolScreens.java` · `quvi-web/frontend/src/session/ToolScreenCard.tsx`
- **Tests**: none
<!-- /generated -->

#### TSC-I2 · The result is kept from the one call, and the tool is never called again to draw it
- **When**: a call of a tool that has a Tool Screen ends
- **If all**:
  - the call succeeded
  - its result is at most 1 MB
  - the person who started the turn still stands in the conversation
- **Then**: keep the arguments and what the server gave, not the shortened text the model reads, without the bytes of images, sounds and files
- **Otherwise**: do nothing
- **Also**: a call made before the Tool Screen was attached has no kept result. A kept result is deleted with its conversation and when its turn passes retention. No result is written to the Audit Log or a server log.
- **See**: TSC-I1 · DL-I20
- **Why**: a second call of a tool that writes does the work twice, and a second call of one that reads may answer differently from what the model spoke of.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/ToolScreenHandler.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/ConversationRetention.java` · `quvi-agent/src/main/java/com/daquv/quviagent/toolscreen/ToolResultStore.java`
- **Tests**: none
<!-- /generated -->

#### TSC-I3 · A kept result is given only to the person who started the turn
- **When**: someone asks for the kept result of a call
- **If all**:
  - they started the turn of that call
  - the result is kept
  - the tool has a Tool Screen now
- **Then**: give it
- **Otherwise**: refuse, as for something that does not exist
- **Also**: a previewed page and its result are given the same way, to that person only, with the page of the card and not the attached one, and are deleted when the card stops waiting. So is the page a server names with its question (QAP-I7), read once from that server as that person; it is handed the call's arguments and an empty result.
- **Why**: it was read with that person's own token, and the others in the conversation may not be allowed to read it at its source. They see the answer that was shared.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/CardPreview.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/toolscreen/ToolResultStore.java`
- **Tests**: none
<!-- /generated -->

#### TSC-I4 · What the page may do
- **Applies to**: a Tool Screen drawing a result
- **Rule**: the page receives the arguments and the result by the MCP Apps notifications, and quring's colours, fonts, radii and spacing as CSS variables; it follows the theme and the language. It may sort, filter and unfold what it was given, change its height, and ask to open a link, which opens as QAP-I16 says. It calls no tool, reaches no network, loads nothing from outside, sends no message and saves no file. The console can read the words a person sees on it, to tell them to the voice of the person who looks at it (QAP-C33); of a field only its name and whether something is in it. It draws a mark around a button there when that person asks the voice for it, and presses none (QAP-C31).
- **See**: QAP-I16 · QAP-C31 · QAP-C33
- **Why**: the page is seen by everyone with their own data in it, and one person wrote it. A page that can reach nothing cannot carry that data out.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/host/attachedScreen.ts` · `quvi-web/frontend/src/host/toolFrame.ts`
- **Tests**: none
<!-- /generated -->

#### TSC-I5 · A page that does not draw gives way to the result as text
- **When**: a Tool Screen is drawing a result
- **If any**:
  - it has not said within 5 seconds that it is ready
  - its script fails
- **Then**: remove the page, draw `이 결과를 화면으로 그리지 못했어요` with a folded `결과 보기` that holds the result as it came, and keep on the Tool Screen the time of this last failure, without the result
- **Otherwise**: do nothing
- **Also**: a previewed page gives way the same and nothing is kept on the Tool Screen; the card can still be approved or rejected.
- **Why**: an outside server changes the shape of its results without notice, and the model was told not to list the result, so without this the person would have nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-web/frontend/src/host/AttachedFrame.tsx` · `quvi-web/frontend/src/session/ConfirmPreview.tsx` · `quvi-web/frontend/src/session/ToolScreenCard.tsx`
- **Tests**: none
<!-- /generated -->

#### TSC-I6 · Who changes a Tool Screen, and what is refused
- **Applies to**: a request to attach, remove **or** restore a Tool Screen, **or** to read the list of them
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | attach | remove | restore |
|---|---|---|---|---|---|
| 1 | the person does not hold `quring.mcp-server.register` (PID-I15) | yes | no | no | no |
| 2 | attaching, and the page is over 1 MB, **or** is not HTML, **or** takes a script, a style, an image or a font from outside, **or** calls a tool | yes | no | no | no |
| 3 | attaching, and no such server is registered **or** the server has no such tool | yes | no | no | no |
| 4 | attaching, and no result file of that tool is named to preview, **or** its result is over 1 MB | yes | no | no | no |
| 5 | removing **or** restoring, and there is no such Tool Screen or version | yes | no | no | no |
| 6 | attaching | no | yes | no | no |
| 7 | removing | no | no | yes | no |
| 8 | restoring | no | no | no | yes |
| 9 | otherwise | no — the holder reads the list | no | no | no |

- **Also**: there is one per server and tool for the whole deployment, none per person. Each is changed in a conversation behind a confirmation card that names the server and the tool and says that everyone's conversations use it from the next turn. The card of an attaching draws the page with the result file, and what is attached is the page it drew, even when the file changed since. It warns when the page itself holds text of that result, and when the server names a screen of its own for the tool. The Audit Log records who changed which tool's screen, without the page. Removing a server removes its Tool Screens, and the confirmation says how many.
- **See**: PID-I15 · PID-I36 · AGH-I35
- **Why**: it changes what everyone sees of a server, so it belongs to whoever answers for the server being there.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/EditAreasTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/ToolScreensArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/toolscreen/SampleValues.java` · `quvi-agent/src/main/java/com/daquv/quviagent/toolscreen/ToolScreens.java`
- **Tests**: none
<!-- /generated -->

#### TSC-I7 · Earlier versions stay, and going back is a change like any other
- **Applies to**: every change of a Tool Screen
- **Rule**: a change keeps the version before it, with who made it, when and why, up to the newest 20. Restoring attaches the earlier page as a new version. The output schema the server declared when a page was attached is stored with it; when the server declares another one now the Tool Screen is marked as needing a check and goes on drawing.
- **Why**: a page is written by an agent and approved at a glance, so a bad one must be easy to take back. A changed schema often breaks nothing, so it is a mark and not a stop.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/toolscreen/ToolScreenStore.java`
- **Tests**: none
<!-- /generated -->

#### TSC-I8 · A result is saved whole as a file, by calling the tool the ordinary way
- **When**: the agent asks to save the result of an MCP tool as a file
- **If all**:
  - the person of the turn holds `quring.mcp-server.register` (PID-I15)
  - the conversation has a workspace
  - the tool is one this turn offers of an attached MCP Server
- **Then**: call the tool once with the same token, confirmation and Audit Log line as any call of it (AGH-I29), and save the arguments and what the server gave, without the bytes of images, sounds and files, under `tool-results/`
- **Otherwise**: refuse, calling nothing
- **Also**: a failed call and a result over 1 MB save nothing. The file is not under `outputs/`, so no answer carries it, and it is not told to the model as an upload.
- **See**: SBX-I4 · TSC-I2
- **Why**: the model reads a shortened text, which does not say what a page will be handed. The file holds one person's data, so it stays in that person's conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/SaveToolResultTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/toolscreen/TurnToolScreens.java`
- **Tests**: none
<!-- /generated -->

#### TSC-I9 · After a server is registered, screens are offered once and never made unasked
- **When**: an MCP Server is registered in a conversation
- **If any**:
  - it has a tool that says it only reads and names no screen
  - its tools cannot be read yet, because the person has not consented to it
- **Then**: ask the person once whether to make Tool Screens for up to three such tools they would use often; for the second, once the tools can be read
- **Otherwise**: do nothing
- **Also**: no page is made unless the person says so, and each is attached as TSC-I6 says.
- **See**: PID-I36 · TSC-I6
- **Why**: whoever registers a server is the one who may decide how its results look, and seldom knows it can be decided. A page made unasked would change what everyone sees.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/McpServersArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/toolscreen/ToolScreens.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Drawing the results of several tools together**: a Tool Screen draws one tool's result.
- **A screen the server names itself**: `quvi_app.md` (QAP-I13; with a question, QAP-I7).
- **Claude Code and Codex conversations**: no tool's screen stands there.
