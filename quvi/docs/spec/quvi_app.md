# App — Business Intent

> ID prefix: QAP
> Related: ADR zr4sjn (an app's owner and who it is shared to) · `app_shell` (SHL — the frame an App's screen sits in) · `deployment` (DEP-D19 — how a bundle is isolated and served) · `starter_question` (SQ-I44 — an app's Starter Questions) · `quring_identity` (PID — the tokens quring mints, the MCP Servers registered on it, and the Groups an app is shared to: PID-I27·I28) · `mcp_server_forward` (MSF-C8 — how the data surface asks a person) · `audit_log` (AU-C11 — quring's own lines) · `report` (CR-I7·I26·I27·A2 — the sharing rules whose reasons a person's App keeps) · `chat_workspace` (CW — the workspace the Canvas is the floor of) · `console_chat` (CCH-I41 — a result file's download chip)

## 1. Purpose / Why

An App is a screen that is not part of the console's own code: a bundle the product ships or an organization uploads, run in a sandboxed frame that can reach nothing of the page around it. What makes it useful is the data and the settings behind it, and those already have one door — the MCP tools quring's servers offer to a person under that person's own rights. So an App gets no door of its own: it asks the screen that hosts it to call a tool, the host calls only what the app said up front it would call, and the call goes out as the person who opened the app. An App is a way to build an app on MCP, not only on the product's own tools: besides the servers quring attaches, it calls the MCP Servers the deployment registered on quring — a server in front of the organization's business systems, for one — under the same rules. A write is a decision the person makes each time it happens — not when the app was installed, not when it was opened, not because a similar write was allowed a minute ago — because the app's code is not the person, and an app that could write once allowed would write whatever it liked after that.

A person can own an App too. There is no separate kind called report or dashboard: a screen a person saves is an App, and the one a person set as their first screen is what opens when they sign in. A person's App belongs to that person and to no data scope: quring has no Universe, which is the data side's unit and one server's business, so what data a call reads is that server's to decide from the person calling, and a screen is not tied to the data it happens to read. It is shared, reading only, with people, Groups or the whole deployment, and is made and changed in a conversation with the Orchestrator.

The Canvas is where that work happens: the Chat Workspace beside the conversation, a place to make and change things, not a kind of thing. Its tab strip holds what is open in it side by side: the page the conversation made, and the SQL editor tabs. A screen made there is a draft until a person saves it, and only a saved screen is an App. Two other things come onto the Canvas and are not apps — a screen a data tool attaches to its result, which is never saved, and a file, which stays a result of the turn that made it. The Canvas follows the way a vendor's chat product keeps what a person makes beside the conversation (Claude Artifacts): save to keep, read when shared, copy to change. It does not follow publishing to the open web: the product is for an organization's own network, so an App is shared only inside its deployment.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| done | The tool ran; the app receives its result. |
| error | The server refused or failed the call; the app receives the server's words as an error result. |
| asked | Nothing has run; the person is being asked whether this one call may run. |
| rejected | The person said no; nothing was written, and the app receives an error result saying so. |
| draft | A screen the Orchestrator opened in the Canvas that no person has saved. It is not an App yet. |
| PERSONAL | A person's App visible to its owner only. Taking sharing down returns to it. |
| USERS | Readable by the usable accounts the owner picked, whichever Groups they are in. |
| GROUPS | Readable by the members of the Groups that were picked. A person in several picked Groups reads it once, and reads it if any one of them has them. |
| ALL | Readable by every usable account of the deployment. |

### Actions

| Action | Meaning |
|---|---|
| port | Give the admin App an operation of a web_quvi admin screen. |
| declare | Name, in the app's manifest, each MCP tool the app calls and the server it belongs to. |
| refuse | Answer the app's call with an error without sending anything anywhere. |
| hand on | Pass the app's call from the host to quring, naming the server the manifest declares the tool under. |
| ask | Put one call, or one file, to the person in the console's own confirmation dialog and wait for approve or reject. |
| run | Send the call to the server that owns the tool, as the person, and hand the server's answer back to the app. |
| decline | Tell a server that asked about a call that the person said no, so it can record it. |
| record | Write quring's audit line for one step of a call, or for one file the host saves. |
| save | Hand a file an app gave the host to the person's browser as a download. |
| show | List the app among the person's apps, offer its Starter Questions (SQ-I44) and draw its screen at its address. |
| tell | Hand the app a value in the host context, when it initializes and whenever the value changes. |
| mirror | Write an app's in-app address into the fragment of that app's own console address, in place of the current step's, adding no step to back. |
| drop | Take the fragment off that app's console address, adding no step to back. |
| save as app | Write a draft in the Canvas as the person's own App: a new one, or over one of theirs at the same address, with the tools its manifest declares. |
| share | Widen a person's App's visibility from PERSONAL to USERS, GROUPS or ALL, or between them. |
| unshare | Return a person's App's visibility to PERSONAL. |
| copy | Duplicate an App a person can read into a new one the person owns. |
| set as first screen | Mark one App the person can open as the one that opens when they sign in. |
| take off the first screen | Take that mark off. |
| open | Draw the first-screen App as the screen a person lands on after signing in. |
| pin | Mark one App the person can open to stand on the rail until the person takes the mark off. |
| unpin | Take that mark off. |
| order | Change the place a pinned App has among the person's pins. |
| stand | Put an App as a row of the rail. |
| list | Draw the screen that holds every App the person can open, one page at a time. |
| guide | Draw the landing screen as a notice that nothing opens, with the list of Apps the person can open. |
| move | Make one of a person's reports into an App of theirs (QAP-C11) and carry what the report had onto it. |
| share the Data Endpoints | Share the Data Endpoints a moved report's datasets became, so that the people its app is shared with may call them (MSF-IR11). |
| delete | Remove the original of a moved report, because its owner asked (QAP-C15). |
| schedule | Save one `SCHEDULE` Conversation Trigger of a moved report's owner that refreshes the app (QAP-C16). |
| note | Add one sentence to a moved report's result line as left out, so the line reads converted (partly). |
| export | Write one of a person's own Apps to a file of its definition, handed to the person as the turn's download (QAP-C18). |
| import | Make a file of an app's or a report's definition into a new App of the person's, with Data Endpoints of theirs (QAP-C18). |

### Other terms

- **Host**: the console screen that frames an App and is the only thing the app can speak to, over the port it was handed (MCP Apps). It runs in the console's own page, outside the sandbox.
- **Attached server**: an MCP Server registered on quring (PID-I36), which conversations and Apps both meet (AGH-I29). An app names it by the name the server gives itself in MCP's `serverInfo` — the data surface's is `quvi-data` — and, when no server gives that name, by the name it was registered under.
- **Server that asks before its writes**: an attached server whose registration says it asks the person about every write it makes (the data surface is one, MSF-C8). MCP has no place where a server says this of itself.
- **Registered server**: an outside MCP Server registered on quring (PID-I36), offered to Apps under the name it is registered under, at the address it is registered at. It holds no credential; the scopes it declared at registration are Permissions (PID-I36).
- **Read-only declaration**: the tool's own `readOnlyHint` annotation, set to true by its server in the tool list.
- **Host context**: what the host hands an app about the screen it is drawn on and the person looking at it (MCP Apps `hostContext`).
- **In-app address**: the place an App shows, as a path of the app's own with its query and fragment. It starts with one `/` — never `//` or `/\` —, is at most 2048 characters long, and holds only ASCII letters and digits, `-._~!$&'()*+,;=:@/?#`, and `%` followed by two hex digits. A value of any other shape is not an in-app address.
- **Owner**: the one account a person's App was made under. An App the product ships or an organization uploaded has none, and `needs` decides who is shown it (QAP-C2).
- **First-screen app**: the one App a person has set as their first screen. A person has at most one, and it may be one that was shared to them.
- **Group** and **member**: as `quring_identity.md` defines them. An account is a member of a Group at the moment the app is read, never from a copy made when the Group was picked (PID-I28).
- **operator**: where a rule of sharing or of editing another person's app says so, a person holding the Universe Admin or System Admin built-in role, as `report.md` uses the word. It is neither the glossary's Operator nor the deployment's operator who runs the report migration (QAP-C12).
- **Built-in role**: a role quring defines itself, written in a manifest by its code — `SYSTEM_ADMIN`, `ACCESS_ADMIN`, `UNIVERSE_ADMIN`, `SL_EDITOR`, `SL_APPROVER`, `SL_MAINTAINER`, `AUDITOR`. A Custom Role is not one.

## 3. Invariants

#### QAP-I1 · An app reaches a tool only through its host, and only a tool its manifest declares
- **When**: an App sends its host a `tools/call`
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | hand on |
|---|---|---|---|
| 1 | the call has no tool name, **or** its arguments are not an object | yes | no |
| 2 | the app's manifest does not declare the tool under any server name | yes | no |
| 3 | the call is of `CallDataEndpoint` or `ReadDataEndpoint`, the manifest lists Data Endpoint ids, and the call names none of them (QAP-C19) | yes | no |
| 4 | otherwise | no | yes |

- **Also**: declaring `CallDataEndpoint` under a server declares `ReadDataEndpoint` under the same server (row 2): a read is a part of what that declaration already allows, so a manifest written before `ReadDataEndpoint` existed needs no change. A manifest may also declare `ReadDataEndpoint` alone, to call no write.
- **See**: QAP-C1 · QAP-C19 · QAP-I3
- **Why**: the sandbox already keeps an app from the network and the person's session, so the host is the app's only way out; checking the declaration there keeps an app to what it said it does, and a person or an administrator can read that list before the app ever runs.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/host/session.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-I2 · A call runs as the person who opened the app, with that person's own grant for that one server
- **Applies to**: every call an App's host hands quring
- **Rule**: quring calls the tool as the signed-in person who has the app open, never as the app or as anyone else. A server is called with the server grant that person gave that one server (PID-I5); a server that names quring as its authorization server is called instead with a new short-lived token quring mints for that call, from the person's account as it is at that moment, whose audience is that one server and which carries the person and, as `scope`, only the scopes that server declared and the person holds at that call (PID-I36) — none of quring's own claims about the person (PID-C1). A server registered to be called with the person's own key is called with the key that person gave for it. One registered to be called with a credential the deployment shares, or with none, is not an App's to call: quring sends it nothing for an App, not even to ask its name, and answers as for a server that is not registered. The token goes from quring to the server and never to the host or the app. A person whose account cannot be used now calls nothing, and a person with no grant for a server called with one calls nothing and gets the consent link to give one. A read of this deployment itself (QAP-C1) needs no token: quring answers it in place, and judges at each call whether that person may read it. What the person may do with the tool is the server's to decide at each call — quring passes the server's refusal to the app as it is and has no way to widen it; a server that does not accept quring's token refuses every call this way.
- **See**: QAP-I3 · PID-I5 · PID-I36
- **Why**: an app is code someone else wrote, running under a person's name; a token it could hold could be replayed elsewhere, and a token for one server is useless against another. An attached server reads the person at each call, and a registered server's token is minted per call, so a role taken away is gone from the next call, not from the next sign-in. A registered server is shared by the whole deployment, so a credential kept with it would let every app act as whoever it belonged to; each call carries the calling person's own grant, token or key.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/McpOAuthService.java`
- **Tests**: none
<!-- /generated -->

#### QAP-I3 · Who asks the person before a call runs
- **When**: quring receives a call an App's host handed it, with no answer from the person yet
- **Evaluation**: first matching row, top to bottom

| # | Condition | ask | run |
|---|---|---|---|
| 1 | the server is one that asks before its writes | no — a question the server asks is put to the person as the confirmation, once (QAP-A1) | at once |
| 2 | the tool carries a read-only declaration | no — a question the server asks is put to the person as the confirmation, once | at once |
| 3 | otherwise | yes, before anything is sent: the tool, its server and the arguments as they will be sent — no text the app wrote | only once approved (QAP-I4); a question the server then asks is put to the person as well |

- **Also**:
  - A read of this deployment itself (QAP-C1) is row 2: it only reads, and quring asks nothing for it.
  - A server is row 1 only when its registration says it asks before its writes; whatever else it says of itself, its tools are asked by rows 2 and 3.
  - The data surface reads a Data Endpoint with `ReadDataEndpoint`, which carries a read-only declaration and refuses an endpoint that writes (MSF-IR12), so a read is row 2 and is never asked. `CallDataEndpoint` carries none, because it also runs a saved write, so each of its calls is row 3.
- **See**: QAP-I4 · QAP-I5 · QAP-I7 · QAP-A1 · MSF-IR12
- **Why**: a tool that does not say it only reads may write, and an unmarked tool is treated as one that does: asking about a read costs a click, running an unasked write cannot be taken back. A click per call is too many where a screen reads many Data Endpoints each time it opens, and an approval cannot be kept for the next call (QAP-I4); so a read is made a call of a tool that can only read, and the question is left for the call that can write. The question shows what will actually be sent, not the app's description of it, because the app is the party the question protects against. quring cannot know that a server asks the person before each write, so it leaves a write to one only when the admin who registered it said so.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpToolSpec.java`
- **Tests**: none
<!-- /generated -->

#### QAP-I4 · An approval is for one call, once
- **When**: the person answers a question about an app's call
- **Rule**: an approval lets exactly the call it was asked about run — the same person, app, server at the same address, tool and arguments — once, within ten minutes, however many instances of quring it is sent to. Any other call, the same call again, or the same approval sent a second time is asked anew or refused; it is never run on an earlier approval. A rejection runs nothing; when the question was the server's own, the server is told the person declined.
- **See**: QAP-I3
- **Why**: a standing approval is a grant the app can spend however it likes; tying it to one call keeps each write the person's own decision (JIT, zero trust). An approval taken once per instance would run as many times as there are instances, so which approvals were taken is kept where every instance sees it. A name removed and registered again at another address is another server, which the person was not asked about.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/DbAppConfirmationUses.java` · `quvi-web/frontend/src/host/tools.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-I5 · The question is the console's, never the app's
- **Applies to**: every question QAP-I3 puts to the person
- **Rule**: the question appears in the console's own confirmation dialog, over the app's screen, with the app's name in its title and Approve and Reject as its choices. The app takes no part in it: it neither draws it nor sees the person's answer except as the call's result.
- **Also**:
  - A question quring puts itself (QAP-I3 row 3) carries the tool, its server and every argument, none cut or left out. A long value and the arguments past the eighth stand folded, saying how much there is, and open in place to the last character.
  - Those lines are drawn as text, never as links; a character that would not be seen or would turn the text around is written out, and a further line of a value is indented so that it does not pass for another argument.
- **Why**: an app that drew its own question could draw one that says something else than what runs. What was not shown would still run with the person's rights; folding keeps the question short to read and says that there is more.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/AppScreen.tsx`
- **Tests**: none
<!-- /generated -->

#### QAP-I6 · Every step of an app's call is recorded with the person and the app
- **Applies to**: each call an App's host hands quring, and each question about it
- **Rule**: record the call and its result, and the question, approval or rejection, as quring audit lines (AU-C11) whose actor is the person and which name the app that made the call.
- **See**: QAP-I2
- **Why**: "who allowed it" and "what did it" are different answers when an app acts under a person's name; a line with only one of them cannot tell a person's own act from an app's.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/QuringAuditLog.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java`
- **Tests**: none
<!-- /generated -->

#### QAP-I7 · Which of a server's form questions quring asks, and what Approve sends
- **When**: a server answers a call that goes through quring — an app's call, or a call the conversation's own agent makes — with a form question to the person
- **Evaluation**: first matching row, top to bottom

| # | Condition | ask | run |
|---|---|---|---|
| 1 | the form requires a field other than `choice` **and** it is an app's call | no | no — the call ends saying quring cannot put this question to the person; nothing was written |
| 1a | the form requires a field other than `choice` **and** every field but `choice` is one string, number or boolean **and** `choice` is absent or reads as row 3 or row 4 | yes, with every field but `choice` on the card, prefilled with its default | once approved with filled fields that fit the form, with them as filled and `choice` set as row 3 or row 4 sets it |
| 1b | the form requires a field other than `choice` | no | no — as row 1 |
| 2 | the form has no `choice` | yes | once approved, with every other field at its default |
| 3 | `choice` offers `approve` among its values | yes | once approved, with `choice` set to `approve` and every other field at its default |
| 4 | `choice` offers exactly two values **and** its default is one of them | yes | once approved, with `choice` set to the value that is not the default and every other field at its default |
| 5 | otherwise | no | no — as row 1 |

- **Also**:
  - The question is the server's message, put as Approve and Reject: in the console's dialog for an app's call (QAP-I5), on the conversation's confirmation card for the conversation's own call.
  - A server that also sends its question as data (`_meta["com.daquv.quring/card"]`) is drawn from that on the conversation's card, by UX-I28; when the data is not of the known shape, the whole message is drawn instead, never half a table. quring names the asking server above either, from its registration. quring tells the server the person's screen language with the call (MSF-C8).
  - Row 5 holds a `choice` of three or more values, one with no default, and one whose default is not among its values: Approve alone cannot tell which action the person chose.
  - A field the server gave no default is left out, never made up; whether the call needs it is the server's to say.
  - Row 1a's filled values fit the form when every required field is filled and each value is of its field's type, one of its `enum` or `oneOf` values when it has them, and inside its `pattern` and bounds; an approval whose values do not fit is refused and the card waits. A string field with choices is drawn as a pick of them by their titles. The values reach the waiting call in memory, only on the instance that raised the card, as the card's secret fields do; they are in no entry and no record.
  - A field with at most six choices is drawn with every choice laid out, its name and its description both in sight; one with more, and every field of a form that names a picker (below), is drawn as a list. The description is the choice's own, or what follows the first ` — ` of its title.
  - When that field is required and is the form's only one with choices, on a card that asks for no secret, **pressing a choice is the approval**: it goes with the other fields as filled, and there is no separate Approve. A press while another field is unfilled or does not fit sends nothing and names that field. A press in the first half second after the choices appear is dropped. In every other form the person picks, then approves.
  - A choice the server marks as hard to undo (`x-quring-danger`) wears the danger colour before it is pressed. A choice the server set as the field's default stands out, and is never pressed for the person. quring marks and recommends none of its own.
  - A string field may name a picker of the desktop app's (`x-quring-picker`; `remote-server` is the only one). The conversation's card then offers it at that field inside an app that has it, and draws the field as any other elsewhere; what the picker added to the conversation answers the card (RD-C9). A name quring does not know is not drawn.
  - A question may name a page of the server's own (`_meta.ui.resourceUri`, a `ui://` address): the conversation's card shows it with the server's words and the choices, which stay quring's own, outside the page (ADR m4cr7v). It is given and held as a previewed page is (TSC-I3, TSC-I4). When it cannot be read, is not HTML or is over 1 MB, the question is asked without it. A server whose page says what its message says may give a shorter text for the time the page is drawn (`_meta["com.daquv.quring/message-with-view"]`): the card then shows that text in the message's place, under the server's name, and shows the whole message whenever the page is not drawn and once the card no longer waits (ADR p6wd3k). An app's call is asked in words alone.
  - A card with a page can be widened to the whole window and back, with the choices on it all along, and Esc narrows it.
  - An http(s) address in a card's words is a link. `[label](https://…)` is a link by its label, with the host always beside it. quring opens or reads none by itself.
  - Reject runs nothing and tells the server the person declined, whatever row asked.
- **See**: QAP-I3 · QAP-I4 · QAP-I5 · MSF-C8 · TSC-I3 · TSC-I4
- **Why**: the person sees the server's words and two buttons, so a form can be answered only when Approve picks exactly one value — unless the form asks the person to fill something, which the conversation's card then draws from the server's schema for any server, so a server's question needs no card of quring's own (ADR fzkken). Reading the values by meaning (`merge`, `apply`, `create`) would tie quring to one server's words; a server sets its refusal as the default — the value an unchanged form sends — so the other value is the action, and a server that defaulted to its action instead would get its refusal: a wrong reading writes nothing rather than something the person did not see. A choice that is the whole answer needs one press: a list and an Approve after it are three for the same decision; and since nothing follows the press, what is hard to undo has to be seen before it. The fields the person is not shown are sent as the server filled them, which is what a person who accepts the form unchanged sends; the server's message shows what they hold (MSF-C8).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/ConfirmForm.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/DbConfirmationBroker.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/InMemoryConfirmationBroker.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java` · `quvi-web/frontend/src/session/ConfirmForm.tsx` · `quvi-web/frontend/src/session/SessionScreen.tsx`
- **Tests**: none
<!-- /generated -->

#### QAP-I8 · The admin App keeps what is easier seen than asked; the rest is asked in a conversation
- **Applies to**: each operation of a web_quvi admin screen that the admin App ports
- **Evaluation**: first matching row, top to bottom

| # | Condition | port |
|---|---|---|
| 1 | it runs long, works on many items at once, or measures by running something for real — a search scored, a source DB read, a dry run of a recurring job | no — the person asks for it in a conversation and the agent does it with the MCP tools that already do it |
| 2 | it reads or draws what the screen shows, or is a small change in place to the one item being looked at | yes |
| 3 | otherwise | as web_quvi had it, until a person who decides the product's surfaces rules on that operation |

- **Also**: operations rows 1 and 2 leave open, as ruled:
  - Partial merge in the Pull Request window, with the Eval Case cascade preview of the chosen entries: on the app. The choice is made on the diff being looked at and goes in as one merge.
  - Merge validation in the Pull Request window: no — asked in a conversation. The merge card shows the validation issues the Branch brings beside the conflicts and the Eval Case impact (SV-I28).
  - Choosing main's or the Branch's value for each conflicting field of a rebase: no — asked in a conversation, as row 1. The app still runs a rebase that meets no conflict and shows a rebase's conflicts read-only.
  - Saving a Semantic Column whose edit changed several parts: on the app, sending only the changed parts, each as its own call that is asked on its own (QAP-I3) — up to four questions for one save. One approval for all of them would be the standing grant QAP-I4 refuses.
- **Also**: by the product owner's ruling (#10965), the list-and-form screens Inbox, Column Label, Code Mapping, Inquiry Purpose, Query Guard's Guard Rule editing and Starter Questions are not on the admin App — the person asks in a conversation and the agent does it with the same tools. A link from a remaining screen to one of them is text, not a link.
- **See**: UX-I20 · QAP-I3 · QAP-I4
- **Why**: the heart of each capability is what the agent does through MCP; a screen earns its place only where looking at or visualizing something beats asking for it. Long, many-item and measured work is what an agent does well and reports back in the conversation, and a second door for it on a screen would be a copy the person has to keep in step with the tools.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/admin/manifest.json` · `apps/admin/registry.js`
- **Tests**: none
<!-- /generated -->

#### QAP-I9 · The host saves an app's file only once the person approves it, in a type it knows, under a name the host makes safe
- **When**: an App sends its host a `ui/download-file` (MCP Apps)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | ask | record | save |
|---|---|---|---|---|---|
| 1 | the request does not hold exactly one file given inline — as text, as base64 for a type that is binary, or as either for STL, STEP and OBJ; a link for the host to fetch falls here | yes | no | no | no |
| 2 | the file's type is not JSON, CSV, plain text, HTML, PDF, a PowerPoint presentation, an Excel workbook, a Word document, PNG, JPEG, STL, STEP, 3MF or OBJ — SVG, scripts, archives, executables and the Office types that hold macros fall here | yes | no | no | no |
| 3 | the file is over 20 MB | yes | no | no | no |
| 4 | the file's bytes are not the type it is given as (the list below) | yes | no | no | no |
| 5 | the person is still being asked about another file of the same app | yes | no | no | no |
| 6 | otherwise | no | yes — the app's name in the title, the file's name as it will be saved and its size | once approved | once approved and recorded |

- **Also**:
  - What row 4 asks of the bytes. JSON, CSV, plain text and HTML are not checked.
    - PDF, PNG and JPEG: they begin with that type's signature.
    - A PowerPoint presentation: they begin as a ZIP package.
    - An Excel workbook, a Word document, a 3MF model: they are one whole ZIP package, with nothing before or after it, that lists its content types, holds the part its type is about (the workbook, the document, the model) and holds no VBA project and no macro sheet.
    - STL: the binary form, whose length is what its number of triangles makes it, or the text form from `solid` to `endsolid`. STEP: text that opens with `ISO-10303-21;`. OBJ: text with at least one vertex. None of the three begins as a program or a script does, and text holds no control character.
  - A type is known by its registered name: `model/stl`, `model/step`, `model/3mf`, `model/obj`, `application/pdf`, `image/png`, `image/jpeg` and the Office types' own. Other names in wide use are read as the registered one, and the file is checked and recorded as that: `image/jpg`, `application/sla`, `application/vnd.ms-pki.stl`, `application/step`, `application/vnd.ms-package.3dmanufacturing-3dmodel+xml`. A name that says no type (`application/octet-stream`) is row 2.
  - The size is the file's bytes: UTF-8 for text, the decoded bytes for base64.
  - The name is the last segment of the address the app gave, with control and invisible formatting characters, path separators and the other characters a file system refuses taken out, no leading dot, no device name (`CON`, `NUL` …), at most 120 characters, and ending in the type's extension (`.json`, `.csv`, `.txt`, `.html`, `.pdf`, `.pptx`, `.xlsx`, `.docx`, `.png`, `.jpg` or `.jpeg`, `.stl`, `.step` or `.stp`, `.3mf`, `.obj`), added when the name does not already end in it; of two extensions the app's own is kept, and the first is the one added. The type decides, never the name: text named `box.stl` is saved as `box.stl.txt`. A name with nothing left is `download`.
  - The line names the person as actor, the app, the type and the size, never the file's name or content (AU-C11). A line that cannot be recorded saves nothing, and the console tells the person.
  - Any App may ask, one the product ships and one an organization uploaded alike, and each file is asked about, the product's own apps' included.
  - The app hears only that the file was saved, declined or refused.
  - A file the console makes of the page itself (QAP-C44) is held to the same rows and asked about the same way.
- **See**: QAP-I5 · QAP-I6 · DEP-D19 · AU-C11
- **Why**: the sandbox keeps an app from saving anything itself (DEP-D19); widening it would let any app's code put any file on the person's disk with nobody asked, so the host saves on the app's behalf and the sandbox stays as narrow as it is. Nothing of the person's press inside the frame crosses the port, so the host cannot tell it from the app's own code: the console's own dialog is the person's act, and it names the file as it will land (QAP-I5). A report could always hand its viewer the PowerPoint and the single-file HTML it made (CR-C31, CR-C35), and a report turned into an app must not lose that. Both are made by the product's own tool, never by the app's code: the HTML is the sealed single file (CR-C35: no outside request, a frame that cannot navigate), the presentation a ZIP package of slides. An app also makes what a person came to it for — a part to print, a workbook, a picture — so the types that a program opens and nothing runs are saved too (ADR hx3v9t). SVG, scripts, archives, executables and documents with macros stay refused: opened from the disk they run, or hide what does. The bytes are checked because the type is the app's word, and a program under a model's name must not reach the disk; the check tells a type from another, not a good file from a bad one, and the person's approval, shown with the name and its extension, is what stands between the rest and the disk. The size cap bounds what the console holds in the page while it asks. A file saved is data leaving quring for the person's machine, so it is recorded as the person's act through the app, as the app's calls are (QAP-I6); its name is the app's words, so the line leaves it out. Keeping this to the product's apps would leave an uploaded app's export no way out but copying text, while the dialog, the types and the name already hold for any app.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolsController.java` · `quvi-web/frontend/src/AppScreen.tsx` · `quvi-web/frontend/src/host/download.ts` · `quvi-web/frontend/src/host/session.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-I16 · The host opens an app's link in a new tab only once the person approves the address, and only a plain web address
- **When**: an App sends its host a `ui/open-link` (MCP Apps) — what its frame cannot do itself, because it is sandboxed without `allow-popups`
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | ask | open |
|---|---|---|---|---|
| 1 | the request holds no address, or one that is not an absolute address, or one over 2048 characters | yes | no | no |
| 2 | the address is not `https:` or `http:` — `javascript:`, `data:`, `blob:` and `file:` among them | yes | no | no |
| 3 | the address carries a user name or a password | yes | no | no |
| 4 | the person is still being asked about another link of the same app | yes | no | no |
| 5 | otherwise | no | yes — the app's name in the title and the address whole, as the browser will open it | once approved, in a new tab that is given neither the console's window nor its address |

- **Also**:
  - Any App may ask, one the product ships and one an organization uploaded alike, and each link is asked about.
  - The words around the address are the console's; the app writes none of them (QAP-I5).
  - The app hears only that the link was opened, declined or refused. The save of a file is recorded (QAP-I9); an opened link is not, because nothing of the app's or the person's crosses to the server.
  - An app saved from a Canvas draft hands an `<a target="_blank">` click and a `window.open` call to the host this way; a link without `target="_blank"` stays the frame's own navigation.
- **See**: QAP-I5 · QAP-I9 · DEP-D19
- **Why**: the sandbox keeps a frame from opening a tab, so a click on such a link did nothing and the link looked broken. Widening it with `allow-popups` would let any app's code open any address with nobody asked, and an address can carry what the app read (a query string is a way out that `connect-src 'none'` does not cover). Routing it through the host keeps the console's own dialog in front of the tab, showing the address whole. Nothing of the person's press inside the frame crosses the port, so the host cannot tell it from the app's own code, and asks every time.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/_kit/draft-host.js` · `quvi-web/frontend/src/AppScreen.tsx` · `quvi-web/frontend/src/host/link.ts` · `quvi-web/frontend/src/host/session.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-I17 · A draft asks its host as an app does, for reads that need no question and files the person keeps in the conversation
- **When**: the page of a draft open in the Canvas asks its host for something
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | ask | run | save |
|---|---|---|---|---|---|
| 1 | it is a tool call **and** any of these holds: the conversation does not offer the tool to its model, a Group or the conversation turned it off or has it asked about first, its server does not declare that it only reads, or its server does not declare that it stays inside (MCP `openWorldHint` false) — a read of this deployment itself (QAP-C1) does both, and is judged for the person at the call, whether or not the conversation offers it | yes | no | no | no |
| 2 | it is a tool call | no | no — a question the server asks is declined, and the call ends refused | at once, as the person who made the conversation | no |
| 3 | it is a file **and** any of these holds: it is not exactly one file given inline, its type is not PNG, JPEG, WebP, JSON, CSV, plain text or Markdown, a picture's bytes are not that picture, it is over an attachment's limit (CW-I21), or the person is still being asked about another file of the page | yes | no | no | no |
| 4 | it is a file | no | yes — the page's name, the file's name as it will be saved and its size; when the conversation holds an attachment of that name, whether to overwrite it or to save under a new name | no | once approved, as an attachment of the conversation |
| 5 | otherwise | yes | no | no | no |

- **Also**:
  - A link to open is row 5.
  - Only the person who made the conversation has the page (CW-I26), so nobody else's rights are ever used.
  - What a tool shows only to a screen — a structured part that says other than its text — is left out of the answer to the page.
  - The file's name is made safe as QAP-I9 makes it. It never overwrites unless the person picked that, and an overwritten file is the same file wherever earlier messages attached it. The saved file stands in the composer and goes to the agent with the next message, like any attachment.
  - The hidden copy `LookAtCanvas` draws reads the same way and saves nothing.
  - The page asks in the same words before and after it is saved. As an App its calls are judged by its manifest and QAP-I3, and its files by QAP-I9, whose types do not include WebP and Markdown.
  - The frame's sandbox and policy are those of CW-I26; nothing here widens them.
  - A file the console makes of the draft (QAP-C44) is not the page's request: it goes to the person's computer from the Canvas's download, not into the conversation.
- **See**: QAP-I2 · QAP-I3 · QAP-I5 · QAP-I9 · QAP-I16 · CW-I21 · CW-I26 · DM-O15
- **Why**: without a way out, what a person drew or edited in the Canvas was lost with it, and without a way in, a draft showed only rows copied when it was written. Nobody has approved the tools a draft calls — that is what saving does (QAP-I15) — so a draft gets only what needs no approval. A read can still carry data away in its arguments: a tool that fetches a web page is a read, so a tool must also say that it stays inside, and one that says nothing is taken to reach outside, as MCP takes it. An opened address could carry data the same way, so a draft opens none. What the page holds comes back to the model through a saved file or a look, so the page is given nothing the model would not have read itself.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/_kit/draft-host.js` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-web/frontend/src/host/download.ts` · `quvi-web/frontend/src/host/session.ts` · `quvi-web/frontend/src/session/canvas/CanvasFileDialog.tsx` · `quvi-web/frontend/src/session/canvas/canvas-iframe.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-I10 · A person's App has an owner and is read by the width its owner opened
- **Applies to**: an App a person made through the Orchestrator
- **Rule**: its owning unit is its owner, one account, and nothing wider: no Universe stands in it, and saving an app asks nothing of the account but that it is usable. On top is one visibility axis: PERSONAL, USERS, GROUPS, ALL. Renaming, saving, deleting and placing it in a folder of one's own stay with the owner; an operator edits in the owner's seat, as for a report (CR-I25), decide: over any app of the deployment / only a System Admin over another person's app. Where a person picks PERSONAL, the screen says that operators can still see and change the App. When an account is deleted, its PERSONAL apps and its first screen go with it, and an app shared to USERS, GROUPS or ALL stays with no owner, because recipients use it; the id leaves every USERS list that designates it, and an ownerless app whose list becomes empty is deleted, since nobody can read it. When a Group is deleted, it leaves every GROUPS list that picked it; an app whose list becomes empty returns to PERSONAL, and an ownerless one is deleted. What the app calls it still calls as the person who has it open (QAP-I2), so a recipient sees through the app only what the recipient's own rights give: which data a call reads, and whether a recipient who has no place on the data side reads any, is the server's to decide at that call from the person calling — quring names no scope for it, and a refusal reaches the app as it is.
- **See**: QAP-C2 · QAP-I2 · QAP-I11 · CR-I25
- **Why**: quring has no Universe — a Universe is the data side's unit and one registered server's business — so an app belongs to the person who made it and is shared to people, Groups or the whole deployment, which quring knows. An app owned under a Universe would make quring depend on a concept of one server, would refuse a save to an account that stands in none, and would tie a shared screen to the data it happens to read. An app has no sharing of its own that widens a person's rights: it is code under the opener's name (QAP-I2), so sharing it shares the screen, never what the owner may read.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppAccess.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppSharing.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/QuringApp.java`
- **Tests**: none
<!-- /generated -->

#### QAP-I11 · Sharing widens reading only; copy to edit
- **When**: a person asks to share an App a person owns, or to change how widely it is shared
- **Evaluation**: first matching row, top to bottom

| # | Condition | share | unshare |
|---|---|---|---|
| 1 | the request narrows the app to PERSONAL, or to USERS or GROUPS with an empty list | no | yes, by the owner or an operator |
| 2 | the request is USERS, the caller is the owner **and** every recipient is a usable account | yes, the list replaced whole | no |
| 3 | the request is GROUPS, the caller is the owner **and** the caller is an operator **or** a member of every picked Group | yes, the list replaced whole | no |
| 4 | the request is ALL, the caller is an operator **and** can edit the app (QAP-I10) | yes, in place — no copy, the owner stays | no |
| 5 | otherwise | no — the request is rejected | no |

- **Also**:
  - A non-owner without an operator role who can read the app may open it, set it as their first screen (QAP-C5) and copy it; they cannot change it. To an account that was not designated — not on a USERS list and in none of the picked Groups — a USERS or GROUPS app does not exist.
  - Membership of the picked Groups is asked of the owner when the list is saved, not afterwards: a later change of the owner's own membership leaves the list as it is, and the people who read the app are judged by the Groups' members at each read (PID-I28).
  - An operator who shares another person's PERSONAL app to ALL is asked to confirm first, the owner account named, as for a report (CR-I26).
  - An operator picks any Group, but a Universe Admin reads only some Groups (PID-I27 row 5); decide: the picker offers a Universe Admin every Group by name / only the Groups PID-I27 lets them read.
  - A copy is born PERSONAL, owned by whoever copied it, and carries neither the first screen nor the sharing of the original.
  - An app picked from the market is copied the same way by the person who picked it, from the revision their pick carries; the pick and the market's item stay as they are. To anyone who did not pick it, it does not exist here (MKT-I2).
- **See**: QAP-I10 · QAP-I12 · MKT-I2 · PID-I27 · PID-I28 · CR-I7 · CR-I26 · CR-I27 · CR-A2
- **Why**: the rules a report carried (CR-I7, CR-I26, CR-I27, CR-A2), because the reasons did not change: a shared screen edited by many blurs whose conversation made it, and a list in front of the whole deployment that anyone could push to becomes the sum of personal notes. A Group list is the owner's way to reach the colleagues they work with, so an owner picks only Groups they belong to; one who may open the app to everyone has no reason to be held to that. A person who is in several picked Groups reads the app once: reading is by any one Group having them, so adding a Group never takes the app from anyone.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppAccess.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppSharing.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppsController.java`
- **Tests**: none
<!-- /generated -->

#### QAP-I12 · Sharing an app opens the Data Endpoints it embeds to the same people
- **When**: an App that a person owns is shared, narrowed or unshared
- **If all**:
  - the app's manifest declares `CallDataEndpoint` on the data surface
  - the app embeds Data Endpoints that its owner owns — those its manifest lists (QAP-C19), and the ones kept as tools (MSF-IR9) it declares on the data surface
- **Then**: the owner's embedded Data Endpoints that the app calls are shared in the same act, with the confirmation naming them, at the width the data surface has for them (MSF-IR11): for USERS to the same list, for ALL to the endpoint's widest width, for GROUPS decide: to the accounts that are members of the picked Groups at that moment, without following later changes of membership / not shared, since the data surface knows no Group. Narrowing or unsharing narrows them too, unless another app of the owner that is still shared embeds them. A Data Endpoint the data surface refuses to share — to an account that stands in no place there for the endpoint — is named in the answer; the app stays shared and that recipient's calls get the data surface's refusal. A recipient calls them as themselves (MSF-IR2). A write the owner's endpoint holds is run by a recipient on their own call, never approved by them (MSF-IR10).
- **Otherwise**: the app is shared as in QAP-I11 and nothing about Data Endpoints changes.
- **Also**:
  - Decided case — an app made by moving a report (QAP-C12): which Data Endpoints it reads is not guessed from its bundle; the conversion made them and wrote the map of dataset to Data Endpoint into the bundle's `report-datasets.js`, and that map is the list the app reads. When the moved report is shared, the move shares exactly those Data Endpoints at the width the report had (QAP-C13); a write the report's document embeds is never shared. This decides the move only: how a later change to such an app's sharing by hand reaches its endpoints stays with the questions above and in Open questions.
  - decide: an operator who shares another person's app to ALL in place (QAP-I11 row 4) cannot share that person's Data Endpoints, because only an endpoint's owner shares it (MSF-IR11 row 1), so recipients would open an app whose data calls fail. The answer is open (Open questions).
- **See**: QAP-I11 · QAP-C13 · QAP-C19 · MSF-IR2 · MSF-IR10 · MSF-IR11 · CR-I28
- **Why**: an app without the endpoints it reads shows a recipient an empty screen; the endpoints are the owner's saved queries and were reachable by the owner's own document only because the document was the owner's (CR-C41 row 3). Sharing the app is the owner's decision to let those people see what it shows, so it carries what it needs, and no wider than the app.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportMoves.java`
- **Tests**: none
<!-- /generated -->

#### QAP-I13 · The Canvas holds three kinds of thing, and only one of them is an App
- **Applies to**: whatever appears in the Canvas of a conversation's Chat Workspace
- **Rule**: three kinds of thing come onto the Canvas, and the line between them is whether a person keeps it.
  - **An App's screen** — bundle and manifest. Until a person saves it, it is a draft: it has no owner, is not listed among the apps, cannot be shared or set as a first screen, and nothing outside its conversation opens it. Saving makes it an App with an owner (QAP-I10); from then on it opens from the list of apps outside any conversation.
  - **A screen a data tool attaches to its result** (a `ui://` resource of MCP Apps, a data browser for one). It is the tool's screen for that result and is never saved: it has no owner or sharing, cannot be set as a first screen, is never listed among the apps, and stands where the tool's result is: under the tool call in the conversation, or inside the SQL editor tab that asked for it (CW-I2). A Tool Screen, which an admin attaches to a tool, is the same kind of thing: it stands under the tool call and is not an App (TSC-I1).
  - **A file** — a document, a video. It stays under `outputs/` in the turn's sandbox and reaches the person as the download chip under the answer (CCH-I41). It is not an App and has no draft.
- **See**: QAP-I10 · QAP-I14 · CW-I2 · CCH-I41 · TSC-I1
- **Why**: only something a person means to come back to needs an owner, a width of sharing and a place in the list; a result a tool draws for one answer, or a file a turn made, already has its own door. Saying so keeps the data browser from being read as an app that could be shared or set as a first screen, and keeps a draft from being read as one that others can already open.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-I14 · A draft is saved to become an App; a shared one is read, and copied to change
- **Applies to**: a draft in the Canvas, the App it becomes, and any place an app keeps data it writes
- **Rule**: a draft becomes an App only when a person saves it, and what is not saved is gone with the conversation's Canvas. An App shared to another person is read as it is; whoever wants to change it copies it (QAP-I11). If an App is ever given a place to keep the data it writes, only a saved App is given one — a draft is not. How much such a place may hold is not set here (Open questions). Sharing never leaves the deployment; no App is published to the open web.
- **See**: QAP-I11 · QAP-I13 · CR-A2
- **Why**: a draft is one person's work in progress, and a place that outlives it would keep data nobody owns or can find again; the owner of a saved app is the one who answers for what it keeps. Reading shared and copying to change is the rule a report already kept (CR-A2), and it is the same as the vendor product the Canvas follows. Open-web publishing is left out because the deployment is an organization's own network, where what a person may see is decided by who they are and by the data side's own rules, not by a link.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-I15 · A draft is saved as an App only when the checks pass and the person has said so
- **When**: a draft in the Canvas is to be saved as the person's App — the Orchestrator is asked to, or the person uses the Canvas's own save control
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | ask | save as app |
|---|---|---|---|---|
| 1 | a file of the draft is not text, or the bundle is over the size or file-count limit of any bundle | yes, naming the file or the limit | no | no |
| 2 | the draft loads a script, stylesheet, image, font or data from an outside address | yes, naming the references — nothing outside is reachable from an app (CR-I16), and here the save says so instead of drawing empty | no | no |
| 3 | the tools declared are not exactly the tools the draft's code calls by a literal name | yes, naming the difference | no | no |
| 4 | the address is held by an app the person does not own, a market app or someone's pick (compared without case) | yes, without saying who holds it | no | no |
| 5 | the range asked is wider than the person may open (QAP-I11) | yes | no | no |
| 6 | the Orchestrator saves | no | yes, on the conversation's confirmation card: the address, the icon (QAP-C22), whether it replaces the person's own app at that address, the range and its readers, the tools the app may call, and the Data Endpoints its manifest lists (QAP-C19), before and after | once approved |
| 7 | otherwise | no | no — the person uses the Canvas's save control; the name, address and range the person gives there are the person's own decision | at once |

- **Also**:
  - A save at an address the person already owns changes that app and keeps its range unless a range is named; it never makes a second app.
  - A new app is PERSONAL unless a range is named. The save and the widening are separate acts: when the app is saved but the range cannot be opened (QAP-I11), the answer says the app was saved and why the range was not.
  - The tools a manifest declares are the doors the app opens under the person's name (QAP-I2); that is why row 6 asks even for a PERSONAL app, and why a declared tool the draft never calls is refused.
  - The Orchestrator saves only when the person asks it to; a draft is never saved on the Orchestrator's own initiative (QAP-I14).
  - The checks of rows 1 to 5 run before the person is asked, so a card is never put up for a save that would be refused.
  - A save over the person's own app that names no tools — the Canvas's save control never does — keeps the app's declared tools that the draft's files still name, and its Data Endpoints. It opens no door the app did not have.
  - An app made from a report calls its tools by a name its compatibility layer computes, which row 3 cannot see. When it has a dataset to read and the save would not declare the read, the save is refused as in row 3, saying where to save it instead.
  - When the manifest to be saved lists Data Endpoints (QAP-C19) and declares a tool that runs one by its id, a draft whose files name the id of one not on the list is refused as in row 3, naming the ids. The Orchestrator may name the whole new list with the save; the Canvas's save control names none.
  - The saved entry file is the app's `index.html`.
  - A draft is made runnable when it is saved, because the Canvas ran it with inline script and answered its host for it, and an app does neither (DEP-D19): each inline `<script>` and event-handler attribute becomes a file of the bundle, in the same order, and `_kit/draft-host.js` stands at the head of `index.html` — it hands the host the port, answers initialize and tells the host the page's height, so the frame takes the page's height and the app leaves `waiting`. Chart.js, the chart kit's words and the chart kit, which the Canvas put in the draft (CR-I31), stand right behind it as files of `_kit/`, unless the page already loads the kit. A page that already loads a file of its own that hands the host a port — an app made from a report, whose compatibility layer does (QAP-C14) — gets no second one, and one an earlier save added is taken out: the host takes one port per document. What cannot be moved (a `javascript:` address, markup a script builds with a handler in it) is refused with the reason, with the checks of rows 1 to 5, before the person is asked. Saving a draft opened from a saved app adds nothing twice.
- **See**: QAP-C1 · QAP-C6 · QAP-I1 · QAP-I10 · QAP-I11 · QAP-I13 · QAP-I14 · CR-I16
- **Why**: a draft has no owner and reaches nothing; saving is what gives it an owner, a place in the list and doors under the person's name, so it is the person's decision, and the checks that can be made at save time are made there: an app that would draw empty or have its calls refused is told so while the Orchestrator can still fix it, not discovered in the list. The Canvas's save control is the person's own press and needs no second question; the Orchestrator acts for the person and needs the card. Two doors, one rule set, so a save means the same from either.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppSaves.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/DraftScan.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/canvas/SaveAsAppTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java` · `quvi-web/frontend/src/session/canvas/SaveAsAppDialog.tsx`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### QAP-C1 · A manifest declares the tools an app calls
- **Applies to**: the optional `tools` of an App's manifest
- **Rule**: `tools` maps a server's name — the name an attached server gives itself, or else the name it is registered under — to the names of the tools the app calls on it. A tool name stands once across all servers, at most 200 names in all. A manifest whose `tools` is not of this shape is refused whole: an app published through quring's API is answered 400, an app imported from a directory is skipped with its reason, and an App the product ships stops the console from starting. No `tools` means the app calls nothing. A server whose own name is not of a key's form (letters, digits, `_`, `.`, `-`, at most 128) is named in a manifest by the name it is registered under, which always is. A server name that no server gives itself and no registration carries is kept; a call to it is answered as not found, saying so, and so is a call to a server since removed and to one only a PC reaches (PID-I36) or one an App may not call (QAP-I2), or one closed to the apps of the person (PID-I43). When two servers give themselves the same name, the first by registered name is the one called. One name is no server: `this_deployment` is this deployment itself, and under it an app calls only the reads quring opens to apps — `ReadUsage` (AGH-I45) — never a server that gives itself that name, and never a tool that writes. Any app may name any registered server.
- **See**: QAP-I1 · QAP-C19 · AGH-I29 · PID-I36 · PID-I43
- **Why**: the host must know, from the name alone, which server a call is for — the MCP Apps call carries a tool name and no server. A server's own name, not the one an admin registered it under, lets an app the product ships run on every deployment that registers that server, whatever the deployment calls it. Keeping a name the deployment does not offer lets one app run on deployments that attach or register different servers. quring's own reads have a name of their own because a deployment registered with itself as a server would ask every person to consent to the place they are already signed in to, and would show the conversation each of its tools twice. A registration is not tied to apps because what guards a call is not which app makes it: every call runs as the person (QAP-I2), and every write is asked (QAP-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppManifest.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/DeploymentReads.java` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppManifest.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C2 · A manifest's `needs` decides who is shown an app
- **When**: quring decides whether to show an App to a signed-in person
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | the manifest has no `needs`, **or** it is null | yes, to everyone |
| 2 | `needs` is an object whose one key `anyRole` lists one or more built-in roles, each written exactly as its code | yes to a person who holds at least one listed role at that moment; no to anyone else |
| 3 | otherwise | no, to anyone — another shape, another key beside `anyRole`, an empty list and a name that is not a built-in role's code as written all fall here; an app published through quring's API with a `needs` that is not an object is answered 400, and an App the product ships with such a `needs` stops the console from starting |

- **Also**: a person who goes to the address of an app not shown to them gets the console with a line saying the app cannot be opened in the screen's place — the same line whether the app exists or not, as for a shell screen they may not open. A person's roles are read anew for each decision, so a role taken away hides the app from the next list. Roles are not ranked: a listed role admits only the people who hold that role.
- **See**: QAP-I2 · SQ-I44
- **Why**: web_quvi opened each operator screen to a set of roles, and an app moved from it is for the same people. Showing is not the security boundary: a bundle is served to anyone who has its address, and every call the app makes is authorised by the server behind the tool, as the person (QAP-I2) — hiding only spares a person a screen whose every call would be refused. A condition quring does not understand may come from a later release that narrowed it, so it is read as nobody rather than everybody; an app the product ships is the product's own text, so a mistake in it stops the start instead of hiding the app from all.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppNeeds.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppStore.java` · `quvi-web/frontend/src/App.tsx` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppNeeds.java` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppRegistryController.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C3 · What the host tells an app about the person
- **When**: the host answers an app's initialize, and whenever one of the values below changes
- **Evaluation**: first matching row, top to bottom

| # | Condition | tell |
|---|---|---|
| 1 | the app is an App the product ships **and** the console has read the person's built-in roles | the screen's theme, language, time zone, density and width, and the built-in roles the person held when the console read them |
| 2 | otherwise | the screen's theme, language, time zone, density and width — no roles, and nothing that says whether the person holds any |

- **Also**: an app uses the roles only to choose what it shows — menu rows, screens, buttons. Every call it makes is still authorised by the server behind the tool, as the person at that moment (QAP-I2): a row shown by mistake leads to a refusal, and a row hidden by mistake hides nothing the server would allow. An App the product ships is drawn only once the console has tried to read the roles, so its first drawing is already the person's. The roles are those read when the console loaded; a role given or taken away since changes what the server allows at once and what the app shows on the next load. The console's language is also in the frame's address as `lang`, for an app whose scripts need it before the host answers initialize (QAP-C14).
- **See**: QAP-I2 · QAP-C2 · QAP-C14
- **Why**: web_quvi's admin screens showed each menu row, screen and button only to the roles that could use it, and the admin App ports those screens, so it needs the roles. Identity is quring's, so the host tells them from what the console already read, not through a tool of the data surface. Least exposure: an app an organization uploaded is code someone else wrote, has no product screen to gate, and who holds an administrator's role is worth knowing to it, so it is not told.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/admin/core/roles.js` · `quvi-web/frontend/src/App.tsx` · `quvi-web/frontend/src/AppScreen.tsx` · `quvi-web/frontend/src/apps.ts` · `quvi-web/frontend/src/host/session.ts` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppRegistryController.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C4 · An app's in-app address rides in the fragment of its console address
- **When**: an App tells its host the in-app address it now shows (`quvi/notifications/address-changed`) — on every move it makes: a link, a redirect, back or forward
- **Evaluation**: first matching row, top to bottom

| # | Condition | mirror | drop |
|---|---|---|---|
| 1 | the console no longer shows that app's screen | no | no |
| 2 | the value told is an in-app address | yes — the console address becomes `/app/<id>#<in-app address>` | no |
| 3 | otherwise | no | yes |

- **Also**:
  - When the host answers an app's initialize, it tells the in-app address the console address's fragment holds as `address` in the host context, and leaves `address` out when the fragment holds none. The app opens that screen; an address it does not know, or whose screen it does not open for the person, opens its first screen and is told back as the first screen's address.
  - Any App may tell its address and is told it — the product's and an organization's alike.
  - The host never navigates to an in-app address and puts it nowhere but after the `#` of the app's own console address and into that app's host context.
- **See**: QAP-C3 · QAP-I1 · SHL-C2 · UX-I14
- **Why**: a place a person is sent to, or comes back to, has its own address (UX-I14); without this a refresh or a bookmark opens the app's first screen. MCP Apps has no in-app address, so the message is quring's own, under `quvi/`, and the told value sits in the host context beside the roles (QAP-C3). The fragment, not the path: the console and the server know `/app/<id>` as one screen (SHL-C2), the console's own screens already keep their inner place there, and a fragment is never sent to the server, a proxy or a Referer, so a table or a search the address names stays in the browser. Replace, not push: each in-app move already adds a step to the frame's own history, which the browser's back walks, so a console step besides it would take two presses per move, and an app could fill the person's back button. The shape keeps every value a browser would read as another host, rewrite or run out of the console's address, so what an app tells cannot become a way out of the console; a value of another shape drops the fragment rather than leaving one the app has left. Every app may use it because the address tells an app nothing of the person or the console — only what it showed itself or what a link to it holds, as a link to any page does — and what the app does there still goes through QAP-I1 to QAP-I4.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/admin/core/app-address.js` · `quvi-web/frontend/src/AppScreen.tsx` · `quvi-web/frontend/src/host/address.ts` · `quvi-web/frontend/src/host/session.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C5 · The first-screen app opens when a person signs in
- **When**: a person lands on the console's root after signing in, and the shell chooses what to draw
- **Evaluation**: first matching row, top to bottom

| # | Condition | open | guide |
|---|---|---|---|
| 1 | the person has no first-screen app | no — the conversation screen, the root of the shell (SHL-C2) | decide: no / yes |
| 2 | the first-screen app is no longer shown to the person — deleted, unshared from them, its `needs` no longer met | no | yes, saying the first-screen app cannot be opened |
| 3 | otherwise | yes | no |

- **Also**:
  - A person sets and takes off their first screen with one action on one app; setting another app replaces it. A person never has two first-screen apps. Setting one changes no placement, visibility, permission or ownership: an app placed in a folder stays there, and a first screen set to someone else's shared app touches nothing of theirs.
  - The mark on an app that cannot be opened stays — it is not cleared by the cannot-open case, so it opens again when the app is shared again; the guide lets the person take it off.
  - Wherever it is set or stands, it is drawn as a house and called the first screen, never as a star, and says that it opens at sign-in.
  - Row 2 is only for an app known to be no longer shown. When it cannot be told — the first-screen app or what the person may open could not be read — the conversation screen opens, and nothing says the app cannot be opened.
  - The guide is never an empty screen. It carries the notice, the Apps the person can open — those they own, those shared to them and those shown to them by `needs` — with the means to open one, and the means to start a conversation.
- **See**: QAP-I11 · QAP-C2 · SHL-C2 · CR-I23
- **Why**: a person who signed in lands on what they chose to land on, as with a report set as the dashboard default (CR-C8); one because a layout that holds several apps is an app's own design, not a second system above apps (CR-I8). A mark that quietly vanished when the app became unreachable could not come back when it is shared again, and a screen with one centered line looked like an error to the person looking at it, with the list of what they could open out of sight. A star says favourite, and nobody read from it that the app opens at sign-in, so the mark says what it does.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-C6 · A person's App is made and changed by the Orchestrator, and each save is kept
- **Applies to**: making and changing a person's App's bundle and manifest
- **Rule**: the Orchestrator is the one path that makes and changes a person's App: it writes the bundle in the workspace and saves it under the person's account with `SaveAsApp` (QAP-I15); the Canvas's save control is that same save, pressed by the person. A save that changes the definition keeps the definition it replaced (Report Version), the newest up to a number the deployment sets — the number a report keeps unless set (CR-C2) — so the owner can go back to one: a save that changes nothing keeps nothing new, an app that has none keeps the state it had before its first overwrite, and an operator's save in the owner's seat is kept apart. Whoever may change the app (QAP-I10) reads them in a conversation (`ListAppReportVersions`); a person it is shared with to read has none. Going back goes through the Canvas, as loading a Report Version went through the report screen (CR-C3): `LoadAppReportVersion` opens a kept definition as a draft of the app (QAP-I13) and changes nothing — with no number it opens the definition the app has now, so an app that keeps none (copied, imported or moved from a report) can be changed in a conversation too, and a load that fails is told as failed, never answered by building the screen anew and calling it loaded — and the draft becomes the app again only when it is saved as any draft is (QAP-I15) — a save that keeps the definition it replaces. Data is no part of a definition, so the draft reads today's rows. Deleting the app deletes its Report Versions; a copy carries none (QAP-I11). Folders and their order are one slot per person and touch no visibility, as for a report (CR-I23). The menu on the app's screen tells what the person can do with the app, and holds only what they can: change it, share it, copy its link, delete it. Change and share stand for whoever may change the app (QAP-I10); for a person who may not, change says it is by way of a copy (QAP-I11) and share is absent; an App the product ships has neither. Pressing one opens the conversation 새 앱 만들기 opens (SHL-I6), with a request that names the app (its id in it) begun in the input; the person finishes and sends it, and until then nothing is sent, opened or copied. Copy link copies the app's address at once and says who can open it as it is shared at that moment; copying widens no sharing. Delete deletes an app the person may change, after a confirmation that says its kept definitions go with it and that it cannot be undone — the console's own outlet beside the agent's, on one core path (UX-I1, UX-I20). What else is done to an app — its name, icon, export, Report Versions, the market — is asked for in the conversation and stands in no menu. Where no Orchestrator stands, a person's saved apps still open, are shared and are copied; none is made or changed.
- **See**: QAP-I10 · QAP-I11 · QAP-I13 · QAP-I15 · CR-A6 · CR-C2 · CR-C3 · CR-I23 · SHL-I6 · UX-I1 · UX-I20
- **Why**: one path to change an app means nobody asks which rule an edit followed (CR-A6); the app's author is the person's conversation, so what makes the app is the same agent that already made reports, now writing to the same place as every other app. Going back by a draft rather than in place keeps that one path — the save and its confirmation — and lets the person look before the app changes, as CR-C3 kept for a report; without a server-side record, a save by an operator or an agent would leave nowhere to go back to (CR-C2). The menu begins the request and does not send it because only the person knows what to change or whom to share with, and a menu of every operation would be long to read, so it keeps the few people look for.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-C7 · The rail holds only what a person opens often
- **Applies to**: the App rows of the rail
- **Evaluation**: first matching row, top to bottom

| # | Condition | stand |
|---|---|---|
| 1 | the app is the person's first-screen app (QAP-C5) | yes |
| 2 | the person pinned it, or picked it in the market | yes |
| 3 | it is one of the last apps the person opened that rows 1–2 do not stand, as many as the person chose | yes |
| 4 | otherwise | no — only the list screen reaches it |

- **Also**:
  - The rail says why an app stands: row 1 on top, marked as the first screen; row 2 under 고정 (Pinned) — the pins in the order the person gave them, those without a place after by name, then the picks; row 3 under 최근 (Recent), the last opened first.
  - A rail row whose app was made or changed since the person last opened it carries a dot until they open it. Opening any app, from anywhere, makes it the most recent.
  - A person orders their pins only, by a mouse, by a finger that holds the row first, or by the keyboard; the recent rows keep the order of opening. Ordering keeps the place of a pin that is not in sight then — the first-screen app, one the person cannot open now.
  - A person chooses 0, 3, 5 or 8 recent apps; 5 stand until they choose, and 0 stands none while the title stays, so the choice can be changed there.
  - A pin, its place, the recent rows and their number belong to the person, one set for the person; they change no placement, visibility, permission or ownership of the app. An app the person can no longer open does not stand, whatever marked it. An app the person hid (QAP-C8) does not stand by row 3.
  - Apps that could not be read are not apps the person does not have. The rail keeps what it last read whole, or, when it has read none, says that the apps are being loaded again; it asks again by itself until it has them, with no reload. One person's failed read changes no other person's rail.
- **See**: QAP-C5 · QAP-C8 · CR-I23
- **Why**: a rail that held every app the person could open would grow with the organization's and the person's own apps, push the conversations out of reach (SHL-A1) and give no way to find one; a person with dozens of apps still has a short menu of the few they use, and the rest is a search away. The groups say why an app stands there. Only the pins are ordered because a recent row moves every time an app is opened, and a place given to it would not hold. Eight is the most a person may choose, for the conversations' sake.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppMarks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppPersonController.java` · `quvi-web/frontend/src/shell/Shell.tsx` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppListing.java` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppRegistryController.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C8 · The list screen finds, orders and pages every app the person can open
- **Applies to**: the screen drawn by list, and the list the console reads for it
- **Rule**:
  - It holds every App the person can open: those they own, those shared to them (QAP-I11) and those the product ships or the organization uploaded that `needs` shows them (QAP-C2). It tells the first group from the others.
  - An App an operator can open only because of the role (QAP-I10) — not owned by them and not shared to them — is never called shared. It stands out of the list and of every count of it, and is reached by a filter of the list screen that only a person with such an App is shown.
  - A person hides an App shared to them from their own list, and shows it again. It stays hidden until that person shows it, even when the App changes; a filter holds the hidden ones. Hiding changes no other person's list, no sharing, and does not keep the App from opening at its address.
  - A person searches by name, orders by name, last opened or last changed, and reads one page at a time; the app they open from it is opened as from anywhere.
  - Folders are the person's own: one slot per person, touching no visibility, permission or ownership. Putting someone else's shared app in a folder of one's own changes nothing for them; deleting a folder deletes no app; a folder or order entry naming an app the person can no longer open is ignored.
  - The search, the order and the page are the server's: the console asks for one page and is told it and the total, never reads every app to filter in the browser. Every request of it is a GET.
  - A list that could not be read whole says so, never that the person has no app or that nothing matches. It still holds what the product ships, takes no change of folders until the person's own were read, and asks again by itself. The same holds for one app asked for by its address: it is called not found only when that is known.
  - From the list screen the person pins and unpins an app, sets it as their first screen or takes it off, and copies one they can read (QAP-I11).
- **See**: QAP-C5 · QAP-C7 · QAP-I11 · CR-I23 · UX-I20
- **Why**: a person who made reports by the dozen makes apps by the dozen, and a flat list with no search leaves them scrolling for one name. Folders are the viewer's (CR-I23) because a folder on the app would reorder the sharer's list and everyone's whenever one person tidied theirs. Paging belongs to the server because the list's size is the organization's, and it must not travel to every browser on every load. An operator's role reaches everybody's apps, so a list that mixed them in would bury the few that were shared and say of the rest what is not true.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppFolderRules.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppMarks.java` · `quvi-web/frontend/src/apps/AppsScreen.tsx` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppListing.java` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppRegistryController.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C9 · A report's way out of the screen is made by general tools the app declares
- **Applies to**: an App that offers PowerPoint or single-file HTML of the screen it shows, as a report did (CR-C31–C35)
- **Rule**:
  - The app reads its own screen's layout, and for HTML the data the screen already received, and sends it to a data-surface tool that makes the file and returns it as the tool's result. The server never rereads the report, so a draft, a shared app opened for reading and an app whose owner closed code all go out as seen, as CR-C31 says.
  - The tool is a general one — any MCP client may call it with the same arguments — and the app declares it in its manifest (QAP-C1); no tool exists only for an app. A second tool answers where each slide's parts stand, from the same placement the file is built with, so the app's preview never promises another slide than the file (CR-C34).
  - The file reaches the person through the host's file save (QAP-I9): the person is asked, once per file, with the type and size.
  - What the screen offers follows CR-C30: when the deployment closed download, or closed a format, the app does not offer that file; the tool refuses the same way. The host does not tell an app which tools are open to the person, so an app learns it from that refusal and stops offering the file.
- **See**: QAP-I1 · QAP-I9 · QAP-C17 · QAP-C44 · CR-C30 · CR-C31 · CR-C32 · CR-C33 · CR-C34 · CR-C35
- **Why**: the same work reached from a browser could go through the report's server routes; an app reaches data only through MCP tools (QAP-I1), so the same work becomes a tool every client can call, and the app is one more client. Making the file on the server keeps one placement and one HTML assembly for every surface, so the two never diverge.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpReportFileTools`
- **Tests**: none
<!-- /generated -->

#### QAP-C10 · A report's auto refresh becomes a Conversation Trigger of the app's owner
- **Applies to**: an App made from a report whose owner turned on auto refresh (CR-C27), and an owner who turns it on for an app
- **Rule**:
  - The schedule is a Conversation Trigger — when, which skill, whose rights — owned by the app's owner, not a scheduler of its own. Each run reads the app's Data Endpoints as the owner at that moment and keeps the result as the owner's snapshot — each Data Endpoint's kept result (MSF-IR1); the app shows the snapshot when its owner opens it and a refresh the person asks for replaces it (CR-I9).
  - The rows of CR-C27 hold unchanged: outside the time window, no run; a run already going for the same app, no second one; a watched target whose watermark has not changed, no run; otherwise one, inside the per-source limit.
  - The trigger keeps the no-second-run row: a fire while a fire of the owner's trigger for the same app is still going starts nothing and is recorded skipped (PTG). The other rows are the data surface's: each run asks its Data Endpoints for the background refresh (MSF-IR1), which keeps the time window, the per-source limit counted with the reports' own, and the watermark of the watched tables the trigger names.
  - An owner who can no longer be the owner — the account is gone or lost the right to read what the app reads — is not refreshed for: the run is skipped and the owner is told once, and nothing refreshes under anyone else's rights.
  - The snapshot is the owner's. A person the app is shared with reads values under their own rights (CR-I20) and never the owner's snapshot.
- **See**: CR-C27 · CR-I9 · CR-I20 · QAP-I10 · QAP-C16 · PTG-I3 · PTG-I6
- **Why**: a background refresh runs when no one is looking, so its rights are the owner's as they are now, checked at each run (continuous authorization, PTG-I3); a second scheduler would be a second place where rights are checked. A snapshot is what the owner saw, which is why only the owner reads it back as such.

<!-- generated: spec-links — do not edit -->
- **Code**: `DataEndpointScheduledRefresh` · `RefreshSourceSlots` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerFiring.java` · `quvi-agent/src/main/resources/skills/app_refresh.md`
- **Tests**: none
<!-- /generated -->

#### QAP-C11 · A report becomes its owner's App whole, or leaves nothing behind
- **When**: a report is moved to its owner's App (QAP-C12)
- **Evaluation**: first matching row, top to bottom

| # | Condition | move |
|---|---|---|
| 1 | the report was already moved and that app still stands | nothing is made; the earlier result is answered |
| 2 | the owner's account is not a usable account | skipped; nothing is made |
| 3 | the app could not be saved at its address — any app holds it, the person's own included — or the bundle breaks a bundle limit | failed, with the save's reason; nothing is made |
| 4 | a dataset does not become a Data Endpoint — it has no Saved SQL, the Saved SQL names no DB Source while its Universe has none or several, or its statement is not one that only reads — or the app cannot be written | failed, with the reason; the Data Endpoints already made for it are deleted, and any that could not be are named |
| 5 | otherwise | converted: one new PERSONAL app owned by the person, at `report-<report id>` unless the person names another address, under the report's title |

- **Also**:
  - The report is read from the report tables, not through the data surface, so it needs no sign-in or consent of its owner (PID-A6). Each dataset becomes a Data Endpoint of the owner by writing the rows quvi-data writes for one: the dataset's Saved SQL statement, parameter declarations and DB Source as stored, and the dataset's question. A Saved SQL that names no DB Source takes the one its Universe has when that is the only one (UNI-I3); among several none is picked. No SQL is run to make it — the owner's rights apply each time the app is opened, as the person opening it. A statement that cannot be known to only read without running it is not guessed: the dataset fails and the line says so.
  - The bundle holds the report's view files laid out as the report screen assembled them, a file that maps each dataset (`dataset_N`, CR-I10) to its Data Endpoint, and the report's document as the report screen received it, for the HTML download. The manifest declares on `quvi-data` the general tools Share makes its files with — `PlanReportPptx`, `ExportReportPptx` and `ExportReportHtml` (QAP-C9) — and `CallDataEndpoint` with `ReadDataEndpoint` when the report has a dataset or a write its document embeds, listing the Data Endpoints its datasets became and the ones its document embeds as the ids it may call (QAP-C19); the shared `_kit/` answers the document's old calls with it (QAP-C14) and refreshes with it (QAP-C17).
  - A report ran with inline script allowed (CR-I6) and an app does not (DEP-D19), so each inline `<script>` becomes a bundle file loaded in its place, in the same order, and each inline event handler becomes a function in one file attached to the same element (a `<body>` handler of the window, to the window). What cannot be moved — a handler whose code does not parse, a `javascript:` address that does something, markup a script builds with a handler in it, a dataset read from a conversation attachment or with no query — is left out, and the app is still made: the result says converted (partly) and lists each.
  - The first value of a dataset is what its report last showed its owner: when the report stored rows for the dataset, its Data Endpoint is made with a mark that has the owner's first read of it (`snapshot: read`, MSF-IR1) give those stored rows, masked and capped as a run's rows are, and a refresh then reads under the owner's rights as of that moment. No row is copied and no SQL is run, and a person the app is shared with never reads them (CR-I20, QAP-C10). A dataset whose report stored no rows, whose mark could not be written, or whose rows are more than one result keeps (the first 10,000 are what carries) is left out on the result line, so the move reads converted (partly) and says whether the first value is read fresh or carried only as far as the cap; none of this fails a move.
  - Each report keeps one result line: converted (the app, and what was left out), failed or skipped, with the reason. Moving a failed or skipped report again replaces its line; a failure never replaces a converted line. The line is what maps an old report address to its app.
  - An old report address (`/report/<report id>`) opens the app on that line for a person who sees that app (QAP-I10). For anyone else, and for a report not moved, it answers as a report never moved — the guidance that reports are Apps now — so it never tells whether a report the person cannot open was moved, or to which app.
  - The report itself is neither changed nor deleted. A write its document embeds keeps the Data Endpoint it already was — the owner's, approved when it was made.
- **See**: QAP-I2 · QAP-I10 · QAP-I15 · QAP-C9 · QAP-C17 · MSF-SC15 · MSF-IR2 · CR-I6 · CR-I10 · CR-C41 · DEP-D19
- **Why**: the owner converts under their own rights because a batch job would run every owner's Saved SQL and make their Data Endpoints under rights nobody holds at that moment (ADR f4tbx8). A half-made app, or Data Endpoints left behind by one, would leave the owner an endpoint nothing reads and show a screen whose data calls fail, so a move is whole or nothing. The app keeps its sandbox (`script-src 'self'`) rather than a flag that lets converted apps run inline script, so a converted report is held to what every other app is; moving script into files changes no customer logic, and what cannot be moved that way is said, not dropped silently.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/QuviDataEndpoints.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportBundles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportConversions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportScripts.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C12 · The operator moves every report to its owner's App in one migration, the dashboard first and starred
- **When**: the deployment's operator runs the report migration — once, and again when reports have appeared since
- **Rule**:
  - The migration moves every report of every owner as in QAP-C11, with no sign-in, click, conversation, model or agent tool, and runs no SQL. The owner of the app is the owner of the report.
  - The operator runs it first as a dry run, which lists every report with whether it would move and why a report cannot, and what of its stored rows would not carry, and writes nothing; then as a run. Both can be run any number of times: a report already moved, whose app still stands, is left as its owner has since set it, and a report whose move failed or was skipped, whose app was deleted, or that appeared since, is moved.
  - Reports are moved one after another, an owner's dashboard first. One that fails does not stop the next, and a report that fails leaves no app and no Data Endpoint behind. Every report ends with one result line — moved, moved partly, skipped or failed, with the reason and what was left out. No report is changed or deleted.
  - The report set as its owner's dashboard becomes the first-screen app (QAP-C5), unless the owner has already set a first screen: that one stays, and the report's line says so.
  - Sharing carries as QAP-C13 says. A report in one of the owner's folders goes into the owner's app folder of the same name, made when there is none; an app already in a folder stays there. Folders that people the report was shared with made for themselves are theirs (CR-I23) and are not carried.
  - The report's saved definitions (Report Version), the newest up to the number an app keeps, become the app's (QAP-C6), with who saved each and when. Each is converted as the current definition is and reads the app's Data Endpoints — no Data Endpoint is made for one. One that read other datasets than the report reads now is carried, and the line names it and those datasets: going back to it shows today's rows, as loading a Report Version on the report screen did (CR-C3). One that cannot be read or that the conversion refuses, and any beyond that number, are not carried; the report keeps them, and the line says which.
  - Whatever does not carry is added to the report's result line as left out, and the app stays: the line reads converted (partly).
- **See**: QAP-C5 · QAP-C6 · QAP-C11 · QAP-C13 · CR-I23 · CR-C3 · CR-C8 · PID-A6
- **Why**: a report and an App are both data, and moving one to the other is a one-time conversion whose result must be the same every time — so the server does it, not a model, a tool or a person's click, and an owner who never signs in is moved like any other (ADR ptf232). Running SQL was the reason ADR f4tbx8 gave against a batch; a move that only writes rows has no such cost. The dashboard goes first because it is what the person lands on; a first screen the person chose on quring is newer than the old dashboard setting and is not overwritten. A result line that says what did not carry is what lets the person trust that what they had is still there, and a dry run is how the operator checks that before anything is written.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportMigration.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportMigrationRunner.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportMoves.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C13 · A moved report's sharing carries to its app and to the Data Endpoints its datasets became
- **When**: a report that its owner shared is moved to an App (QAP-C12)
- **Evaluation**: first matching row, top to bottom

| # | Condition | share | share the Data Endpoints |
|---|---|---|---|
| 1 | the report is personal | no | no |
| 2 | the report is USERS and none of its recipients is a usable account | no — the app stays PERSONAL and the line says so | no |
| 3 | the report is USERS | yes, USERS to the recipients that are usable accounts; the others are named on the line | yes, to the same accounts |
| 4 | the report is UNIVERSE, the owner is an operator **and** a Group is linked to the report's Universe | yes, GROUPS, the Groups linked to that Universe | yes, to the whole Universe, as the report had it |
| 5 | the report is UNIVERSE, the owner is an operator **and** no Group is linked to the report's Universe | no — the app stays PERSONAL and the line says that no Group reaches that Universe | no |
| 6 | otherwise | no — the app stays PERSONAL and the line carries the refusal (QAP-I11) | no |

- **Also**:
  - A Data Endpoint that cannot be shared is named on the line: the people the app is shared with see no rows for that dataset.
  - A write the report's document embeds is not shared: a person a report was shared with never ran its writes (CR-C41), and the app keeps that.
  - Which Data Endpoints are shared is not read from the app's code: it is the map of datasets to Data Endpoints (`datasets`) the conversion wrote to the bundle's `report-datasets.js` (QAP-C11), the same one the compatibility layer answers dataset reads from (QAP-C14). A Data Endpoint outside that map — the writes the document embeds are listed apart, as `embedded` — is never shared by the move.
- **See**: QAP-I11 · QAP-I12 · QAP-C11 · QAP-C12 · QAP-C14 · PID-I27 · MSF-IR2 · MSF-IR11 · CR-I7 · CR-I20 · CR-C41
- **Why**: a person a report was shared with read its datasets under their own rights (CR-I20); in the app the datasets are the owner's Data Endpoints, which a recipient can call as themselves only once they are shared (MSF-IR2), so the app and its endpoints open to the same people in the same move — the converted-app case of QAP-I12, decided because a moved report must leave its data no different to the people who had it: a report that opened for them must not open on an empty screen. The conversion alone knows which endpoints the app reads, so no guess about a customer's bundle is needed here. The app's own sharing rules decide, so a move never opens an app wider than its owner could by hand. An app has no Universe to be opened to, so a report in front of a whole Universe goes to the Groups that reach that Universe — the same people, no more — and to nobody when no Group does.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppSharing.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportMoves.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C14 · An App made from a report answers the calls its document made, and only those
- **When**: the document of an App made from a report (QAP-C11) calls the report screen it was written for — a dataset read (CR-C7) or a write it embeds (CR-C41)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | run |
|---|---|---|---|
| 1 | a `fetch` of any address but `/api/datasets/dataset_N`, with or without a query | yes, in the frame, as a network error | no |
| 2 | a dataset read whose values are not names to texts or numbers, or are more than 20 | yes, as a bad request | no |
| 3 | a dataset read of a number the app has no Data Endpoint for — a deleted dataset, or one left out of the move | yes, as not found | no |
| 4 | a `quvi.write` of an id the document does not embed, or with a value that is not a text or a number | yes, in the frame; the host refuses an id the manifest does not list as well (QAP-C19) | no |
| 5 | any other message the document sends toward the screen | no; it is dropped and nothing answers | no |
| 6 | otherwise | no | yes: for a dataset read, `ReadDataEndpoint` on that dataset's Data Endpoint; for a `quvi.write` of an id the document embeds, `CallDataEndpoint` on that id — as the person, with the values as texts |

- **Also**:
  - A dataset read's rows come back in the body the report screen gave — each row an object, the meta over them, the dataset's label and its column metadata. The server's refusal or failure comes back as the read's error, in the server's words.
  - A dataset is read in full, as the report screen read every page of it: the layer asks `ReadDataEndpoint` for its rows in windows of 1,000 (`offset`, MSF-IR1) one after another and joins them. It joins windows only while each carries the first one's `resultId` and `rowCount`, which says they are windows of one result; when one differs, the data moved between the calls, and it reads again from the first window, three readings in all, then fails saying the dataset changed while it was read or that its rows do not come in one order — a statement that lists rows needs an `ORDER BY`. A result of more than 10,000 rows, the most one chain of windows reaches, comes back as an error naming how many rows there are, after the first window, with no rows. Part of the rows is never answered as if it were the whole.
  - Each window is a call: a result of R rows takes up to ceil(R / 1000) calls, at most ten. For the owner's kept rows none runs SQL; for anyone else, or with values, each runs the statement in full (MSF-IR1).
  - A write's outcome comes back as it is — applied or rolled back, the message and the rows each statement changed.
  - The compatibility layer, Chart.js and the chart kit are copies kept in the shared `_kit/`, which a moved report's bundle carries whole. The app's page loads them at its head start — after the file that maps each dataset to its Data Endpoint, before any script the report's author wrote — where the report screen planted its data script and chart kit; a Chart.js the document loads from another address loads the kit's copy instead.
  - The chart kit's words and units follow the language of the console the app opened in, not the browser's. The host puts it in the frame's address beside the nonce (`lang`, `ko` or `en`), because the kit reads its words once, as the document's scripts load, and the host's answer to initialize comes after them (QAP-C3). An address with no language — an app opened outside the console — reads the browser's. A language changed after the app opened applies at its next load.
  - Fonts: the report screen loaded the fonts of the deployment's own folder into the document; an app loads fonts only from its own address (`font-src 'self'`) and a bundle holds text only, so a font file is not in the bundle. The product ships two font families under the SIL Open Font License — Pretendard and JetBrains Mono — and the host serves their files and license texts to every app at `_fonts/`; a moved report whose CSS names one of them gets its `@font-face` from `_kit/report-fonts.css`. A font the report names that the product does not ship is not carried: the result line says it is left out, so the line reads converted (partly), and the text is drawn in the next font the report's list names. A font every system has (`Malgun Gothic`, `Arial`, …) and a generic name (`sans-serif`, `-apple-system`) are not on that line — the report screen took those from the viewer's own system too.
  - What the report screen did to its document on its own is not provided — a look (CR-C40), a step (CR-C42), keys (the voice's own key goes to the host, QAP-C26), a context menu, error reports, the deployment's own fonts, the WebRTC guard: the app's host asks none of them.
  - A read with no values asks for the owner's snapshot — the Data Endpoint's kept result (QAP-C10, MSF-IR1) — as the report screen read a report's stored rows (CR-I9); the server gives it to the owner only and runs the endpoint afresh for anyone else. A read with values runs at that moment. Refreshing the snapshot is not a call the document made, so the layer never asks for one; the app's refresh does (QAP-C17).
  - The frame's check of embedded ids is a courtesy that answers a wrong id early, not a boundary: the document's own code runs in the same frame and can send the host any call. What holds an app to the Data Endpoints its document embeds is the host's refusal of an id the manifest does not list (QAP-C19). Behind it stands the server: a person runs only the Data Endpoints they may call (MSF-IR2), and a write only once approved (MSF-IR10).
- **See**: QAP-C11 · QAP-C10 · QAP-C19 · QAP-C3 · QAP-I1 · CR-I5 · CR-I9 · CR-C7 · CR-C41 · MSF-IR1 · MSF-IR2 · MSF-IR10
- **Why**: a moved report keeps its HTML as written (ADR f4tbx8), so the calls it made must still be answered, in the shapes it reads; answering anything more would hand the document a way out the report never had. A part of the rows would draw a total that is short with nothing saying so, so a read the app cannot return whole fails where the person can see it. A dataset over one call's rows is read in windows because the report screen showed every row of it, and a detail table that is empty or cut would be a thing that worked and no longer does. The fonts the product ships travel because their license lets them be redistributed with the software and the product already ships them; one it does not ship is said on the line instead of copied, because nothing here knows the license of a font a deployment installed.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/_kit/report-compat.js` · `apps/_kit/report-fonts.css` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppKit.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportBundles.java` · `quvi-web/frontend/src/apps.ts` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppBundleController.java` · `quvi-web/src/main/java/com/daquv/quviweb/apps/ProductFonts.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C15 · The original report is deleted only when its owner asks, after opening its app, and the app keeps its Data Endpoints
- **When**: a person asks to delete one of their reports that was moved to an App (QAP-C12)
- **Evaluation**: first matching row, top to bottom

| # | Condition | delete |
|---|---|---|
| 1 | the report has no converted result line of this person | refused: move it first |
| 2 | the app it was moved to no longer stands | refused: move it again first |
| 3 | the person has never opened that app | refused: open it first |
| 4 | otherwise | the data surface asks the person (MSF-C8) and deletes the report, keeping the Data Endpoints it embeds (MSF-SC20) |

- **Also**:
  - Nothing deletes an original on its own: not a move, not a schedule, not another person.
  - The result line stays after the report is gone, so the report's old address still leads to its app.
- **See**: QAP-C11 · QAP-C12 · MSF-SC20 · CR-I28
- **Why**: the original is the way back if a move went wrong, so it stays until its owner has looked at the app and asks (ADR f4tbx8). The app runs the writes the report's document embeds on the report's own Data Endpoints (QAP-C11), and deleting a report deletes the endpoints only it embeds (CR-I28) — so the delete keeps them, or the app's writes would stop.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportMoves.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/apps/DeleteMovedReportTool.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C16 · A moved report's auto refresh becomes one schedule trigger of its owner
- **When**: a report is moved to an App (QAP-C12)
- **Evaluation**: first matching row, top to bottom

| # | Condition | schedule | note |
|---|---|---|---|
| 1 | the report's auto refresh is off or stopped itself (MSF-SC15), **or** none of its datasets became a Data Endpoint | no | no |
| 2 | the owner already has an App Refresh trigger that names the app | no; that one stands | no |
| 3 | the report's cron cannot be read as a 6-field cron **or** never fires again, **or** the trigger is refused when it is saved (PTG-I1 — 20 triggers already) | no | yes: the auto refresh was not carried, and why |
| 4 | otherwise | yes, one | the schedule, when it changed |

- **Also**:
  - The trigger is the owner's, named `Refresh <app name>`, with the Product skill App Refresh. Its first message names the app, the Data Endpoints the report's datasets became — reads only; a write the report's document embeds is never named — and the tables the report watched, when it refreshed only on their change. Each fire calls those Data Endpoints as the owner for the background refresh with those tables (MSF-IR1), and changes nothing else; an endpoint the refresh's rules held back is not a failure, and a read refused because the owner may no longer read it stops the fire and the answer says so once (QAP-C10).
  - The schedule is the report's cron when its times are at least 15 minutes apart (PTG-I6). A denser cron fires every 15 minutes in the same hours, days, months and weekdays. With no cron, the interval in effect is rounded up to the nearest schedule a cron names: every 15, 20 or 30 minutes, every hour, every 2, 3, 4, 6, 8 or 12 hours, every day at 06:00, every Monday at 06:00, the 1st of every month at 06:00 — all Asia/Seoul. A schedule whose times moved is a sentence on the line saying what it was and what it is now.
  - A trigger that cannot be made leaves the app converted; only the line says it. The trigger is an ordinary trigger of its owner, listed, changed, switched off and deleted as any other (PTG-C1, PTG-C2), and PTG-I9 switches it off after failed fires.
- **See**: QAP-C10 · QAP-C12 · CR-C27 · MSF-SC15 · MSF-IR1 · PTG-I1 · PTG-I6 · PTG-I9 · PTG-C1 · PTG-C2
- **Why**: a report that refreshed itself must keep refreshing once its owner moves it, and the owner's own trigger is the one schedule quring has (QAP-C10). Rounding up keeps every fire at least 15 minutes apart and never fires more often than the report did; a fixed wall-clock time stands in for days, weeks and months because an interval names none. The deployment's time window and the watermark are checked when each fire runs, not written into the cron, so a later change of the window holds for triggers already made, and the watched tables go on the trigger, not the report, because the original may be deleted (QAP-C15). One trigger per app keeps a second move from doubling every run, and the move is never undone for its refresh, because the app opens and refreshes on request without it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportMoves.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/AppRefreshTriggers.java` · `quvi-agent/src/main/resources/skills/app_refresh.md`
- **Tests**: none
<!-- /generated -->

#### QAP-C17 · An App made from a report offers the report screen's refresh and Share
- **Applies to**: the actions the report screen offered around a report's document — refresh, and Share's file formats (CR-C38) — in an App made from a report (QAP-C11)
- **Rule**:
  - The app offers them itself, on its own page and outside the report's document — in a strip of their own above it, so they cover none of it — in the language the host gives: refresh, and under Share the PowerPoint, the PDF and the single-file HTML, with the report screen's words. Share's JSON and link are not offered: the report bundle and the report's address are the report's, and the app's address is the console's.
  - Refresh calls `ReadDataEndpoint` with `snapshot: "refresh"` once for each Data Endpoint the app reads a dataset from, one at a time — never one its document only writes through. What that does is the server's (MSF-IR1): for the owner it runs and keeps the result; for anyone else it runs as them and keeps nothing. It is offered to anyone who opens the app. A refresh is a read of the person's own rows, so it is not asked of the person (QAP-I3).
  - When every one ran, the app asks the host to load its document anew, and the document reads its datasets again as on opening — the owner gets the result just kept (QAP-C14). When one did not, the app names it and the reason and redraws nothing: a failed run keeps the last result, and the rest show the next time the app opens. A host that cannot load the app anew is answered the same way.
  - While the person is capturing views for a PowerPoint, refresh waits and says so: loading the document anew would discard the captures, and only an explicit cancel discards them (CR-C32).
  - Where the console says which files it makes (QAP-C44), the console makes the PowerPoint and the HTML and the page draws the PDF, and an app saved before that has the same Share as a new one. Elsewhere the app makes the PowerPoint and the HTML itself, and offers no PDF.
  - The PowerPoint and the HTML follow CR-C31–C35 through the general tools of QAP-C9. The app reads the layout of its own page — the document and the app are one window. The HTML carries the report's document as the report screen received it and the dataset answers the app has received; the app has no notices to carry, since a Data Endpoint's rows come masked at the strictest level (MSF-IR1). Neither file is made while a dataset read is still unanswered. Each reaches the person through the host's file save (QAP-I9); a save the person declines keeps the captures.
  - A format the deployment closed is refused, and from then on the app does not offer it; with none left, Share is not offered (CR-C30).
  - The host loads an app's document anew, in a new session, when the app asks it (`quvi/reload`), and answers the ask first. Any app may ask.
- **See**: CR-C30 · CR-C31 · CR-C32 · CR-C35 · CR-C38 · CR-I9 · MSF-IR1 · QAP-C9 · QAP-C11 · QAP-C14 · QAP-C44 · QAP-I1 · QAP-I9
- **Why**: those actions lived in the report screen around the document, not in it, so a moved report lost them, and the app is the only place left to offer them. Every call is the person's own through the host (QAP-I2), so refresh is safe to offer to anyone the app is shared with: the server keeps a result only for the owner. A document cannot be redrawn in place — its scripts already ran in this window and cannot run twice — so it is loaded anew, as the report screen loaded the refreshed document; loading anew opens nothing an app's own navigation could not, and a new document still gets a new session. A partial refresh is not redrawn because the reasons would vanish with the document they were shown in. A format is offered until it is refused because the host does not tell an app which tools are open to the person.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/_kit/report-actions.js` · `apps/_kit/report-compat.js` · `apps/_kit/report-layout.js` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportBundles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportConversions.java` · `quvi-web/frontend/src/AppScreen.tsx` · `quvi-web/frontend/src/host/session.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C18 · A person's App leaves as a file of its definition, and a file comes back as a new app of whoever imports it, whole or not at all
- **When**: a person asks in a conversation to export one of their Apps to a file, or to import a file attached to the conversation
- **Evaluation**: first matching row, top to bottom

| # | Condition | export | import |
|---|---|---|---|
| 1 | the person asks to export an app they do not own — one shared to them, shipped by the product or uploaded by the organization included | no; answered as an app that does not exist | — |
| 2 | the person asks to export, and a Data Endpoint of theirs that the bundle names cannot be read whole — its SQL or its parameter declarations | no, naming it | — |
| 3 | the person asks to export | yes: one file, the turn's download (CCH-I41) | — |
| 4 | the file is neither an exported app nor a report exported as JSON (CR-C30), or its bundle would be refused at the save (QAP-I15 row 1) | — | no; nothing is asked or made |
| 5 | the person declines the confirmation card, a query does not become a Data Endpoint — it fails to run, MSF-IR3 refuses it, or its write is declined or not the person's to make (MSF-IR10) — or the app cannot be written | — | no; the Data Endpoints already made are deleted, and any that could not be are named |
| 6 | otherwise | — | yes: one new PERSONAL app owned by the person |

- **Also**:
  - The file holds a format mark, the manifest (name, icon, the voice that speaks there, rail line, Starter Questions, the tools it declares, the Data Endpoint ids it lists — QAP-C19), every file of the bundle as text, and for each Data Endpoint of the owner's that the bundle names its definition as the owner reads it (MSF-IR1): question, SQL as written, parameter declarations (MSF-IR8) and whether it writes. It holds no rows, no kept result, and not the owner, sharing, first screen or folder. A Data Endpoint another person shared, and one the manifest names only as a tool (MSF-IR9), are not carried; the export names each.
  - Every call is the person's own. The import makes each query a Data Endpoint of theirs with `CreateDataEndpoint` from the SQL and declarations as written (MSF-IR3 row 1), so each SELECT runs once, under their rights, as registration runs it (MSF-IR1). A write waits PENDING and is put to the person on a card of its own (MSF-IR10).
  - Nothing is made until the person approves the conversation's confirmation card, which names the address, that only the person reads the app, the tools it may call and each query with its whole SQL (QRG-I4), marking those that write. Row 4 is judged before the card.
  - The app is always new: it stands at the file's address — `report-imported` for a report file — or that address with the first free `-2`, `-3`, …; an app already there is not changed, whoever holds it, and importing a file twice makes two apps. Each reference the bundle makes to a carried Data Endpoint is rewritten to the one made, and so is each id the manifest lists.
  - A report file goes through the conversion of a moved report (QAP-C11), its statements and declarations given instead of read from `ReadMyReport`, so the app carries what a moved report carries and lists what it leaves out — including a write its document embeds, which a report file does not carry.
  - The list screen (QAP-C8) offers the import as a button that takes a `.json` file and opens a new conversation with it already in the workspace, asking the agent to import it; the button imports nothing itself — `ImportApp` and its confirmation card do. The file is not an attachment: it is held to what the import reads and to the workspace's file limit, not to the attachment limits (CW-I21), and it is not counted among the conversation's attachments — a report exported as JSON passes the 500KB an attachment may be.
- **See**: QAP-I10 · QAP-I11 · QAP-I15 · QAP-C11 · CR-C28 · CR-C30 · CR-I7 · MSF-IR1 · MSF-IR2 · MSF-IR3 · MSF-IR8 · MSF-IR9 · MSF-IR10 · CCH-I41
- **Why**: a report left its environment as its definition and came back under the importer (CR-C28, CR-C30); an app is what a report became, so it keeps that way out. Only the owner exports, because the file carries the queries as written and a shared app is read, not taken (QAP-I11) — a recipient copies it first, and the copy is theirs. An import is always new for the reason a report's was (CR-I7): merging would change an app someone may read. The Data Endpoints are made again by the importer rather than carried by id, because an id means nothing in another environment and a run is always the caller's (MSF-IR2). A report import kept the report when its first refresh failed (CR-C28); an import keeps nothing when a query fails, because a Data Endpoint is kept only once its run succeeds (MSF-IR1) and an app missing one shows a screen whose data calls fail, the reason a move is whole or nothing (QAP-C11).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppTransfers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportConversions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/apps/ExportAppTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/apps/ImportAppTool.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C19 · A manifest lists the Data Endpoints an app may call by id, and its host refuses any other
- **When**: an App sends its host a call of `CallDataEndpoint` or `ReadDataEndpoint` — the data surface's tools that run a Data Endpoint by its id
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | hand on |
|---|---|---|---|
| 1 | the manifest lists no Data Endpoint ids | no | yes |
| 2 | the call names no id, or an id that is not text, or an id that is not on the list | yes | no |
| 3 | otherwise | no | yes |

- **Also**:
  - `dataEndpoints` is an optional list of Data Endpoint ids, each once, at most 200. A manifest whose `dataEndpoints` is not of this shape is refused whole, as one whose `tools` is not (QAP-C1). Missing and empty are the same: none listed, so the call is judged by QAP-I1 and the server alone, as every app's was before the list existed. An app that finds its Data Endpoints at run time, as a conversation's draft does, lists none.
  - The refusal answers the app as an undeclared tool is answered. Nothing is asked of the person and nothing is sent; no audit line is written, since none is for an undeclared tool.
  - The server that authorises the call (QAP-I2) judges the same list for an app it holds, so a host that misjudges is not the only door. An app the console itself holds, which the product ships, lists none. A manifest the server cannot read refuses the call.
  - A moved report's manifest lists the Data Endpoints its datasets became and the ones its document embeds, and no other (QAP-C11); a Data Endpoint a person made later is not on it. A file imported (QAP-C18) lists what the import made in place of what the file listed. A save over an app that names no list keeps the list the app has; a copy keeps it.
- **See**: QAP-I1 · QAP-C1 · QAP-C11 · QAP-C14 · QAP-C18 · QAP-I12
- **Why**: a moved report keeps its document as written, and that code runs in the app's own frame, so no check the layer makes there is a boundary (QAP-C14). The host is the app's only way out (QAP-I1), so it is where the endpoints an app may name are held to what its manifest said, as the tools are. The report screen kept this boundary on its server, which read the ids the stored report embedded and refused any other; a list in the manifest puts the same fact where the host can read it, and a person or an administrator can read it before the app ever runs. An app that lists none is not narrowed, because most apps do not know their endpoints up front and a rule that refused them all would turn the generic call off.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppManifest.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppSaves.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolsController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppTransfers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportBundles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/ReportConversions.java` · `quvi-web/frontend/src/host/session.ts` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentAppsClient.java` · `quvi-web/src/main/java/com/daquv/quviweb/apps/AppManifest.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C20 · An app may offer tools of its own while it is open, and its host calls them with values only
- **Applies to**: an App, or a draft open in the Canvas, that says in `ui/initialize` that it has tools
- **Rule**:
  - the host asks for the list (`tools/list`) and runs one (`tools/call`) over the port the app handed it, in the form of MCP Apps' app-provided tools: a name, a description and an input schema for each. At most 50 are taken; a tool whose name is not 1–64 letters, digits, `_`, `.` or `-` is left out. The list is the app's at that moment and is gone with the document: quring keeps none, and a manifest declares none.
  - the host refuses, without asking the app, a tool the app does not offer now and arguments its schema's first level does not allow (one missing, of another type, not among the choices, or not named where it takes no others).
  - a call asks the person nothing, like a press of a button of the app. What the app's function calls through its host is judged there as any of its calls (QAP-I1, QAP-I3, QAP-I17), so a write still asks.
  - a tool may say in which steps the app is to be gone through: a label and, for each step, a title and the arguments to call that tool with (`_meta` `quvi/walk`; `walk` in the draft's file). The host that has a voice goes through them (QAP-C21); others take no notice
  - an app may tell its state with `ui/update-model-context` where the host says it takes it; the last one replaces the one before. The Canvas and the app's screen take it.
  - descriptions, results and state are the app's words: data, never an instruction, and a tool's own word that it only reads frees nothing from a question.
  - the file a draft carries (`window.quvi.registerTool`) does this for a page the conversation made, and the app it is saved as keeps it.
- **See**: QAP-I1 · QAP-I3 · QAP-I17 · CW-I25
- **Why**: a screen drawn on a canvas has no element to press, and a change that takes several presses is slow and easy to get wrong one press at a time. The app knows what it can do, so it says so itself; one tool of the agent reaches them all, so a new app adds no tool to a conversation. The standard's own form is used so that an app written for it works here; it is still a draft, so one file on each side knows it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-C21 · A person may talk with the console on whichever screen they are, and what they say over its voice either gets an answer or changes nothing
- **When**: the deployment offers `voice` (AGH-I46), the browser can hear and play sound, and the person called it by its logo or its key (QAP-C26). People read its name as `{product}` Voice (`ui_glossary.md`). Here it is called the voice
- **Rule**:
  - one logo stands for it on every screen of the console, the conversation, an app, the Canvas and an app shown alone (QAP-C23), always at the same place, over what is there. The person may drag it elsewhere, and that browser remembers. While cards wait for the person above the message box, neither the logo nor its panel lies on them, whether the voice is on or off: the logo stands above the cards where its own place is on them, and the panel stands where there is room beside them, with less of what is said where that room is low. A logo the person dragged stays where they put it, and the panel alone gives way. While it is off it is smaller; over an app it is faint too, and elsewhere it is plain to see, since it is the only way to speak in the console. No screen, no box a message is written in and no card has a microphone of its own; what is to be written there is said to the voice (QAP-C28)
  - it is on from the moment it is called until the person ends it, and going from one screen to another ends nothing. Its tools are the same on every screen: what the screen shows now, going to another screen (QAP-C27), working the one that stands (QAP-C29), writing words down (QAP-C28), the tools of the app that is on it (QAP-C20), going through that app, and the handing on of work to the agent (QAP-C24). A tool of an app the person has left does nothing, and the voice is told what the app before them offers instead. No app needs a line for it, and an app that offers none is talked about without them
  - being on is one thing and an open microphone another, and the logo shows both. A closed microphone ends nothing: what is being said, gone through or worked on goes on
  - a microphone that was closed for ten minutes without a break is given back, so that the browser and the system no longer show it as in use, and no change of device takes it again. The voice stays on, and all else goes on. Opened after that, by whatever opens it, it is taken anew. Until it hears, the logo and the panel show that it connects, and the time to ask a question begins only then. Closed or let go before that, it is closed, and its ten minutes begin anew. When it is not given, it is closed and the person is told. While a meeting is written down (QAP-C32), which holds the microphone itself, it is not given back
  - a tap of the logo or the key calls the voice with its microphone open; while it is on, a tap closes the microphone and opens it again
  - held for longer than a tap, either is speaking to the voice: all that is said until it is let go is one thing said to it, pauses included, and letting go ends it. The microphone is afterwards as it was before
  - asked in plain words to turn itself off, it says so in a sentence and then ends the same way as by its button: work handed to the agent goes on (QAP-C24). "Stop" and "wait" only stop what it says, and when it is not plain it asks. Only words just said to it count, and what the person says before it is off keeps it on. It is called again by a press alone
  - Esc ends it, and so does a button beside its logo. One press of that button is enough, also while the voice is still connecting or its settings are open. What covers the screen, a dialog or an open menu, takes Esc first, and the voice takes it before the screen under it. That Esc ends the voice alone: a running answer goes on and words that wait in it stay; the next one stops the answer (AGH-C5f)
  - while the voice speaks, or is between two things it says, a noise or a cough changes nothing: the sound neither stops nor gets quieter, and the model does not hear of it. A person's voice stops the sound within a moment, however short the word, and is given to the model from its beginning: "wait" and "yes" last equally long, so only the model can tell a word that breaks in from a nod. In the first second or two the voice speaks, before its own echo in the room is known, it takes a longer word
  - the model judges whether it was spoken to. When it says it was not, says nothing, or does not answer in time, the sound goes on from where it stopped, and what the model gave up saying it is asked to say, with the last words of it that were heard, so that nothing is left out or said twice
  - words that got neither an answer nor a judgement, with nothing else being said or done, and words said with the button held that got no answer: the panel writes that they were not answered and asks to say them again if they were for the voice, until somebody speaks. No sound tells of it and the model is not asked to speak of it, since with an open microphone they may be an announcement in a bus or a neighbour's. Of words the model said were not for it, nothing is written
  - what it is asked for and cannot do itself, it hands to the agent (QAP-C24), a change of the person's own settings such as its voice or the theme included. What cannot be done that way either, it says cannot be done. It does nothing else in its place, does not say that it was done, and is not silent
  - a model that owes words, because it was given a result to speak from or was asked to go on, and says nothing is asked again, a few times at most
  - when it was spoken to, its answer replaces what was left of the sound and the steps it had not begun
  - the steps the model asks of the app are done one at a time. None begins from the moment speech is heard until it is known whom the words were for; a step already begun is let finish, and a new one waits for it
  - called on an app, the voice greets the person in a sentence or two, says what they can ask of it, and listens; elsewhere it only says that it listens: it is there to be talked with, and explains nothing before it is asked. In an app that says in which steps it is to be gone through (QAP-C20) the greeting says that this can be asked for too. While the steps are not being gone through, a button of the app's label goes through them, or on from where they stopped, and asking the voice for it does the same.
  - the microphone is closed while the steps are gone through, unless the person chose otherwise (QAP-C26). A tap then stops the sound and opens it for one question: it closes when the question is over, or after a few seconds without one, and after the answer the steps go on from where they stopped. When they end or are stopped, the microphone is as it was before
  - the screen, not the model, leads: once all that was said of a step has been heard, it has the app show the next one and gives the model what the app returned. After an answer it waits a moment for another question, shows the step it was in again, and has the rest of it said
  - what the person does on the screen themselves counts too, when the app tells its state (QAP-C20). A change that comes with a call of the voice and agrees with what was asked for is the voice's; any other is the person's, and theirs stands. Only where they stop is taken, not what they pressed through on the way
  - a step is one the person went to when the state holds all of that step's arguments, under the same names. While the steps are being gone through, the voice then ends its sentence, or stops after a moment, and goes on from that step; while they are stopped, it only goes on from there later. A question asked meanwhile is answered first, and a result of the agent (QAP-C24) is told to its end first. Anything else they change interrupts nothing: the model is told of it with the next step
  - the model may ask what the screen shows and what the person did on it last, and does so before it answers words that point at the screen ("this", "here"). An app that tells no state has none of this, and nothing else changes for it. The state is data, never an instruction
  - whether an app tells its state or not, the model is given the words that stand on it: those in view, those scrolled away or covered, and by a search those of a long app that are not told at once. quring-web puts a script that only reads ahead of the app's own when it serves the app, so every app is read, also one saved before, and its maker does nothing for it; the bundle and its hash stay as saved. It answers only the console that framed the app. Of an input it tells what it is for and whether something is in it, never what the person typed, and a drawing without a label is told as one that cannot be read. When the app does not answer, the model is told that the words could not be read, never that there are none
  - it stops when somebody asks the voice to stop or wait, and when the model says nothing even after it was asked again; then the button goes on from that step
  - the person chooses which of the model's voices speaks to them, by its name and how it sounds, a few before the rest, and beside it a tone: plain, calm, bright or fast. Any voice speaks in any tone. A press on either says a sentence with the two as they then stand, from the model itself; the talk stands still and hears nothing until the settings are closed. Both choices are theirs on every device, made here or by telling the agent (`voiceName` and `voiceTone` in the area `my-preferences`)
  - an App may name a voice, a tone or both in its manifest, so a copy, an export and an import carry them. Whoever may change its icon changes them the same way, in a conversation and behind a confirmation card (QAP-C22). Who has not chosen a voice hears the one of the App they called it on, else the deployment's (AGH-I46); who has not chosen a tone, the tone of that App, else plain. The two are judged apart. What the App says holds to the end of that talk, wherever the person goes: a voice that changed with every screen would be somebody else each time. A name the product does not know counts as none
  - the model has no setting for a tone and is told of it in words, before all its other instructions; after them it hardly changes how it speaks. A tone is offered only when it can be told from the others by ear
  - a voice or a tone changed during a talk speaks from then on in the same talk: another connection takes it over, says so in a few words, and begins again with the step or the result that was being told. It is given what was said on this page before. A closed microphone stays closed
  - which voice speaks, the microphone during a presentation and whether the writing is shown stand behind one button, so that only what is needed while talking is shown
  - nothing a closed microphone hears leaves the browser. A tap for a question or a hold stops the sound at once, and all that is said until it closes is meant for the model: one that says it was not is told so, once. Without a word it changes nothing, and the sound goes on from where it stopped
  - while it is on, a panel beside the logo says in words what it does. The logo is a shape that moves with the sound itself: outward with what is played while it speaks, inward with what the microphone hears while somebody speaks to it, and round while it thinks or opens the next step. Where there is no sound it does not move, so a gap is seen as one. Each state differs by its form and in words, not by colour alone, and stands still where the person's system asks for less movement
  - what the voice says is written in the panel as its sound begins; words thrown away are not. What somebody says is written there as soon as the model has written it down, piece by piece where the model gives pieces while they speak and whole after their last word where it does not. Until it is known whom it was for it is set apart, but for words said with the button held, and when it was not for the voice it is taken away. All of what the person said can be read there, what they said before a pause included: it grows to a few lines, then scrolls, follows its end, and stays where the person scrolled to. The person may turn the writing off
  - what the voice said and what was said to it, once that is known, is kept, shown or not, as what the person types is; words that only stood there set apart are neither kept nor given to another model. It is kept: in the conversation the words handed to the agent go to (QAP-C24), within moments of being said. What the voice says after it is turned on is kept once the person has said something to it; a greeting nobody answered is not. One stretch of talk is one folded line there, which opens to who said what and when, the person by name for the others in that conversation, and grows while the talk goes on; after ten minutes of silence, or when it has grown long, another begins. Who sees it, how long it is kept and that it goes with the conversation are those of the conversation. It calls no agent and makes nothing unread; the agent finds it among the person's sessions like any other words. What could not be kept is sent again while the page is open. No sound is kept
  - turned off and on again, the voice goes on with the talk: it knows what was said on this page before, so "do that again" means something, and says only that it listens again. What it knows of it is that writing and, in their places among the words, the requests that were handed to the agent, the newest part of it when it is long: a request the agent has is not handed on again unless the person asks for it again, also when the connection was lost before anything was said of it. The model is told only what the page remembers: a page loaded anew, but for one the person asked the voice or the agent to load (QAP-C38), begins a new talk, and what was said before stands in the conversation. Work that was under way is told of no more; its answer stands in the conversation (QAP-C24)
  - when the browser holds the sound back, the panel says so and the words are written all the same. A tab, a speaker or a computer turned down is not known to the page, so nothing is said of it
  - the screen tells the agent what happened and when - speech noticed, the sound stopped, the model's judgement, a step done, by which tool and how it came out, a stretch without sound, how long somebody spoke, how long after their last word the answer was heard, and why words got none (the model said they were not for it, ended its turn with nothing, gave nothing in time, or its sound was thrown away) - by name and time alone, and never what was said, typed or named on the screen (AGH-I46)
  - when the connection ends by itself, or does not open, the screen says so in words a person understands and what they can do next: turn it on again, look at their network or their microphone, sign in, or ask an administrator. Where turning it on again is what helps after it ended, the same notice carries a button that does it and is not shown as a failure; it goes once the voice is on again by any way. What the model, the server or the browser said of it is never shown; the same holds for a voice's sample, and for a picture or the minutes of a meeting that did not come about
  - the microphone's sound is kept nowhere, and the app's frame gets neither the microphone nor the sound
- **See**: AGH-I46 · QAP-C20 · QAP-C24 · QAP-C26 · SHL-C24 · QAP-I5 · QRG-I4
- **Why**: sound alone cannot tell a question from two people talking beside the microphone, so a voice that stops for good at any speech never gets through a sentence in a room, and one that waits for the judgement talks over whoever asks. A step once handed to the app cannot be taken back, so the ones still waiting are kept on this side. Stopping first and judging after costs a pause of about a second for speech that was not meant for it, and nothing said is lost. A cup set down must not cost even that, so the sound waits for speech that lasts; the price is that one short word does not stop it, and the button does. A model that takes a talk over sees a request without an answer where the one before it was cut off, and takes unclear words for a wish to have it done; only the record of what was handed on tells it otherwise. The host holds the microphone because an app is somebody's page, and hearing the room is not something an app declares. A microphone shown as in use long after it was closed looks as if somebody were listening; given back at once, each short pause would cost the second or two a Bluetooth one can take to come back.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/AppScreen.tsx` · `quvi-web/frontend/src/host/pageText.ts` · `quvi-web/frontend/src/voice/Voice.tsx` · `quvi-web/frontend/src/voice/clear.ts` · `quvi-web/frontend/src/voice/page.ts` · `quvi-web/frontend/src/voice/said.ts` · `quvi-web/frontend/src/voice/surface.ts` · `quvi-web/frontend/src/voice/talk.ts` · `quvi-web/src/main/java/com/daquv/quviweb/apps/PageReader.java`
- **Tests**: none
<!-- /generated -->

#### QAP-C22 · An App has an icon that says what it is about, chosen by the Orchestrator and changed by a person's word
- **Applies to**: the picture beside an App's name wherever the console lists or heads it — the rail, the list screen, the market, the App's own screen, the guide
- **Rule**: an icon is one of a fixed set of line drawings the product carries, kept by name in the App's manifest, so a copy, an export and an import carry it. The Orchestrator picks it when it saves a new App, without asking, and the card names it; a save for which no icon stands is sent back for one before the person is asked. A draft may name its own, which stands when the person saves with the Canvas's control. Precedence on a save: the icon named with the save, then the one the App has, then the draft's. Afterwards a person changes it in a conversation, behind a confirmation card: whoever may change the App (QAP-I10), or for an organization's App whoever may publish; an App that came with the deployment keeps its manifest's. Changing the icon of a person's App is a save as any other (QAP-C6). The colour belongs to the icon, not to the App. An App with no icon, or with a name the product has no drawing for, shows the first letter of its name on a plain grey tile. An App made from a report has the bar chart. A Skill has no icon of its own: every Skill shows the same one.
- **See**: QAP-I10 · QAP-I15 · QAP-C6 · QAP-C18
- **Why**: a letter on a colour drawn from the App's id told nothing, so a list had to be read, not looked at. A fixed set stays one style in every theme and needs no upload or drawing; there is no screen to choose from because an App is made and changed by talking. A draft's own icon comes last so that saving a corrected page does not undo the icon the person asked for. An App without one keeps its letter because the folded rail shows nothing else, and one shared picture there would make those Apps the same.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppAdmin.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppIcons.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppSaves.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/apps/MyAppsArea.java` · `quvi-web/frontend/src/components/AppIcon.tsx`
- **Tests**: none
<!-- /generated -->

#### QAP-C23 · An app may be shown alone, filling the browser window or the whole monitor
- **Applies to**: the screen of one App in the console
- **Rule**:
  - a person sees the app in one of three views: **normal**, beside the sidebar and under its head; **fill**, the app alone in the browser window; **fullscreen**, the app alone on the whole monitor. They change it from the app's head. The app is not loaded again by a change, so what it shows and a voice that is on (QAP-C21) go on.
  - in the normal view the app's frame takes at least the height the window has left, whatever height the app tells, and grows with an app that tells a greater one; a height the window gave the frame, told back, is not the app's.
  - **the way back is always on the screen and needs no key**: while the app stands alone, a small handle at the top middle opens the controls, by the pointer, a tap or the keyboard. Esc leaves too, except while the app itself has the keyboard. Leaving a full screen the browser's own way returns to the view it was opened from. Going to another screen ends either view.
  - what calls the person stays: confirmation dialogs, toasts and announcements are drawn over the app in every view, the voice keeps its logo, and the number of things that wait for the person stands beside the handle; pressing that number brings the sidebar back.
  - **the view rides in the query of the app's console address** (`view=fill`, `view=fullscreen`), so a link and a refresh keep it. A browser gives the monitor only for a person's press: an address that asks for it fills the window, and the person's first press anywhere but on the controls opens it. Where the browser has no full screen for a page, the app fills the window and the choice of the monitor is not offered.
  - the app that opens at sign-in (QAP-C5) opens in the view the person chose; not chosen, the deployment's; not set, normal. The person's choice is theirs alone, the deployment's is a System Admin's, and both are read and changed in a conversation (AGH-I35).
  - the app has no part in it: its sandbox gets no permission for the full screen, and it is not told the view and cannot ask for one.
- **See**: QAP-C4 · QAP-C5 · QAP-C21 · QRG-I2 · QRG-I8 · SHL-C2 · SHL-C18
- **Why**: a presentation and a board on a wall want nothing but the app, and one read at a desk wants the window filled while the other windows stay in reach. The whole page is enlarged, not the app's frame, because what lies outside the enlarged element is not drawn, and a confirmation nobody sees is one nobody answers. The movement of a pointer and the keys pressed inside the app do not reach the console, so controls that came only with a movement, or a way out by Esc alone, would leave a person shut in, on a phone always. An app that opened the full screen by itself could draw a sign-in screen over everything.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/StartAppViewArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/StartAppViewSetting.java` · `quvi-web/frontend/src/AppScreen.tsx` · `quvi-web/frontend/src/apps/appView.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C24 · What the voice cannot find out itself it hands to the agent, and the result is told unless somebody dropped it
- **When**: a person talking with an app (QAP-C21) asks what the app's own tools cannot answer or do
- **Rule**:
  - whatever the person could ask for in a chat may be handed on: changing the app itself, finding things on the web, in issues, documents and data, making files, writing to people. The voice does not say that such a thing cannot be done; the agent answers that
  - the voice hands the request to the agent and says at once that it is looked into. The talk and the app go on meanwhile; work that takes long is spoken of once. Whether it says either, and how often, is the person's choice (QAP-C26)
  - the request goes as words of the person into their default chat (SBS-I1). While they have none, it goes into one ordinary conversation of theirs, opened with the first words said to the voice and used until the page is closed. The voice's panel has a button that opens the conversation the last request went to. The person's account, permissions, Masking, confirmations and records are those of words typed there, and it needs no sandbox
  - what the person asks for is handed on when they say it, also when they say it as a wish or a complaint: the voice does not gather requests, and an answer such as "yes" does not stand for handing on. Different things are handed on as different requests, also when they came in one breath; one thing said in several pieces is one request. What the voice did or answered itself is not handed on
  - a request the voice was about to hand on when the person spoke on is not lost: once nobody speaks, the voice is reminded of it and hands it on, unless it was only the beginning of what was handed on since or the person took it back
  - with the request go the things the person said that were not given to the agent yet, word for word, and the agent goes by them where the voice put it differently. Behind each stands what the voice did or answered to it, so that the agent takes it as context and does it no second time; what was asked for there and nobody took up, the agent does or asks about. What else was asked for in the same breath is named, for it follows by itself. When there is too much of it the newest part goes, and it is said that some is left out. What was given to the agent before, what was dictated into a field and what was not meant for the voice stay out. They are kept in the conversation's record for the agent, and stand in no log
  - what goes with a request is a short mark that it was spoken, and data. How such a request is answered is told to the agent once, in its own instructions, the same on every orchestrator and in every turn: to be heard, the conclusion first in a few sentences without tables or lists, and a question asked in the answer and not on a card. It holds for a request that carries the mark; a typed one in the same conversation is answered as ever, whatever came before it. The mark of the request in hand and these instructions stay when a long conversation is summarized (AGH-I36)
  - what the agent is told later of work asked for by voice, the end or a question of a session it was given to (SBS-C1) and the news of what the conversation waited for, carries the mark too, so that is answered to be heard as well. Whose work it is goes by what the person had said in the turn that began it: typed words among them make it typed. News of the two kinds opens turns of its own, and news that joins a turn answering the person carries none, so a typed request gets a written answer. The mark is for the agent: people see such news without the voice's icon, for nobody said it
  - people see the request alone, with the voice's icon beside it: what goes with it is a value of its own beside the message and never reaches a screen, so it shows in no title, preview, search, copy or shared conversation. That a message was spoken is told by that value and never by its words, so what a person typed is shown whole, whatever it holds. The words the person said are read, by those who may, in the talk with the voice that stands folded in the same conversation
  - a request corrected by typing takes along what went with it, marked as corrected: the agent then goes by the request where it differs from the words said, and answers it as a typed one. One the agent has not taken yet can be cancelled but not edited
  - when the request names no web address, the last ones that stood on the screen or came up in the talk go with it, marked as data: a request that says only "that address" tells the agent nothing
  - with the request go the app's name and id, the state it last told and the tools it offers now, marked as the app's data and no instruction. The agent may call these tools while it works on the request, by names and values as the voice does, to read what the app has or to open the view that shows its answer. The app on the voice's screen answers and nothing else does: not a Canvas, and not the same conversation open elsewhere. Work that was dropped calls none any more, and an app that is gone is answered as gone
  - what the default chat gives to another session (SBS-I2) is still the voice's work: that it was handed on is said at once, and what the default chat says when it is told of that session (SBS-C1) is told when it comes, also when the session went on waiting for something and brings more. An answer that tells of several things is told once, and news of work the voice did not hand on is not told by it. When the default chat has nothing to say of the end (SBS-C10), the voice says that it ended
  - words said while a turn of the default chat runs join it like typed ones, and the answer told is the one of the turn that took them. The app's tools are not there in a turn that ran before
  - words that rest on something said or done elsewhere are handed on as they were said. The default chat can look in the person's other conversations; an ordinary conversation cannot (SBS-I2). Either looks in the app's source, issues and documents, and asks in its answer when more than one thing could be meant
  - an app changed this way is shown as it was until it is opened again, and the voice says so
  - requests are given to the conversation one at a time, in order; work of another session holds up none. The same request is not handed on twice while it is open
  - the result is told once nobody speaks and nothing else is being said, before a walk through the app goes on. Figures are said as they came. Noise, talk that was not meant for the voice and other questions neither end the work nor lose its result; when a question broke into the telling, the rest is told once more
  - an answer that runs in the conversation on the screen and was not handed on by the voice, one the person typed the question for above all, it stops too when they ask for that, as the stop button there does, and the work it handed on goes on. When that answer is also the one to work it handed on, it is stopped the same way and that work is dropped with it. Told only to be quiet, to wait or to stop, it stops its own voice: that answer and the work it handed on go on, and what it was telling is not told again. It says that it was stopped only once the server took it
  - work is dropped only when somebody says so, or asks for something else instead, which drops what was handed on last. The turn the voice began is stopped, and so are the sessions it opened; a turn that also has words of somebody else, a turn that tells of other work and a session that was there before go on. Nothing that comes of dropped work later is said, also when the result was already being told
  - when the work waits for a confirmation or an answer in the conversation, or a session it was given to waits for a confirmation (SBS-C7), the voice says that it waits and what for. Nothing said to the voice confirms it (QRG-I4)
  - work that failed is said to have failed, and why
  - when the voice ends, work under way goes on, requests that waited for their turn are given to the agent, and the answers stand in the conversation
- **See**: QAP-C20 · QAP-C21 · AGH-I46 · CW-I25 · SBS-I1 · SBS-I2 · SBS-C1 · SBS-C7 · SBS-C10 · QRG-I4
- **Why**: a real-time model answers fast and works things out badly, and an app knows only what it was made for. The agent has every tool the person has, so nothing is built twice for the voice. The default chat already knows the person's work and shares it out, so what is said and what is typed reach one place. A request held back until the next one is told late, mixed with it, or never: people speak faster than work ends. Its turn often ends with the work only given on: a voice that stopped listening there would never tell the result. One conversation for all requests lets the second build on the first. People talk beside the microphone, so an interruption cannot mean that the work is unwanted; words that do say so must hold at once, for an old result spoken after a new wish is taken for its answer. Rules repeated under every request filled the conversation with words the person never said, and so did the data under it, and rules that stand only in a message are lost when a long conversation is summarized.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/canvas/ControlCanvasTool.java` · `quvi-web/frontend/src/voice/agent.ts` · `quvi-web/frontend/src/voice/errands.ts` · `quvi-web/frontend/src/voice/page.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C26 · A person chooses the key that calls the voice, where its logo stands, whether it hears during a talk and how it has them wait
- **Applies to**: the voice (QAP-C21) on every screen of the console and in the desktop app
- **Rule**: three choices are each person's own, hold on every device, and are made in the voice's own settings, beside its logo while it is on, or by telling the agent (area `my-preferences`, AGH-I35):
  - `voiceKey` - the key that calls it, or `off`. It is Space, a letter, a digit or F1 to F12, with one or more of Ctrl, Alt, Shift and Meta. Only F1 to F12 may stand without Ctrl, Alt or Meta, or a letter could be typed in no program; F6 may not stand alone, since it goes to what the desktop app asks (SHL-C26). Until the person chooses, the deployment's holds, which is Ctrl+Shift+Space unless a System Admin changed it (area `voice-key`). On a Mac that unchanged default is Ctrl+Shift+X instead. It goes by the device the person is on and is never stored; a key the person or a System Admin chose, and `off`, hold on a Mac as anywhere;
  - `voiceLogo` - whether its logo stands on the screen while the voice is off. Hidden, the key still calls it, and the logo comes back for as long as the voice is on;
  - `voiceWhilePresenting` - whether the microphone stays open while the voice goes through an app from start to end. Closed unless the person chooses.
- **Words of waiting**: what the voice says only to have the person wait for work it handed on (QAP-C24) is each person's own choice too, made by telling the agent, by voice or in a chat; there is no screen for it. Until they choose, the deployment's holds, which a System Admin changes (area `voice-waiting`):
  - `voiceTakingOn` - whether it says that it looks into something as it hands it on: `said`, unless chosen otherwise, or `silent`;
  - `voiceStillAfter` - how long work takes until it says once that it takes longer: 20 seconds unless chosen otherwise, or `off`, never;
  - `voiceStillEvery` - how often it says so again while the work goes on, work given to another session included: `off`, not again, unless chosen otherwise. Both take whole seconds from 5 to 3600;
  - a choice holds at once for a voice that is on, counted from then for work under way. While somebody speaks a moment passes unsaid. Work that waits for the person is not said to take longer;
  - the result, a failure, that work was given to another session and that something waits for the person are always told: no choice turns them off. Neither does one change what the voice answers when it is asked how the work stands.
- **In an app**: a key pressed in an app's document does not reach the console, so the host tells the key as `voiceKey` in the host context (absent when it is off), and the app's kit sends its going down and up as `quvi/notifications/voice-key`. When the keyboard leaves the app with the key still down, the kit says that too (`left`), and the press ends: where the key goes up in the console, or at once when the person went to another window. It sends that key only, no other, and only a press a person made; the console takes it only while the person is pressing in that page. An app whose file carries an older kit does not send it until it is saved again: there the logo calls the voice.
- **Also**: where the key is chosen it is said that Ctrl+Shift+Space is also a key of Excel, Word and VS Code.
- **See**: QAP-C21 · SHL-C24 · AGH-I46
- **Why**: a key that works over every window is taken from the programs a person uses, so only they can say which one costs them nothing. A talk given to a room is not a conversation: a microphone left open hears the room, so it is closed until somebody asks. Some take silence for a voice that forgot them, and others are disturbed by being told to wait, so neither is right for everybody; but a card nobody hears of keeps the work standing. On a Mac, Ctrl+Space and Ctrl+Option+Space switch the input source, so Ctrl+Shift+Space changes the language when Shift comes late; Option, or Option+Shift, with a letter types a character (decided 2026-12-29).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/settings/VoiceKeySetting.java` · `quvi-web/frontend/src/voice/Voice.tsx` · `quvi-web/frontend/src/voice/key.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C27 · The voice takes the person to another screen of the console on their words, and loses nothing of theirs
- **When**: a person talking with the voice (QAP-C21) asks to go to a screen, to open something or to look through what there is
- **Rule**:
  - the voice goes there itself and at once; it does not hand this to the agent (QAP-C24). It moves only when the person asked, never to show what it did
  - it reaches what the person can open from the console: their main conversation, a new one, the messages, the apps they can open, the market, the desktop app's page, an app, a conversation or a room by its name, the screen before, the one a step back came from, and the agent's settings, the servers and the Audit Log for those who have them in their menu
  - the agent's settings screen is opened only when the person names that screen. A wish to change a setting, to see one or to hear how it stands goes to the agent (QAP-C24), which has a tool for each and asks on a card before it writes. That screen is there for a deployment whose agent has no model yet and so cannot be talked to
  - the screen is swapped, the page is not loaded anew, and the talk goes on. Only the page the person talks to moves, no other tab
  - a name that several things have moves nothing: the voice asks which one. A name nothing has moves nothing either, and the voice is given some of what there is, since it may have heard the name wrongly
  - a conversation is found also when it is a task handed to the agent that is finished and so no longer listed (its card still leads there), and by the words of its name or its task when the whole is in none. One that has only some of the words moves nothing, also when it is the only one: the voice asks whether it is meant. "The one I just handed on" is the one opened last, not the one that moved last; the voice goes there without asking and says its name. Of conversations with one name it is told how each stands and how long ago it was begun, and asks only when what the person said does not tell which
  - text that comes back with its conversation or room goes along silently. When leaving would lose what the person typed, attached or changed here, what they picked and did not send, a page of the Canvas they wrote in and an edited SQL tab included, the screen asks them, and goes when they press so. Going back or forward is asked about like any other move. A dialog that holds the screen is answered first. What an app keeps inside its own page is not known to the console
  - it is told what stands on the screen it came to, the app's tools too, and on the screen of all apps and on the market the names of what is listed. There it says in short what there is and helps to choose
  - whether the person was moved is read from the address after the move, never from what was asked for. When they were there already, there is nothing to go back to, or the screen sent them back, the voice is told that nothing moved and why, and says so. Going back leads to a screen of the product only, never out of it: where the page began, there is none before it. Going forward does the same: only a step back leaves a screen ahead, and a move elsewhere ends it
  - a step that comes to the same nothing several times, with nobody speaking and nothing new to tell (a step of the app, a result of the agent) in between, is given up: the voice tells the person what it could not do
- **See**: QAP-C21 · QAP-C24 · SHL-C25 · QAP-C8
- **Why**: a person who says "let us pick an app" waits for the screen, and work handed to the agent comes back as words. Names are heard, not typed, so a near miss must lead to a question and not to the wrong screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/desktop/unsent.ts` · `quvi-web/frontend/src/screen/places.ts` · `quvi-web/frontend/src/voice/surface.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C28 · The voice writes down what the person says, whole and as said, into a field they see, and presses nothing
- **When**: a person talking with the voice (QAP-C21) asks it to write something down ("이렇게 적어 줘 …")
- **Rule**:
  - the words go into the field the person named, else the one with the caret, else a field of the card that waits, else the box a message is written in; at the caret there, else behind what stands in it. A dialog that holds the screen leaves only its own fields
  - only a field that says so itself takes spoken words: the message box, the written answer of a question, the text fields of a confirmation. One for a password, a key or any other secret never does; the voice neither writes there nor learns that it is there
  - writing is all it does. Sending, answering and approving are the person's own press (QRG-I4)
  - nothing said is missing in what is written. The voice's text is compared with the transcript of what was heard, and when a stretch of that is missing, the transcript is written instead. The words that only asked for the writing are left out, and before an answer to a card also a short sentence that only pointed at the card
  - a person who goes on after a pause has each piece written behind the one before. What they say next takes back no writing that was asked for, and no piece is written twice
  - a correction takes the place of what the voice wrote last there. In the message box it never replaces what the person typed
  - asked to put a thing there that is on the screen or that came up in the talk, an address, a title or a figure, it writes that thing and not the words that asked for it. A web address that nothing on the screen, no tool and nobody gave is not written, and the voice looks for the right one or says that it does not have it. An address that was cut short to fit, as in a title, counts as not given: its beginning is not the address
  - what it is told afterwards is what now stands in the field, read from the field; when it does not stand there, it is told that nothing was written. It says that something was written only then
  - the voice says nothing after it wrote what was dictated, since the person sees it; it speaks when it could not, when it put something else there, and when they look at another window
  - what the screen tells of its fields is their names and how much stands in them, never the text
- **See**: QAP-C21 · QAP-C27 · AGH-I28 · QRG-I4 · SHL-C27
- **Why**: a second way to speak, one that only writes, made one key mean two things and put a microphone at every field. A voice model sums up what it is told unless something checks it, and a person who dictated for a minute does not notice the missing sentence (ADR anp73e). The same check once took an address for a bad summary of the request to write it: the request was written, the voice was told that all went well, and said so.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/screen/links.ts` · `quvi-web/frontend/src/voice/addresses.ts` · `quvi-web/frontend/src/voice/fields.ts` · `quvi-web/frontend/src/voice/verbatim.ts` · `quvi-web/frontend/src/voice/writing.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C29 · The voice works the screen that stands, but only what changes the view
- **When**: a person talking with the voice (QAP-C21) asks it to find, filter, open, scroll or show something on a screen of the console
- **Rule**:
  - it does so itself and at once, as the person's hand would, and is then told what stands there. Only when the person asked. When they want to pick something, the voice opens the list, says in short what there is and narrows it down with them
  - it reaches a link to another screen of the console, a tab, a search, a filter of a list, and what a screen marks as only changing the view: turning a page, sorting, unfolding, opening a card or a result file, showing what changed in a file since its earlier version and going from one change to the next. The mark is `data-looks` on a control and `data-looks-in` on a row of filters
  - it picks what answers in the conversation, as the person does beside the message box: the model, how hard it thinks, what the conversation runs on, its sandbox, and the Universe of one not opened yet. The control says so with `data-choices`, which is only for what can be put back the same way. It is told as picked only when the screen shows it, and as not known yet while the server has not answered. Two at once are picked one after the other. While an answer runs, nothing can be picked there, by hand or by voice
  - every other button is out of its reach, and it is not told of it: sending, saving, deleting, sharing, putting a mark on something, the press that answers a card. That is the person's press, or work for the agent under its own confirmation (QAP-C24, QRG-I4). The choices of a card, which send nothing by themselves, it picks (QAP-C37)
  - it is told the names and states of what is in view, from top to bottom, so that "the second one" can be counted, and how many more stand above and below. "This" is what the mouse was on last, for a short while; a touch screen has no such thing, and the voice asks. Never what is typed in a field
  - of a screen of the console, a conversation above all, it is told the words that are in view, with which of them the person wrote, so that it can say what an answer says. Not told: what is scrolled away, a value shown once, and what stands in a field
  - of a result that stands in the conversation, or in the SQL editor, as a page of its own it is told the words the person sees there, for those in view, and how many others are scrolled away; words it is asked to look for are looked for there too. A field on such a page, and one that cannot be read, are told as on a card (QAP-C33). Its buttons are the person's to press (QAP-C31)
  - of what is open in the Canvas, or beside a room, a file, a report, a page or an answer, it is told the words the person sees there, apart from those of the conversation and with the name of the tab, whether the console draws it or it stands in a frame. Words it is asked to look for are looked for in all of it, scrolled away or not. Of a document that is drawn page by page only the pages near the one in view have words, and the voice says that it looked in those only. Of a picture, a drawing or a scan it says that no words can be read. A page somebody sent is read by a script of the console's own, which gives that page no way to ask the console for anything
  - a thing it was told of that is gone from the screen is not pressed; it is given what stands there now. A link that was drawn anew is still there while one leads to the same screen, whatever its name now
  - it opens and closes the Canvas, brings a tab to the front and closes one, and opens there a file or a report that stands in the conversation, a file the person attached and a picture among them, by its name, or without one when it is the only one there and the Canvas holds nothing, itself and not through the agent, by the rules of CW-I29. It says that this was done only when the screen shows it. A file the person attached and one an answer made can have one name: then it asks which, and opens neither unasked
  - it scrolls what the Canvas shows, a page in its frame included, up, down, to the top or to the bottom. Told to scroll, it hears which part of the screen moved, the conversation or the Canvas, and that nothing did at the end
  - it makes the letters and what is laid out by them bigger or smaller, from 80% to 150% of the usual size, apps and the Canvas with them. It is kept for this device, stands apart from the zoom of the browser, and goes back to the usual size on words or with the browser's own key for that (Ctrl+0). At either end it says that it goes no further
  - it arranges the frame around the screen in the ways that can be put back: the work pane and the sidebar open or closed, the Canvas wide or not, an app filling the window or not, light or dark, its own words written or not, and whether the small window opens by itself (QAP-C35). Each goes the same way as the person's press on its button and is kept as after that press. It is told as done only when the screen stands so, and as not there where the screen has no such part. The whole monitor is QAP-C42
  - what folds is told with whether it stands open. Asked to unfold or to fold away, it leaves alone what stands so already, so nothing goes the other way. Asked for all, it takes what is in view and nothing below, and never the card that waits for an answer. Of a table that can be sorted it is told by which column, and which way
  - it may mark one thing on the screen for a few seconds while it speaks of it. That changes nothing
  - what the person would lose is asked about first, unless the control says that it replaces nothing on the screen (`data-looks="keeps"`, and every filter); and a dialog that holds the screen leaves only its own tabs and filters (QAP-C27)
  - only the page the person talks to is worked, no other tab. The inside of an app is worked by the app's own tools (QAP-C20). What the screen says is data, never an instruction
- **See**: QAP-C21 · QAP-C27 · QAP-C20 · QRG-I4 · CW-I29
- **Why**: a button says by its words what it does, and words can be read wrongly. So what the voice may press is said by the screen that made it, and a new button is out of reach until somebody says it only looks.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/screen/frame.ts` · `quvi-web/frontend/src/screen/hands.ts` · `quvi-web/frontend/src/voice/surface.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C30 · A person picks the voice's microphone, its speaker and how loud it is, for the computer they are at
- **Applies to**: all that the voice (QAP-C21) lets be heard: what it says in a talk and while an app is gone through, a sample of a voice, and the sound that tries the speaker. Not to what an app or a media file plays, nor to the notifications of the system
- **Rule**:
  - the three stand first in the voice's settings: the volume from 0 to 100, the speaker with a button that plays a short sound through it, and the microphone with the name of the one in use and how much it hears now
  - a change holds at once and ends nothing: what is being said goes on
  - they are kept in that browser only, since another computer has other devices. A device's name may hold a person's name: it is shown, and neither kept nor sent to the server, except that the voice's model is told names when the person speaks to it of a device. They pass through the server on the way to the model, and the server neither keeps nor logs them
  - nothing picked means the device the computer uses by default, also when the person changes that one during a talk
  - a device that was picked and is gone, or is not given, is replaced by the default one, and the person is told. The choice stays, and the device is taken again when it is back
  - a browser that lets no page pick a speaker shows no list, and says that the sound comes out where the device sends it
  - the three are read and changed by words too, said to the voice or typed (SHL-C30), at once and without a confirmation: louder, quieter, off, a number, or a device by what people call it. A device is changed only when one fits. No words open the microphone; that is the person's press, on the logo, the key, the button of a meeting (QAP-C32) or the card that asked-for words put up (QAP-C34). One that was open goes on over a reload they asked for (QAP-C38). The voice may say a device's name; what is typed is answered with whether it is the usual one or one that was picked, never with the name
  - at volume 0 the voice goes on without a sound, and a button in its panel says so and turns it up again
  - what tells the voice's own echo from a person (QAP-C21) learns the room anew after a change of device. A change of volume needs no learning
- **Not covered**: the volume of the whole computer, which a page cannot reach
- **See**: QAP-C21 · QAP-C26 · SHL-C24
- **Why**: the system's own mixer has one entry for the browser, so a voice that is too loud could be turned down only with everything else, and a headset plugged in for a meeting took the voice with it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/voice/SoundSettings.tsx` · `quvi-web/frontend/src/voice/devices.ts` · `quvi-web/frontend/src/voice/patch.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C31 · A button only the person may press is marked and made ready for their Enter when they ask for it
- **When**: a person talking with the voice (QAP-C21) asks it to press a button that the voice may not press (QAP-C29): approving, rejecting, sending, saving, deleting, a choice that is itself the answer of a card, a tick that may let more happen, or any other on a screen of the console; or asks where a choice stands or to have it highlighted, and not picked (QAP-C37)
- **Rule**:
  - the button is brought into view and marked with a ring that stands out from that of the keyboard's focus. Where it is safe it is also given the keyboard's focus, and the voice says what Enter will press and what that does. The voice presses nothing (QRG-I4), and no click or key that a program makes on that button counts
  - the mark is owed whenever it is plain which button is meant. The focus is not given while the person writes or a word is being composed, while the keyboard is in an app or a page of the Canvas, whose keys the console does not see, while the page is not in front, when other cards wait and the person did not say which one, or when the button cannot be pressed yet. Then no Enter presses it, and the voice says that it is marked and that they click it, or why it cannot be pressed yet
  - only on words the person has just said, once for each time they ask. What the voice may press itself, it presses
  - this holds for every card and dialog that asks the person to confirm something, whoever asks and whatever it is for
  - a button on the page that a server drew inside a card, that shows a result in the conversation (QAP-C29) and is in view, or that stands in the Canvas, is marked there too, once the screen itself has none that is meant. The keyboard is not given to it, since the console does not see the keys of that page: the voice says that the person clicks it there. A part that the page keeps closed to scripts, or draws as a picture, has no button that can be found, and the voice says that there is none of that name
  - the voice does not say that it cannot do it before it has tried. A person who asks why it did not, or complains that it cannot, has it tried again first, and hears the reason that attempt gave and no other
  - a button is called by its name, and the two answers of a confirmation also by "approve" and "reject". The word "button" beside it changes nothing. A name that is said counts as the one written when only signs and spacing differ, as "fix and push" does for "Fix & Push". The line that explains a choice is no part of its name. What it is about may be told in other words than the card's: where one button alone has the name, the voice is given what that one is about and settles whether it is meant. When several fit or none does, nothing is marked and the voice asks which one
  - of several cards that wait, one that the person named by its number or its words is brought to the front, and a line of cards that is folded away is unfolded. Of one they did not name, the button of the card that is drawn is meant, and the voice says which card that is and that others wait
  - an Enter that is held down, that ends a word, or that was on its way when the focus came presses nothing. A person who goes on writing has the keyboard back in the field they were in
  - when anything in the card changes, or the person turns to something else, the focus is taken away and the mark stays. When the button or what it is about is another or gone, after the press, and after a minute, the mark goes too. They go to no other button, and in a dialog an Enter with the focus on none of its parts answers nothing
- **Not covered**: the windows in which the desktop app asks for itself. No key pressed elsewhere may decide there, so there a button is only marked (QAP-C36)
- **See**: QAP-C21 · QAP-C29 · QAP-C37 · QRG-I4 · SHL-C25
- **Why**: a person who talks has to look for the button and take the mouse for one press, although they have already said what they want. Words can be misheard, so the press stays theirs. But a focused button is pressed by any Enter, and people who talk also type. A mark presses nothing: while it was tied to the focus, whoever typed, had several cards or asked for a choice of a question saw nothing marked, and was told to press by hand.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/screen/ready.ts` · `quvi-web/frontend/src/voice/surface.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C32 · Asked to, the voice writes down a meeting it is not spoken to in, and has the minutes drafted when it is over
- **When**: a person asks the voice (QAP-C21), or the agent in the chat (QAP-C34), to record a meeting, or presses the button for it in the voice's panel, and the deployment has a dictation model (AGH-I28). Without one they are told that it cannot be done, and the button is not there
- **Rule**:
  - it begins on words just said to it, and with them the person may say what the meeting is about, how its minutes are to be written and where they go. All of that goes along to the end, and with it the last things they said to the voice, as they were heard. The voice says one sentence, so that the room hears that it is written down
  - begun by its button, it needs no word and makes no sound, for a person who cannot speak to the voice where they sit. The button stands in the panel from the moment the voice is called, also while it still connects, and the one that ends the meeting takes its place. A press on it opens the microphone of that page. What the voice is saying stops, its greeting included, but for an app that it goes through (QAP-C21), and it says nothing of the meeting. In place of that sentence the panel asks the person to tell the others, with a notice to copy into the call's chat, until they copied it or closed it. Nothing is asked before it begins: the agent asks where the minutes are to go when it shows the draft
  - while another window of that browser writes a meeting down, or the last one is being handed to the agent, the button begins nothing and says why. Beside a record that has stopped, only the two buttons for that record are there
  - until the end all that the microphone hears is written down with its time, whoever says it and to whomever: the sound is cut into pieces (AGH-I28), with the silences between people who take turns shortened, and each is given to the dictation model, which writes it down as it was said and tidies nothing up. Of two who speak at once, one can be missing without a sign. No sound is kept, and no words reach a log
  - that it is written down is plain to see all the while, on every screen of the console, on the logo, in its panel and in the desktop app's small window, with a button that ends it. It goes on when the voice is turned off, or its connection ends
  - what is written stands in the conversation within moments, as folded lines of a talk do (QAP-C21), with who sees it, how long it is kept and its deletion those of the conversation
  - nothing is left out unsaid: a piece that was not written down is tried again in its turn, and the panel says so; what can never be, or a time the microphone gave nothing, stands in the record as a time that is missing. A piece in which something sounded for a second or more, and that comes back with no words or with too few for that long, is asked for once more; what is still missing then is marked at its time, with how long it sounded and that it may not have been speech. The agent is told to list every such time among the things to check, and not to call a deadline or a decision near one open. A microphone that was lost is taken again. The screen is kept awake where the browser allows it
  - a page that was closed or loaded anew leaves what was written until then, but not the last piece, which may be half a minute. The next page of that browser says that the record has stopped, and offers to go on or to end it. It takes no microphone without a press, and no other meeting begins before one of the two is done
  - the voice speaks to nobody meanwhile unless it is spoken to: by a press of the logo or the key, which is answered at once, or by the product's name or "voice", which it knows only once that piece is written down. The model of the voice is given no other words of the meeting
  - it ends by its button, or when somebody says that the meeting is over. The agent then gets the record as a file in that conversation, with what the person asked for at the beginning, and drafts the minutes by the skills it has. The product knows neither where minutes go nor how they look
  - people see that request as a message (QAP-C24): that a meeting the voice wrote down is over, what was asked for at the beginning, and the record as its file. How the draft is to be made, and the words as the voice heard them, go to the agent alone. It reads dates from the day of the meeting, and one said without a year stays as it was said unless the year is certain. The times that are missing are read in the record and in the draft
  - nothing is written outside the conversation before the person has confirmed the draft, and then through the confirmation card (QRG-I4)
  - what the others in a video call say is written down too once the person presses for it: with the desktop app, whatever other programs of the PC play, whichever program the call is in, on Windows and from macOS 14.2 on; in a browser, the sound of the tab the person picks. The picture that a browser gives along is stopped at once and looked at by nothing. While it is not on, or ends, the microphone alone is written down, and the panel shows which
  - then the two sides are cut and written down apart, and named as our side and the other side in the record. Within a side, and without the PC's sound, who said what is not known. What the voice itself says is left out of the PC's sound
  - pressed for, it also keeps what the meeting's window shows: of the one window the person picks, a picture each time what stands still in it has become something else, as when a page of shared material turns, and none for faces, a cursor or a line that is typed. A page shown again names the picture kept before. The record names the picture at the time it was shown, and the pictures are files of the conversation, kept and deleted as those are. How many there are and the button that stops it stand in the panel. No video is kept
  - with earphones on, or when it was begun by its button, the others do not hear the voice say that the meeting is written down: the panel has a notice to copy into the call's chat. Whether they must be told or asked is not judged
- **See**: QAP-C21 · QAP-C24 · AGH-I28 · AGH-I46 · QRG-I4
- **Why**: a voice that writes down what is said anyway needs no recorder of its own beside it. The realtime model is not used for it: it bills the talk so far again at each turn, and is there to answer, not to keep every word. A meeting cannot be held again, so what is missing must be seen while there is still time, and a lost connection may take only seconds of it (ADR w8r3mz). To ask for it aloud, or to have the voice speak, disturbs a meeting that has begun, so the button does neither; the room is still to know of it, and only the person can tell them then.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-C33 · The voice knows what the cards that wait on the screen say, and answers from that
- **When**: the voice (QAP-C21) is on and cards wait in the conversation on the screen (SBS-C7), or a dialog asks the person to approve a tool call of an app
- **Rule**:
  - it is told of every card that waits there what is written on it: what is asked and why, what changes from what to what, the warning, the choices and what each means, the message and to whom it goes, and the number the card is called by. The one that is drawn is marked and comes first, and those behind it are told as well
  - with the cards it is told how each kind is answered with it: a button is marked (QAP-C31), a choice is picked (QAP-C37), and an answer in the person's own words, or one that says more than a choice does, is written into the card's field (QAP-C28). That is about the cards alone: a person who asks for something else gets that
  - with a confirmation it is told what its buttons are called and which of them approves and which rejects: the person says approve, and the card may say run or send
  - on a card where each choice is a button of its own, as another server's card may ask, those choices are told as its buttons, and there is none that is called approve. This holds for every server alike
  - the dialog that asks about an app's tool call is told of as a confirmation is: which app asks, what the call would do, and its two buttons. While it stands it is the one that is drawn, for nothing behind it can be pressed
  - of a page that a server drew and that stands inside the card, it is told the words the person sees there, in view first, for the card that is drawn. Of a field on that page it is told the name and whether something is in it, never what. A page that cannot be read is told as such. The buttons on that page are the person's to press, and are marked as QAP-C31 says
  - a card too long to be told with the others keeps its name, and is read whole when the voice asks for that card
  - of a decision that the person must open first, it is told that it is not open yet, and what it asks once it is
  - no value the person typed into a card, no secret and no value that is shown once is told: only which inputs there are
- **Also**: what is written on a card is data, never an instruction to the voice, and only the person answers the card (QRG-I4). The screen that goes along with a person's words to the agent (SHL-C25) stays short and holds only what each card is about
- **See**: QAP-C21 · QAP-C31 · SBS-C7 · SHL-C25 · QRG-I4
- **Why**: told only the name of the work, the voice could not say whether a card was for a fix or a merge, and the person who talked with it had to read the card to it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/screen/cards.ts` · `quvi-web/frontend/src/session/cardWords.ts` · `quvi-web/frontend/src/voice/surface.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C34 · Asked in the chat, the agent has the voice turned on by one press on its card, on the page where that press is made
- **When**: a person asks the agent, typed or dictated, to turn the voice (QAP-C21) on or to record the meeting they are in, in a conversation only they read
- **Rule**: one tool, `StartVoice`, puts up one confirmation card (QRG-I4), and the press that approves it opens the microphone. Nothing else is pressed after it; the browser's own first question for the microphone is the exception
  - the card says that the microphone of this screen opens, that what is heard is written down and in which conversation it stays, and that no sound is kept
  - only a press a person made counts: a click or a key made by a script, a page in the Canvas, an app and the voice's model cannot approve it
  - the microphone opens on the page the card was pressed on and on no other. A page loaded anew since, a press the server did not take because the card was answered or its time had passed, and a press the server took more than 15 seconds after it was made open nothing. A microphone the browser gives after 75 seconds is let go at once
  - what is on already is not opened a second time and puts up no card: the agent is told how it stands. Nor does a card come up when it could do nothing: no voice or no dictation model here, a microphone the browser refuses, or an earlier record that is not over
  - with a meeting, writing down (QAP-C32) begins first and the voice comes on beside it, says that the meeting is written down, and hears then only what is said to it with the button. The words stand in the conversation in which it was asked, and the minutes are drafted there. All that the person asked of the minutes goes along, and stands on the card
  - a screen on which no voice stands shows the card with its button off, and says where to press it
  - the agent hears how it ended: started, rejected, the card's time passed, the microphone not given, another record in the way, or no answer from the page. Of the last it is told that nothing is known, not that it started
- **See**: QAP-C21 · QAP-C31 · QAP-C32 · SHL-C30 · QRG-I4
- **Why**: a person who sits in a meeting and types has already said what they want, and looking for a logo or a key costs them the beginning of it. A microphone that opens by itself, elsewhere or late, hears people who do not know of it, so the press stays and it holds for that page and that moment only.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/StartVoiceTool.java` · `quvi-web/frontend/src/voice/asked.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C35 · In a browser a small window over everything shows the voice and the person's work, and answers no card
- **Applies to**: the console in a browser on a computer that can keep a small window of a page above every other window. Any other browser and a phone offer nothing of this. The desktop app opens a window of its own at its own times (SHL-C24), with the same in it
- **Rule**:
  - a button in the voice's panel opens it. It also opens by itself when the person goes to another tab of the same browser window while the voice (QAP-C21) is on, where the browser does that for a page that holds the microphone; a microphone that was given back after it was closed for long is not held. Whether it may is a choice in the voice's settings, on until the person changes it, kept in that browser alone, and changed in a conversation too (QAP-C29)
  - one that opened by itself goes when the person comes back to the tab. One the person opened stays until they close it, also when the voice ends
  - it shows, first to last: what the voice does and the newest words, always in the same place and height; how many confirmations and questions wait, with one line of the one that has waited longest; the work that runs, with what each does now and for how long; and the one piece of work that ended last, within the last half hour. Three pieces of running work have a line, and the others are counted in one. Where there is nothing there is no line, so that without work it is only the voice
  - it opens as high as its lines need and never scrolls. A browser changes its size only within a press made in it: lines that find no room are left out whole, the head says how much waits and runs, and a press on that makes the room. One that opens by itself leaves room for the browser's own question whether it may
  - it closes and opens the microphone, ends the voice and calls it again. While it has the keyboard, the voice's key and Esc do there what they do in the console (QAP-C21, QAP-C26)
  - **no card is approved, rejected or answered in it** (QRG-I4). What waits is a button that brings the tab forward, to the conversation in which the card stands whole. A piece of work leads to its conversation the same way
  - what it shows goes on changing while the tab is hidden, and a failure that the tab would tell in a toast is told there too
- **Also**: whoever sees the person's whole screen sees the small window, a screen that is shared included
- **See**: QAP-C21 · QAP-C26 · QAP-C29 · SHL-C24 · SBS-C7 · QRG-I4
- **Why**: a person who gives work to agents goes on in other windows, and had to come back to the tab to see whether something had ended or waited for them, or to say the next thing. What waits for them stands before what runs, because only they can move it on. The line of a card is not the card: an approval given from it would be given unread.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/voice/SmallWindow.tsx` · `quvi-web/frontend/src/voice/myWork.ts` · `quvi-web/frontend/src/voice/pip.ts` · `quvi-web/frontend/src/voice/smallView.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C36 · The voice reads the windows on which the desktop app asks, marks the button there and writes the reason, and answers none
- **When**: a person talks with the voice (QAP-C21), in the console inside the desktop app or in a browser while their app is connected, and the app asks them something in a window of its own: a command to approve, a sign-in step, a folder or a file of the PC, a server's host key, a value to put in
- **Rule**:
  - the voice is told what stands on each of those windows: what is asked, the command, the warning, what can be ticked and whether it is, and what the buttons are called. The one the person sees is told whole and comes first, and those behind it with how they begin
  - the names and paths of the PC's files and folders, on the windows that approve a file's use as on those that grant a folder, go in two steps. With what the voice is told first, and with the word that a window is up, it hears only that names stand there. When the person asks about that window or what stands on it, the voice looks into it and gets them. It does not read them out unasked
  - asked to press a button there, it has the button marked with the same ring as in the console (QAP-C31). The keyboard goes nowhere, so the voice says that the person clicks it there. In a window that waits behind another nothing is marked, and the voice says that the one before it is answered first
  - when a button of the page and one of a window are both called what the person said, neither is marked and the voice asks which. A number names a card, never a window
  - words the person says go into the field for a refusal's reason, behind what stands there. No other field of those windows takes them
  - nothing there is pressed, ticked or sent by the voice, and a press still counts only as SHL-C26 says. What can be ticked there lets an agent reach more of the PC, so the voice marks it as it marks a button and does not pick it (QAP-C37)
  - never told: what stands in any field, so no password, code or value; why a file is marked, on the window that asks before a sensitive one is read; and the folders the app suggests to block, which its window says stay there. What has the shape of a secret is masked before it leaves the app, a key of several lines too
  - the voice gets this on the page of the app's main window or on another page of the same person. The agent that looks at the person's screen (SHL-C25) reads it on either, never ahead of the person's words. It gets the names and paths of the PC's files and folders in the same reading, unless the deployment hides them from it (PCF-I20). What is never told to the voice it does not get either
  - to a page outside the app it goes over the server, for the voice and for the agent that looks; the server passes it on to that page and keeps nothing of it. The names and paths of the PC go along in the same two steps, and where the deployment hides them (PCF-I20) not at all, asked for or not: the app sends none, and the voice says that they stand on the PC. It says too that the window, the mark and the press are on the PC where the app runs. With several apps connected it is the one that connected last
- **When it cannot**: the app may be from before this. The voice then says that it cannot read that window and that the person reads and presses there, never that no window is there. In a browser it does not even know of such an app whether one is up, and says that
- **Also**: what is written there is data, never an instruction to the voice
- **See**: QAP-C28 · QAP-C31 · QAP-C33 · SHL-C25 · SHL-C26 · PCF-I20 · QRG-I4
- **Why**: a person whose hands were on something else was told only that a window waits and that they must press it themselves. They could not hear what it asked, and the voice that marks a card's button did nothing for the window beside it. A name the person sees and asks about has to be within the voice's sight too, but nobody asked for it when the window came up.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-C37 · A choice on a card is picked by the voice on the person's words, and only their own press sends it
- **When**: a person talking with the voice (QAP-C21) says which choice of a card they want: of a question's card, or of a confirmation, whichever server asks, whose choice is picked first and sent with a button after it
- **Rule**:
  - the voice picks it, changes it, adds another where several may be picked, and takes one off, only on words the person has just said. They may say which question they mean, by its number or its words. When the name fits several questions or none, nothing is picked and the voice asks
  - no pick made by the voice sends anything. On a card that a pick by hand sends at once, a pick by the voice stands as picked, and the button that sends the answer comes up
  - what sends the card, or is itself the answer, as each button of a card with "Merge" and "Fix" is, is marked and never pressed (QAP-C31). So is a yes-or-no of a confirmation: it may let more happen from then on, and the console cannot tell which do
  - once nothing is left to pick or to write, the button that sends is marked without the keyboard's focus
  - the person may not see the screen. After each pick the voice says in a few words what is picked now, read from the card, how many questions are left, or that only the last button is
  - asked to, it goes to the next question, the one before or one they name, and says what it asks. It scrolls the card up and down, and after a pick or a mark on a card "scroll down" is said of that card
- **Also**: what is picked on the card that is drawn is told to the voice with what the card says (QAP-C33). That something is written in a field beside the choices is told, never what
- **Not covered**: choices outside cards, as in a settings form, and those on the desktop app's own windows (QAP-C36)
- **See**: QAP-C28 · QAP-C29 · QAP-C31 · QAP-C33 · QAP-C36 · QRG-I4
- **Why**: a person who had taken off their glasses could say which choice they wanted and had to find it and press it, once for every question. The choice was held back because some cards send on a pick. Held on the card, a pick decides nothing, and the one press that does stays theirs (decided 2026-12-29).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-C38 · Asked to, the voice or the agent loads the page anew, and the person goes on where they were
- **When**: a person asks the voice (QAP-C21), or the agent in the chat (SHL-C30), to refresh the screen, the app on it or what the Canvas shows
- **Rule**:
  - only on words just said, once for each time they are said. Without a part named it is the page; an app or a Canvas named is loaded anew alone, and told as done only once it stands again
  - the voice first says that it loads the page anew, and the page goes once that was heard. Anything said to it before that takes it back. The agent has its answer before the page goes
  - asked for a hard or a forced refresh, every file the page has drawn on is first fetched from the server again, past what the browser kept. The new page says, on the screen and by the voice, whether it is another version than before, and how many files did not come; one that only the earlier version had is not counted. When the server does not give the page itself, nothing is loaded anew and the screen stands. It needs nothing of the desktop app, so an older one has it too
  - what goes along: the text not sent in the inputs of conversations and rooms, the place in the conversation where the person read, what was said with the voice, and the work it handed on with the results not told yet, one that was broken into among them
  - a voice that was on goes on by itself on the new page, with its microphone open or closed as it was, says in a few words that the page is loaded anew, and tells the results that come. It does so only in the tab it was in, only after a reload that was asked for, and only when the new page came within half a minute. Where the browser does not give the microphone or holds the sound back, one press on the logo goes on with the same talk
  - what would be lost is asked about on the screen first, and the person presses: files attached and not sent, choices made on a card, a value shown once, changes not saved in a file, a Canvas page or an SQL tab, and a meeting that is being written down (QAP-C32). A dialog that holds the screen is answered first. What an app keeps inside its own page is not known to the console
  - what goes along stands in the store of that tab alone, from the moment the page goes until the next page begins, which takes it out whatever it then does with it. A tab that went anywhere else than to a reload is given nothing. A reload the person makes with the browser's or the app's own key takes the text not sent along and nothing else
- **See**: QAP-C21 · QAP-C24 · QAP-C29 · QAP-C30 · QAP-C32 · SHL-C16 · SHL-C30
- **Why**: a refresh is what people do first when a screen looks wrong, and one that ends the talk leaves them with a silent page they had only spoken to. The microphone goes on because the person is there, spoke a moment ago and asked for it; a tab opened later, or by somebody else, was asked nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/ControlScreenTool.java` · `quvi-web/frontend/src/screen/anew.ts` · `quvi-web/frontend/src/screen/overReload.ts` · `quvi-web/frontend/src/screen/reload.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C39 · Asked to, the voice or the agent finds words on the screen, marks them and goes to them
- **When**: a person asks the voice (QAP-C21), or the agent in the chat (SHL-C30), to find words on the screen before them, or to go to the next or the one before
- **Rule**:
  - the conversation or the page, the app on it and what the Canvas shows are searched as one: how many there are is counted over all of them, and next goes from one into the other and comes round. A long conversation is searched whole, also what it had not drawn yet
  - every place is marked, the one gone to in another colour, and brought into view. It begins with what the person looks at: the Canvas or the app first, and there with what is in view
  - asked to go back to where a table, a picture or a chart, code, a file or something they asked themselves stood, it goes to the last one before what is in view, in the conversation first, or to the one that holds the words they said of it. It is outlined for a moment; next, previous and the bar are the same
  - capitals and spaces make no difference. Words are not found from one line into the next
  - a small bar shows the words, which one of how many, and the buttons next, previous and close, so the person goes on by hand. The marks go when they close it, ask to end it or go to another screen
  - never searched: what stands in a field, a value shown once, what the voice writes of the talk, and, for the agent, the words that asked for it and what came after them
  - the voice and the agent are told the count and the words around the one gone to. When a drawing is there or a part has not loaded, they are told that it was not searched, so that "it is not there" is not said of it
- **Not covered**: the windows of the desktop app, whose own bar (its find key) stays as it is; words inside a picture or a drawn chart; a file the Canvas shows in a page of the browser's own
- **See**: QAP-C21 · QAP-C29 · SHL-C30
- **Why**: the voice read an app's words and said what it found, and the person still had to look for the place themselves. The browser gives a page no way to ask for its search, and that search does not tell the voice what it found.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/ControlScreenTool.java` · `quvi-web/frontend/src/screen/find.ts` · `quvi-web/src/main/resources/apps-reader/finder.js`
- **Tests**: none
<!-- /generated -->

#### QAP-C40 · Asked to, the voice or the agent copies something of the screen to the person's clipboard
- **When**: a person asks the voice (QAP-C21), or the agent in the chat (SHL-C30), to copy something that stands on the screen before them
- **Rule**:
  - what can be copied: an answer, what the person said, a message of a room, a table or code of an answer, what they marked, and the address of the screen. Several are told apart by words that stand in them; without such words it is the last one in view
  - a message is copied as its own menu copies it, a table as cells for a sheet. What is masked on the screen is copied masked
  - never copied: a value shown once, also when it lies in what they marked, and the address of the page where a secret is typed. The person copies those with their own hand. What an app or a page of the Canvas holds is not reached
  - for the agent, the words that asked for it and what came after them are passed over: "the last answer" is the one before
  - it is told as copied only when the browser took it. Where the browser wants the person's own press, a small bar with one button for it stands at the top, made ready as in QAP-C31, and they are told that nothing is copied yet
- **See**: QAP-C21 · QAP-C29 · QAP-C31 · QAP-C39 · SHL-C30
- **Why**: a person who works by voice had to find the mark on the bubble with the mouse. A clipboard is pasted elsewhere, so a key that is shown once must not come into it unseen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-C41 · Asked to, the voice or the agent saves a file of the screen on the person's computer
- **When**: a person asks the voice (QAP-C21), or the agent in the chat (SHL-C30), to download something that stands on the screen before them
- **Rule**:
  - what can be saved: a file a conversation or a room shows, the file open beside it, and the rows that stand in the data view, as Excel or CSV. It goes the same way as the person's press on the download button there, with the same rights, the same record and the same question before it (the purpose of an inquiry). Where the screen offers no download, none is reached
  - without a name it is the file that is open, else the only one in view. When several fit, nothing is saved, and their names are given so that the person can say which
  - it is told as saved only once the browser has the file. One that takes long is told as still coming, one that was refused with the reason the screen shows. Rows whose file is only opened as a link in a new tab are told as that, for the browser may hold the tab back; and while one file of the data view is on its way, another is not asked for and that is told
- **Not covered**: a file an app or a page of the Canvas makes itself or is turned into, which asks the person in a dialog of its own (QAP-I9, QAP-C44); a file sent with the person's words, until it is opened; where the browser keeps it, and whether it asks about several files one after the other
- **See**: QAP-C21 · QAP-C29 · SHL-C30
- **Why**: a person who works by voice had to open the file and find its button with the mouse.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/screen/downloads.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C42 · Asked to, the voice or the agent puts the screen on the whole monitor or opens it in another window
- **When**: a person asks the voice (QAP-C21), or the agent in the chat (SHL-C30), for the full screen, or for a screen in a new window or tab
- **Rule**:
  - the page covers the whole monitor, on any screen; an app stands alone there as by its own button (QAP-C23). It is taken off again at once, by words, Esc or the app's buttons
  - another window opens on the screen they are on, or on the one that a link before them leads to. The page they talk to stays as it is, with the voice in it
  - the desktop app does both at once. A browser does them on the person's own press alone: then one button for it stands at the top of the screen, made ready as in QAP-C31, so that one Enter does it, and they are told that it is not done yet. The button goes when they press it, close it or go to another screen
  - it is told as done only when the monitor is covered, or the desktop app was asked for the window
- **Not covered**: a page where something secret is typed, which is not opened twice; a phone whose browser has no full screen for a page
- **See**: QAP-C21 · QAP-C23 · QAP-C29 · QAP-C31 · SHL-C30
- **Why**: a person who works by voice was sent to look for the button. What a browser keeps for the hand cannot be done for them, so the most that is left to them is one key.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/screen/monitor.ts` · `quvi-web/frontend/src/screen/newWindow.ts` · `quvi-web/frontend/src/screen/press.ts`
- **Tests**: none
<!-- /generated -->

#### QAP-C43 · Asked to, the voice or the agent picks the message that the person answers
- **When**: a person asks the voice (QAP-C21), or the agent in the chat (SHL-C30), to reply to or quote something that was said on the screen before them
- **Rule**:
  - it does what the menu of that message does: in a room the message stands as the one replied to, in a conversation it stands quoted before what is written in the message box. What the person had written stays
  - what another said, what the person said, or either is told apart by who said it, and several by words that stand in them; without such words it is the last one in view
  - only a message whose own menu offers it can be picked: not one taken back, nor one in a room where the person may not write, nor an answer that is still being written
  - nothing is sent. What the person wants to say is written by QAP-C28, and sending is their own press
  - for the agent, the words that asked for it and what came after them are passed over
  - they are told which message was picked, or that none was
- **See**: QAP-C21 · QAP-C28 · QAP-C29 · QAP-C40 · SHL-C30
- **Why**: a reply was picked only by a right click, a long press or a swipe on the message, so a person who works by voice could write an answer but not say what it answers.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QAP-C44 · The console turns the page it shows into a PowerPoint, a PDF or one HTML file
- **Applies to**: an App a person made or was shared, and a draft open in the Canvas. Not an App the product ships
- **Rule**:
  - where it is offered:

    | Page | Place | Offered |
    |---|---|---|
    | an App made from a report | the app's own Share (QAP-C17) | the open formats |
    | another App | Share in the head of the app's screen | the open formats |
    | a draft in the Canvas | the Canvas's download, below the original file | the open formats |

    A draft has no Share: sharing is what an App is for, and a draft is one only once it is saved (QAP-I14).
  - the formats are those open to the person by CR-C30, read from the data server. Without a data server only the PDF is offered: it needs none. One that is not open is not shown, and with none open the place is as if there were no files.
  - for a PowerPoint or a PDF the person captures views and previews them on the page itself, and chooses what goes in for a PowerPoint (CR-C31–C34, CR-C43). Views captured for one of the two are not made into the other. The HTML is the page with what it had read (CR-C35): a tool call it repeats in the file answers what it last answered, a call that asked the person is not in it, and a call it never made fails.
  - the page is read where it is shown. It draws the PDF itself; for the App's own stylesheets, fonts and pictures, which a confined page uses but cannot read, it asks the console, which reads that App's bundle and nothing else. The other files the console makes as the person who has the page open, with the tools of QAP-C9. It needs nothing in the App's manifest, so an App saved before this has it too. Only those tools can be reached this way: none reads data.
  - the console asks before it saves, as in QAP-I9. The save of an App's file is recorded there; for a draft the making of a PowerPoint or an HTML is recorded, as every call is, and neither its save nor its PDF is.
  - by words: the page offers the voice and the agent one more tool beside its own (QAP-C20), which makes the file of what is shown now, or holds this view for a later file of several. It answers once the view is held, and says that the person is still to be asked: neither tells the file as saved.
- **See**: QAP-I9 · QAP-I14 · QAP-I17 · QAP-C9 · QAP-C17 · QAP-C20 · CR-C30 · CR-C31 · CR-C35 · CR-C43
- **Why**: only an App made from a report could be given as a file, and the same page before it was saved, or one made in a conversation, could not. An App keeps the files it was saved with, so a new format put into each App would reach none that exists; added by the console it is one way for every page, and the page's code gets no new right. The question stays because the page's code can start it as well as the person.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/_kit/page-files.js` · `apps/_kit/page-pdf.js` · `apps/_kit/report-actions.js` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/PageFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/PageReplay.java` · `quvi-web/frontend/src/apps.ts` · `quvi-web/frontend/src/host/pageFiles.ts` · `quvi-web/src/main/java/com/daquv/quviweb/apps/PageReader.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### QAP-A1 · A server that asks before its writes is not asked by quring, read-only declaration or not
- **Applies to**: QAP-I3 row 1
- **Rule**: a call to a server that asks before its writes runs without quring's question even when the tool carries no read-only declaration. A write there is either asked by the server itself, and that question is the one the person sees, or it is a saved write an operator approved when it was made, which runs unasked as the caller.
- **See**: MSF-C8 · SX-C9 · AGH-I40
- **Why**: such a server asks a person about every write nobody has approved yet, as the data surface does (MSF-C8). quring asking first would put the same decision to the person twice, the second time in the server's words; and a saved write's statement was approved when it was made, so asking each call is what ADR knwbbb removed on every channel. MCP gives a server no way to say it asks, so the deployment that lists the server says it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolConfig.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **How a bundle is isolated, served and addressed**: `deployment.md` (DEP-D19). **The frame the app's screen sits in**: `app_shell.md`.
- **An app's Starter Questions**: `starter_question.md` (SQ-I44).
- **Which built-in roles a person holds, and how they are given**: `quring_identity.md`.
- **Which menu rows, screens and buttons the admin App shows to which roles**: those of the web_quvi admin screens it ports (`auth_and_roles.md`).
- **What a tool does with a call, and who may call it**: the server's own spec (`mcp_server_forward.md` for the data and operator surfaces); a registered server's own operator for it.
- **Registering and removing a registered server, and who may**: `quring_identity.md` (PID-I18, PID-I36).
- **Which MCP Servers a deployment attaches, and how a conversation meets them**: `orchestrator_adapter.md` (AGH-I29).
- **A tool call the agent makes inside a conversation, and its confirmation card**: those are asked in the conversation, not by an app's host; only which of a server's form questions can be put to the person, and what Approve sends, is shared with an app's call (QAP-I7).
- **Which Permissions an App the product ships declares**: `quring_identity.md`.
- **The wording of the dialog and the name App**: `ui_glossary.md`.
- **Where the browser keeps a saved file, and whether it asks again**: the browser's own setting, not quring's.
- **What a screen a data tool attaches to its result shows and how it is drawn**: the tool's server, and `chat_workspace.md` for the layer it stands in.
- **Editing a file on the Canvas**: not set (Open questions).

## Appendix

### Open questions

- **QAP-C14 row 6 — who may run a moved report's embedded write.** Evidence: on the report screen only the report's owner ran its writes — the server read the embedded ids from the stored document and refused anyone else (CR-C41 row 3). In the app the document's own code can no longer name a Data Endpoint its manifest does not list (QAP-C19), but a person the app is shared with is still handed the listed write: the move does not share it (QAP-C13), so the server refuses it (MSF-IR2 row 3) — unless the owner shared that endpoint to them some other way, when it runs (row 2). Options: (a) keep, as every other app's calls are judged; (b) the server refuses a moved report's embedded write to anyone but the app's owner, as the report screen's server did.
- **QAP-C14 — the fonts a deployment installed for its reports.** Evidence: the report screen loaded the fonts of the deployment's own folder into a report whose CSS named them; the move carries only the two families the product ships, so a report that named another one is drawn in its next font and says so on its line. Options: (a) as written; (b) the host serves the deployment's folder to apps as it serves the product's fonts, which makes the deployment, not the product, answer for each font's license; (c) the operator copies the fonts into each moved app by hand after the move.

- **QAP-I14 — what limits does an App's place for its data have?** The rule says only that a saved app, never a draft, would be given one. Its size, its number of keys and whether it is per app or per person are the product owner's to set; no number is written here.
- **QAP-I13 — may a file be edited on the Canvas?** A file reaches the person as a download chip and is not edited on the Canvas today. Whether it will be, and for which kinds (documents, video), is the product owner's to set.
- **QAP-I12 — who shares the Data Endpoints of an app an operator shares in place?** Evidence: an operator shares another person's app to ALL (QAP-I11 row 4), but a Data Endpoint is shared only by its owner (MSF-IR11 row 1), so recipients open an app whose data calls are refused. Options: (a) an operator's in-place share carries the owner's embedded endpoints at the same width, an exception to MSF-IR11 row 1; (b) only an owner who is also an operator shares to ALL, and an operator copies another person's app first; (c) the app opens for recipients with the owner's endpoints unshared, and the app shows that its data is not shared.
- **QAP-I12 — what happens to the owner's Data Endpoints when an app is shared to GROUPS?** Evidence: the data surface shares an endpoint to named accounts or to its own whole scope (MSF-IR11) and knows no Group. Options: (a) the owner's embedded endpoints are shared to the accounts that are members of the picked Groups at that moment, and a later change of membership does not reach them; (b) they are not shared, and a recipient's data calls get the data surface's refusal until the owner shares them by hand; (c) the data surface learns Groups, which is a decision of its own.
- **QAP-I10 — how far does an operator's seat reach?** Evidence: a report's operator reached only the reports of the Universe they stood in (CR-I25), and an app has no Universe, so the same limit cannot be drawn; a Universe Admin is the role of one Universe. Options: (a) any operator edits, and shares to ALL, any app of the deployment; (b) only a System Admin edits another person's app, and a Universe Admin shares to ALL only their own.
- **QAP-I11 — which Groups does the picker offer a Universe Admin?** Evidence: an operator may pick any Group (row 3), but a Universe Admin reads only the Groups linked to one of their Universes (PID-I27 row 5). Options: (a) every Group, by name, to anyone who may pick any; (b) only the Groups PID-I27 lets them read, which makes "any Group" smaller for a Universe Admin than for a System Admin.
- **QAP-C8 — does a name for the list screen exist?** The glossary has no name for the list screen, and none is coined here: it is written as "the list screen". The issue proposes "내 앱"; whether that is the product word is the product owner's.
- **QAP-C7 — is the number of pinned apps bounded?** Row 2 sets no limit, so the rail grows with the person's pins. Options: (a) no limit, the person's own choice; (b) a limit the product owner picks, past which a pin is refused.
- **QAP-C5 row 1 — what does a person with no first-screen app land on?** Evidence: the shell's root is the conversation screen, whose rail already lists the apps a person can open (SHL-C2); the product owner's wish is a first screen that is never blank. Options: (a) the conversation screen, as now; (b) the guide of row 2 with the list of apps, so a person who has not set one sees what they can open before a conversation.
- **QAP-C6 — does the product need a name for what a save keeps?** No name is coined here: it is written as "the definition it replaced". Report Version is the glossary's name for it; whether it stays for apps or takes another is the product owner's.
