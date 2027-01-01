# quring — Business Intent

> ID prefix: QRG
> Related: `ui_ux` (UX — which door a capability goes out through) · `orchestrator_adapter` (AGH-I35 — the conversation reaches what a screen sets) · `sub_session` (SBS — the default chat) · `quring_identity` (PID — Permissions) · `quvi_app` (QAP — generated screens) · `messages` (MSG — rooms) · ADR r5dm9c (no company tool in quring) · ADR n7wq4k (name and look are settings)

## 1. Purpose / Why

quring is an enterprise solution. A product for the general public can fix one standard and ask everyone to fit it; an enterprise always needs it fitted to itself. Fitting it by changing the code would leave one product per customer, so quring stays one source and is fitted in two other ways: very many settings, and places where something generated is put in, such as an App. No person can look after that many, so an agent does, and the person says what they want and approves the writes. This file owns the principles a new quring feature is judged by before its own domain is read; how each one is carried out belongs to the domain it points to.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| on | The person uses a default chat (SBS-I1). |
| off | The person does not. |

### Actions

| Action | Meaning |
|---|---|
| build in | Put a behaviour in quring's own code, the same for every customer. |
| open as a setting | Let a deployment, a room or a person choose the behaviour, from a stated first value. |
| attach | Put something beside quring's code: a registered MCP Server, or an App. |
| manage | Read and change settings and generated parts on a person's behalf. |
| answer | Decide a write confirmation: approve or decline. |
| call back | Bring a person to something they are not looking at. |

### Other terms

- **generated part**: something an agent or a person makes and quring runs without its code changing. An App is one.
- **basic screen**: a screen quring itself has, where a person talks with an agent and answers what is put to them. Which screens count: Open questions.

## 3. Invariants

#### QRG-I1 · One source serves every customer
- **Applies to**: a behaviour someone asks quring for
- **Evaluation**: first matching row, top to bottom

| # | Condition | build in | open as a setting | attach |
|---|---|---|---|---|
| 1 | only one company needs it | no | no | yes |
| 2 | it is how the result of a server the customer attached is drawn | no | no | yes — a Tool Screen an admin attached to the tool (TSC-I1), or a screen that comes with the tool, such as its MCP Apps screen; without either, the result is shown as text and tables |
| 3 | customers may reasonably want it otherwise | yes | yes | no |
| 4 | otherwise | yes | no | no |

- **See**: QRG-I2 · QRG-I4 · TSC-I1
- **Why**: a branch of the code for one customer has to be carried by every later version, and quring cannot know which servers a customer will attach. Where customers differ, choosing one behaviour for all of them is wrong for some of them.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QRG-I2 · A setting has a first value, and someone who may change it
- **Applies to**: a behaviour opened as a setting
- **Rule**: a setting works without being touched: it has a first value that serves a deployment nobody has fitted yet. Who may change it is decided together with the setting: the person themselves for what is theirs alone, and for what reaches others the people its domain names, by a role, a Permission or their place in a room.
- **See**: PID-I14 · PID-I40 · MSG-I18 · MSG-I19
- **Why**: a product with very many settings is usable only if none has to be set first. How long people's messages are kept, or which rooms an agent may not read, is a choice made for others, and who is trusted with it differs by customer too.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QRG-I3 · An agent manages the settings and the generated parts
- **Applies to**: every setting and every generated part
- **Rule**: a person can have an agent manage it in a conversation, as AGH-I35 says. One that only a screen reaches is not finished. That there are already many settings is no reason to refuse one that customers need.
- **See**: AGH-I35 · UX-I20
- **Why**: people cannot look after this many settings. The number is affordable only because an agent reads them, explains them and proposes the change.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QRG-I4 · A write confirmation is answered by a person
- **Applies to**: every write that asks a person before it runs
- **Rule**: only a person answers. No agent answers for them, the default chat included, and no setting lets one. A plain question a sub-session asks is another matter: the default chat answers it when it knows, and asks the person when it does not.
- **Also**:
  - The card holds the whole of what the press lets through: every argument quring asks about, every word of the server that asks, and every changed value from its first character to its last. What is long stands folded, saying how much there is, and opens in place. Two values are compared whole: one that differs only at its end is a change.
  - Where quring asks before a tool call, each file the call carries has a line of quring's own: its name, its size and its sha256, taken from the bytes that go out. A workspace file (SBX-I16) stands with the name the call gives it and its path, never its content.
  - What a card cannot hold whole is not asked, and nothing is written: a server's question over 100,000 characters, and a field's words over 10,000.
  - Where the server declares a preview of the call (AGH-I40), the card also holds what the server says will go out: a reply's subject or a forwarded mail's words are in no argument. Over 100,000 characters of it is not asked, and nothing is written.
  - A secret stands as a mark, never as a value.
  - A card stands until the time it shows, whichever orchestrator or subagent runs the write: no time limit of a tool call, a subagent or a turn closes it sooner. Only an answer, the person stopping the turn, or a turn cut off ends it before.
  - A card whose time passed says that its time passed, wherever it stands or is kept, and the agent is told the same. It is neither a rejection nor an approval, and nothing is written.
  - A card whose turn the person stopped, or whose turn was cut off, before it was answered says that the work was stopped before an answer, wherever it stands or is kept, and the agent is told that the person neither approved nor rejected it, and what stopped it: the person, or the person having words sent meanwhile taken at once. When that is not known, the agent is told so and names no reason. It is told apart from a rejection and from a card whose time passed.
  - A card answered on a page (MSF-C9) that ends with no approval, the person stopping its turn included, has its server told, so that the page writes nothing after it.
- **See**: SBS-I8 · UX-I6 · QAP-I4 · AGH-I36 · AGH-I40
- **Why**: the confirmation is there so that a person looks. Agents manage nearly everything else, which is what makes this the one place that cannot be handed to them. What was cut from a card would still run with the person's rights. Which writes ask is each domain's rule, not this one's.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QRG-I5 · Sessions and messages are all there is; a notification is not a third thing
- **Applies to**: a feature that would call a person back
- **Rule**: what calls a person back is a session that waits for their answer, or a message: from a person, or from work they asked for. No feature adds a kind of notification, a list that holds them, or a control over them such as snoozing, dismissing, choosing which to receive or ranking. One control exists: the daily hours in which nothing of the system rings (SBS-C12). It is set, read and cleared only by talking, has no screen, and is no limit until the person sets it. What a person says of a kind of news ("do not tell me of these") is no setting: it is kept in their own Memory, and the agent follows it when it decides whether to call. "Tell me again in 15 minutes" and "watch this and tell me" are work a person asks of a session, and what comes back is that session's message. An agent that calls its person says it in a message that stands in a conversation, and ringing only points at that message (SBS-C8): a call has no list, read state or settings of its own.
- **See**: SBS-C1 · SBS-C8 · SBS-C9 · SBS-C12 · MSG-I9
- **Why**: a notification is a second copy of something that already stands in a conversation, with a read state and settings of its own to look after. Said as a request, the same wish needs no feature. The hours are the exception because cards and failures ring without an agent that could keep the request.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QRG-I6 · Looking after sessions is the default chat's work
- **Applies to**: a feature for a person with several sessions
- **Rule**: it suits three people at once: one who keeps to a single conversation and need not learn what a session is, one with about ten, and one with hundreds. Finding a session, remembering what each was given and carrying work on are asked of the default chat first. A control for a person to sort sessions by hand is added only when use shows the default chat does not serve. The default chat reads a list of sessions and opens the one it needs; it does not take in the content of all of them. On and off share one frame, and turning the default chat off does not turn quring into another screen.
- **See**: SBS-I1 · SBS-I4
- **Why**: the person with one conversation is the one quring most needs to reach, and a list of sessions is only in their way. The person with hundreds forgets which was given what, and more controls for sorting add to that load. A missing control is noticed in use; a needless one is not.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QRG-I7 · The product's name and look are the deployment's settings
- **Applies to**: the product name, the logo, the favicon and the main colour · every text a person or the model reads
- **Rule**: a deployment changes the four in a conversation, and the change reaches the screens without a restart. A text a person reads takes the product name from the setting and never has it written in. What the model reads — a tool's name, description, arguments and results, and the instructions — names no product; where the model must tell a person the product's name, it is given the setting's value. An installed app says the name and shows the mark of the server it is connected to, and until that server has answered, those its build was given.
- **Also**: what the operating system shows of an installed app — its name in a list of apps, its icon — is fixed when the app is built, and a deployment gives it to the build. Names that neither a person nor the model reads (packages, images, environment variables, tables, headers, an installed app's identity) are not covered, and an app built under another name still updates the one installed before and keeps its sign-in.
- **See**: QRG-I1 · QRG-I2 · QRG-I3 · AGH-I35
- **Why**: quring is mostly delivered under a name the customer gives it, and one place that still says the old one shows. The model repeats the words it is given, so a name in a tool reaches an answer. A tool's name cannot follow the setting, because prompts, restrictions and records hold it. Decision: ADR n7wq4k.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/settings/Branding.java` · `quvi-web/frontend/src/branding.ts` · `quvi-web/src/main/java/com/daquv/quviweb/apps/FirstPaintFilter.java`
- **Tests**: `NoProductNameForTheModelTest`
<!-- /generated -->

#### QRG-I8 · Everything is solved by talking with the agent
- **Applies to**: every quring feature
- **Rule**:
  - a person can finish what they came to do in a conversation with an agent, without leaving it.
  - whatever a person can do on a quring screen, an agent can do for them in a conversation, a write behind a confirmation card (AGH-I35). A screen action with no tool is a defect, about a conversation or a room as much as about a setting. Only what is the person's alone to do stays without one: a sign-in step, their own account (PID-I19), an answer to a confirmation card (QRG-I4), a secret they type, a consent or a permission of their browser or their PC. An agent asked for something it has no tool for says that this is a defect, not only that it cannot.
  - quring adds no screen beyond its basic screens. Who needs a screen of their own makes an App.
  - the one screen that sets anything is Agent settings (에이전트 설정), and it holds only what a conversation needs before it can work: the LLM providers and models with the default, the Claude and Codex accounts, and the model each of those two adapters opens with. It is offered to those who may change one of these. Every other setting, and every setting added later, is changed in a conversation and gains no item on a screen.
  - what only a person can do — type their password or a code, give the browser a permission, take an address or a file away — stands as a card in the conversation the agent puts up (QRG-I9).
- **See**: QRG-I3 · UX-I20 · UX-I8 · QRG-I1
- **Why**: going to another screen is work for the person. A screen also gives every customer one shape and is one more thing to learn and to carry across versions, while an App is made for whoever needs it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `WriteEndpointParityTest`
<!-- /generated -->

#### QRG-I9 · What only the person can do is a card the agent puts up, and the agent has no part in it
- **Applies to**: a person's own name, password, second factor, default Universe and connected clients · browser notifications · the address an outside AI tool connects to · the update history
- **Rule**: the agent only puts the card up. The card's form or button acts from the person's own browser with their sign-in session (PID-I19); what is typed or shown there reaches neither the agent nor the conversation record, and the agent is not told how it ended. In a conversation several people read, a card acts on the account of the person using it.
- **See**: QRG-I4 · QRG-I8 · PID-I19
- **Why**: a password said to an agent is in its context for good, and a change of who may sign in must not be within reach of a token an agent holds. A card keeps the person in the conversation without giving the agent either.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

None. Each domain states its own.

## 5. Intended asymmetries

#### QRG-A1 · Two things that look like settings are not opened
- **Applies to**: who answers a write confirmation (QRG-I4) · what calls a person back (QRG-I5)
- **Rule**: neither is opened as a setting, although customers may ask for it otherwise.
- **Why**: QRG-I1 opens what customers differ on. These two are what the product is: an agent that approves its own writes has no person in the loop, and a notification that can be turned on is a second place to look. An agent's call (SBS-C8) is neither: it is a message in a conversation, and whether this browser may ring is the browser's own permission. The hours without ringing (SBS-C12) open neither: they choose when the system keeps silent, not what is told or where it stands, and they are said in a conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Which door a capability goes out through, and which writes ask**: `ui_ux.md` and the domain the write belongs to.
- **How the default chat finds, opens and speaks in sessions**: `sub_session.md`.
- **Which Permissions there are and who grants them**: `quring_identity.md`.
- **How an App is made, shared and run**: `quvi_app.md`.
- **quvi-data's Notification**, which sends query results out of the product: `notification.md`.
- **What the data means and who may read it**: quvi-data's domains.

## Appendix

### Open questions

- QRG-I8: whether an existing screen other than Agent settings gains an item for a new feature.
- QRG-I8: which screens are the basic screens.
