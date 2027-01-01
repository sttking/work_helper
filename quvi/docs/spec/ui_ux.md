# Surface Allocation (UI/UX) — Business Intent

> ID prefix: UX
> Related: SS-I1 · SS-I3 (shared logic has one owner; human-side operations stay off the agent side),
>   `tui.md` (operator channels), `mcp_server_forward.md` (agent-side channel),
>   ADR [0134](../adr/0134-surface-allocation-and-slash-as-a-tool-handle.md) (this domain's decisions),
>   ADR [0135](../adr/0135-operational-settings-move-to-screens.md) (first full application),
>   ADR [0140](../adr/0140-admin-console-is-english-and-terms-are-not-translated.md) ·
>   [gp5dmr](../adr/gp5dmr-screen-language-is-chosen-per-person-and-terms-stay-untranslated.md) (screen language),
>   `ui_glossary.md` (the canonical spelling of product vocabulary).

## 1. Purpose / Why

Every new capability asks: **external API, agent tool or screen? If a screen, whose, and where?**
Without a standard each answer is taste, and in practice drifts to whatever is easiest to build, and
rarely comes back: a contract put outside cannot be withdrawn, and logic baked into a screen cannot
later move into a tool. This domain sets only that standard: **not what to build nor how it looks**,
only which door it goes out through. Where logic lives is another layer, owned by SS-I1: whatever the
door, a shared operation's logic is one copy in core. For console operations the tools come first: a screen is
optional and does only what the tools do (UX-I20).

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| allocate | Decide a capability's outlets by UX-C1. |
| open | Give a capability an outlet on a surface. |
| expose | Open an external API for a capability. |
| offer | Open an agent tool for a capability. |
| show | Open a screen, or a place on one, for a capability or concept. |
| attach | Add a slash command for a capability. |
| merge | Carry a difference as an argument or internal processing of one tool, not a second tool. |
| split | Keep a capability as its own tool. |
| defer | Load a tool Deferred (PL-I11). |
| refuse | Not offer an operation to agents, permanently or temporarily (UX-I6). |
| place | Decide how a screen holds a place inside a bundle; a screen-implementation choice (UX-I14). |
| carry | Put a value in the URL (path or query string), so it is addressable and enters browser history. |
| confirm | Ask the person to agree before going on; if they decline, nothing happens. |
| close | End a dialog; whatever it held and was not saved is gone. |
| render | The server draws a page with the person's screen language and dark mode baked in. |
| play | The character moves as one mood, until another mood takes its place. |
| label | The words under the character. |

### Other terms

- **Surface**: a door through which a capability shows outside. Four: external API, agent tool,
  screen, slash command.
- **Outlet**: where one capability actually goes out, chosen when placing it. Three kinds: external
  API, agent tool, screen. A slash command is a surface, not an outlet kind (UX-I7); it only stands in
  for a screen on a channel that cannot draw one. A surface is *what doors exist*; an outlet is *which
  door this capability uses*.
- **External API**: the surface a customer's system calls from its own code.
- **Agent tool**: the surface an agent calls. Our agents and outside agents see the same catalog.
- **Screen**: the surface a person views in a browser.
- **Slash command**: a handle a person calls inside the conversation screen with exact input, without the LLM.
- **Resident cost**: the context a Resident tool costs every call, called or not; a Deferred tool
  costs only its name line (PL-I11).
- **Permanent / temporary refusal**: the two reasons to refuse: a person is responsible for it /
  it is not yet worth it.
- **Bundle**: the screens needed together to finish one job.
- **Attachment**: a place that means something only as part of another screen.
- **Audience**: the kind of person a screen is judged for.
- **Abstracted concept**: one whose very existence is hidden from an audience; it is not in that
  person's world.
- **Console operation**: an operation on the product's admin side — Semantic Layer, context, Eval Cases,
  Agent, Suggestions, Issues, settings, Universe — as opposed to asking a question in
  chat.
- **Confirmation card**: the card an operator tool raises for a write; only a person's confirmation on it runs the
  write, as that person (MSF-C16).
- **Permission setting**: who holds which role, and what each role may do (`auth_and_roles.md`).
- **Character**: the white dog, one ear up and one hanging, that shows on the conversation screen what the agent is doing.
- **Mood**: what the conversation is doing, as the character shows it.

## 3. Invariants

#### UX-I1 · Reads may have several outlets; a write has one per channel
- **When**: a capability gets outlets
- **If all**:
  - it writes
- **Then**: open at most one outlet for it per channel; one on each channel is no violation (a screen
  in the browser, a handle in MCP)
- **Otherwise**: it reads; open every outlet justified on its own (UX-C1 step 3)
- **Why**: two read outlets have no state to diverge. Two write outlets split validation and defaults
  and make the operator judge "where do I change this" each time, **a burden only for one person
  seeing both at once**. For a person at another channel the other outlet does not exist then. "One
  outlet" applied to a channel that cannot draw screens would make the write impossible there.
- **Exception**: a console operation has an operator tool or confirmation card as its outlet and may have a screen
  beside it, both on one core path (UX-I20); in the browser that is two outlets for one write. Judging a
  Suggestion is one case, the Suggestions screen and the judgment card (`suggestion.md` SG-I14, ADR dgdkku);
  editing and linking an Issue is another, the Issue screen and the edit card (ISS-C11, ADR k6x5b6).
  Linking an Issue to a Pull Request has one more, the Pull Request view, on the same server path: as on
  GitHub, the link is made from either side of it (ISS-C6). Attaching a remote server to a conversation is another, though it
  is the conversation's own: the agent asks through the remote servers MCP Server's write and the maker confirms on its card,
  or picks in the desktop app's picker that card opens to browse a server's directories — both on one core path (RD-C9,
  RD-C1, ADR 6am553, ADR wpdbe7). Sending a message to people is another: the Messages screen, and the card a
  conversation shows for words an agent wrote, on one core path (MSG-I23).

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextEditController` · `EditContextHandler`
- **Tests**: none
<!-- /generated -->

#### UX-I2 · Choosing the outlet and placing the logic are different layers
- **Applies to**: every capability that has a screen
- **Rule**: being on a screen does not make the screen the owner of the logic (SS-I1).
- **Why**: mixing the two implements the same capability once per outlet, and moving the outlet
  changes the behaviour.

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService`
- **Tests**: none
<!-- /generated -->

#### UX-I3 · An external API is not exposed by default
- **When**: a capability could become an external API
- **If all**:
  - a consumer that really exists requires it
  - its shape can be kept from now on
- **Then**: expose it
- **Otherwise**: do not expose it. Nothing is exposed in advance for a plausible consumer.
- **Why**: once public it is a contract, never withdrawn. It is deployed where we cannot observe, so
  we can neither see who uses what nor confirm something unused and remove it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#catalog` · `McpServer`
- **Tests**: none
<!-- /generated -->

#### UX-I4 · What goes outside is a capability, not internal structure
- **Applies to**: everything exposed outside
- **Rule**: only shapes whose contract can survive inside changes; no internal surface doubles as an
  external one. **The MCP surface opening the data tools to outside agents is a capability**: its
  tools (`GetTableSchema`, `ExecuteSql`, …) are units of work, unchanged when the inside
  changes. On that data surface the product decides the candidates (tools that talk to a person, and
  writes a person must approve, are left out); MCP Gateway's Tool Policy decides to whom (MSF-ID8, ADR
  m8qx2c). The operator surface offers every operator tool the agent is given, and what a
  deployment keeps off it is a Tool Policy setting, not code (MSF-C2).
- **Why**: exposed internals make every refactoring a broken contract, irreversible under UX-I3.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchWriteTools#CARD_WRITES` · `McpDataPlaneService#DIRECT_TOOLS` · `McpServerToolService#offers`
- **Tests**: `McpDataPlaneSchemaPropertyTest` · `McpServerBranchPromptTest`
<!-- /generated -->

#### UX-I5 · The tool count is a cost; a capability joins the tool that already reaches its screen
- **When**: a capability is put on an agent tool
- **If all**:
  - an existing tool already reaches the screen the capability belongs to
  - that tool is a read and the capability reads, **or** that tool writes and the capability writes
- **Then**: merge the capability into that tool — a read as a `view`, a write as an `op`; no tool is added
- **Otherwise**: split it into a new tool, and a screen gets at most one read tool and one write tool. The setting
  screens are the exception that names the unit: one pair per sidebar bundle, one tool per screen in the Context
  bundle, and data work (a Pipeline) a pair of its own (UX-C3)
- **See**: UX-C2 (which tools to defer) · UX-I12 (the bundle) · UX-C3 (the setting screens' pairs)
- **Why**: every tool's name rides every call, Deferred ones included, and the agent chooses among all of them. Two
  tools that reach the same screen are where it chooses wrong most, and a tool per question turns that into the
  common case — one screen's settings, records and buttons became up to seven tools side by side. The count is
  therefore a cost each new tool pays. Read and write stay apart so that wiring and gates treat writes on their own
  (ADR 9rtxtt). The one read inside a write tool is the table import's listing of a DB Source's Physical Tables, the
  step that picks what to import; a second tool there would be the neighbour the agent confuses it with, so that
  tool's role, Branch, unattended-turn and Audit Log gates are judged per call (ADR n98w15).
  Tools written before this rule fold the same way, keeping their old names as `formerNames` so deployed wiring moves:
  the Code Mappings, Decoding Rule, Decision Training, Issue and Universes screens and the version screen each have one
  read and one write tool, and the Eval screen's reads one read tool. Two stay as they are, by decision: the Semantic Layer and Context item edits (one tool per item kind and
  change — the operator tools' core, long in use), and `CreateBranch`, which is no card: the agent opens a Branch itself before
  the first edit, unattended turns included, so folding it would put a direct op into a card-only tool.

<!-- generated: spec-links — do not edit -->
- **Code**: `ToolDeferral` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `EvalReadsAreOneToolTest` · `ToolDeferralTest`
<!-- /generated -->

#### UX-I6 · Two kinds of refusal: permanent and temporary
- **Applies to**: an operation not offered to agents
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | show |
|---|---|---|---|
| 1 | a person is responsible for it (approval, qualification, anything irreversible) | permanently; a better model never lifts it | as a confirmation card the person confirms (UX-I20) |
| 2 | it is not yet worth it | temporarily; it will be reversed someday | as a confirmation card the person confirms, the logic in core |
| 3 | otherwise | no | per UX-C1 |

- **Why**: a permanent refusal concerns who judges, not ability: the agent never runs it, and a card is the
  person running it, so offering the card is not offering the operation to an agent. A temporary one treated as
  permanent bakes the logic into the card's caller, so when a better model makes moving it worthwhile it cannot
  move. Hence a temporary refusal is "logic in core, the person confirms for now", not "it goes to a screen".

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchWriteTools#CARD_WRITES` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

#### UX-I7 · A slash command is not a kind of outlet; it stands in two places only
- **Applies to**: every slash command
- **Evaluation**: first matching row, top to bottom

| # | Condition | attach |
|---|---|---|
| 1 | the capability already exists as a tool (a handle: exact input, no LLM round trip) | allowed |
| 2 | a person-only operation, on a channel with no screens at all (its human-side outlet) | allowed |
| 3 | otherwise | no |

- **Also**: row 3 includes a new capability's first place, and every channel that can draw screens, so row 2 does not
  open on them (ADR [bolsc0](../adr/bolsc0-quvibot-context-slash-is-removed-and-the-context-button-edits-your-own.md)).
- **Why**: as the home of new capabilities, slash commands would pile person-only operations into the
  conversation screen: mostly rarely changed settings with no reason to sit there, which screen and
  command would each validate. Cutting only by "is there a tool" cuts the other side: a person-only
  operation on a channel with no screen could not be done there at all. Row 2 opens only then, and
  UX-I1 already allows it: where a card or a screen can be drawn, that is the outlet, and only a channel that can
  draw neither gets a handle.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerPromptService`
- **Tests**: `McpServerBranchPromptTest`
<!-- /generated -->

#### UX-I8 · A screen for reading has only two reasons
- **When**: a read is considered for a screen
- **If any**:
  - many items must be laid out in one place and viewed repeatedly (structure or volume, a person can
    read it only drawn)
  - it is urgent, and the cost and delay of going through an agent cannot be paid
- **Then**: show it
- **Otherwise**: do not show it
- **Why**: without a reason the screen duplicates a tool, keeping the same fact twice. The execution
  trace meets both: an agent reads its nested structure as is, a person cannot read it undrawn, and
  during an outage not even one conversation's delay can be paid.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetWorkflowTraceHandler`
- **Tests**: none
<!-- /generated -->

#### UX-I9 · Urgency is judged per audience
- **Applies to**: urgency under UX-I8
- **Rule**: what is urgent for one audience is not thereby urgent for another.
- **Why**: urgency exists only while that person is holding the matter.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I10 · A concept abstracted for an audience is absent from its screens
- **When**: an audience's screens are designed
- **If all**:
  - the concept is abstracted for that audience
- **Then**: show nothing of it on that audience's screens, not even a read surface
- **Otherwise**: UX-I11 applies
- **Why**: the invisible can be neither urgent nor fixed, so this precedes UX-I9. Exposing it makes the
  person learn a concept absent from their world, adding nothing to their job.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurface`
- **Tests**: none
<!-- /generated -->

#### UX-I11 · Among audiences that have the concept, the read content is the same
- **Applies to**: audiences for whom a concept exists
- **Rule**: what they read is the same; an audience changes only whether a write surface is there.
- **Why**: if role narrowed what is read, one screen would tell people different facts, and nobody
  could know what they miss. An edit place shown to someone who cannot edit only produces refusals.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I16 · Screen language and dark mode are chosen per person
- **When**: an operator console or chat part page is rendered, for each of language and dark mode
- **Evaluation**: first matching row, top to bottom

| # | Condition | render |
|---|---|---|
| 1 | a pre-login screen (login, sign-up, first setup, password change) | the deployment's default language, light |
| 2 | the person chose the value | that choice (language: English or Korean) |
| 3 | otherwise | the deployment's default language, light |

- **Also**: quring offers six themes: light, dark, Solarized Light, Solarized Dark, Dracula and Nord. The last four are palettes with an accent of their own, each lying on light or dark: an App, an editor and web_quvi are told only which of the two, and a palette gives way when the person changes that elsewhere.
- **Also**: both parts use the same values. Each part has one outlet to change them, the person's own settings
  (UX-I1), reachable from every screen; deployment settings never hold them. The deployment's default language is
  quvi-data's setting, kept apart from the standard prompt's language: quvi-data hands the browser side the language applied to
  each person (their choice, else the default) and, before login, the default itself.
- **Also**: in quring a page request does not say whose it is, so the browser and the desktop app each carry a copy of the
  person's last known values with it. A page painted in another language than the person's is opened again, once, after the
  copy is kept.
- **Why**: closed networks are the default customer, and browser page translation relies on an outside
  server that does not run there, leaving the Korean operator only English. Korean and English
  operators can share a deployment, so language is the person's. A customer cannot be told "turn on the
  translator", so chat is the same. The server bakes the values in because a browser painting them
  later flickers each reload, and a browser-kept value is unseen on another PC or part. The default lives where the
  sentences quvi-data writes for people are made, so one place decides their language (ADR zz88bg).

<!-- generated: spec-links — do not edit -->
- **Code**: `DeploymentUiLanguage`
- **Tests**: `DeploymentUiLanguageTest`
<!-- /generated -->

#### UX-I18 · Human-readable strings live only in the per-language string files
- **Applies to**: every string a person reads on a screen
- **Rule**: it lives only in the per-language string files. The only place Hangul may remain in source
  is comments.
- **Also**: a sentence quvi-data writes for a person reaches the screen as quvi-data wrote it, not resolved from the string
  files. The sentences that end a turn — a generic failure, a fixed incident, a stop — quvi-data writes in the turn's
  language (WI-I12), so they follow the language the person chose. Other reasons quvi-data writes — a refusal, or the
  reason a row of an uploaded sheet was rejected (`details[].errorMessage`) — are still one language and do not
  follow it.
- **Also**: a sentence quring-agent itself writes — to a person, or to their agent about what happened on their PC or a
  server — is in quring-agent's per-language files and is said in the language of the person the work is for (UX-I16),
  English where that language has no such sentence. One already told stays in the language it was told in.
- **Also**: a screen language is its words file in quring-agent, quring-web, quvi-desktop and quvi-mobile, and its name in the
  one list each of them has beside its files. Code asks the files for a sentence and never branches on which language it is.
- **See**: UX-I16 · UX-I17
- **Why**: a string outside those files cannot follow the language the person chose (UX-I16).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I19 · Nothing that reaches the browser names a customer
- **Applies to**: every string a person reads on a screen (labels, explanations, input examples), and every
  comment the browser receives with a page or a static file
- **Rule**: it names no customer, describes no customer's case and shows no customer account id.
  Examples use neutral values.
- **See**: UX-I18
- **Why**: one build ships to every customer, so a case written down for one customer appears on every
  other customer's screen. Comments in static files and page markup are served as written and are one
  view-source away.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I17 · Product vocabulary is not translated in any screen language
- **Applies to**: every screen, in every language
- **Rule**: product vocabulary keeps the `ui_glossary.md` spelling, capitalized even inside Korean
  sentences. A browser translator must not rewrite product vocabulary on any screen, even when the person
  chose a screen language. The glossary's 「화면 골격의 공통어」 is rendered in each language only with that
  table's one spelling.
- **Why**: operators match documents, specs and support conversations against the screen's words, so
  vocabulary shifting page to page breaks the match. Users of other languages still turn on a
  translator on open networks; the vocabulary must come through that translator unchanged. With
  agents writing the UI only countable rules hold: the build and repo checks count whether both
  languages have the same key set and whether an English sentence's product terms are in its Korean
  sentence. Awkward prose cannot be counted; people read and fix it.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/check_glossary.py`
- **Tests**: none
<!-- /generated -->

#### UX-I12 · Screens bundle what one job needs together
- **Applies to**: grouping screens
- **Rule**: what is needed together to finish one job forms one bundle.
- **Why**: splitting what is used together makes one job travel between two places. Dividing first by
  what the user knows breaks that coupling: coupling first, audience second.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I13 · A bundle's owner is set by its users' knowledge; role sets only access
- **Applies to**: every bundle
- **Rule**: whose a bundle is, the knowledge of its users decides; roles decide only access. Bundles
  used by people who know how the product runs, filled by people who know the business, and used by
  people who want only answers with no knowledge are different places.
- **Why**: roles grow and get renamed, and screens tied to them would re-split each time. Knowledge
  comes from what the job is, so it outlasts roles.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I14 · How a screen divides what it holds is a screen-implementation choice
- **Applies to**: a place inside a bundle
- **Rule**: how a screen divides what it holds is decided by the `/frontend-component` skill, not by this domain;
  the intent it must serve is that a place someone must be sent to, or come back to, has its own address.
- **Why**: this domain decides only the door and the bundle (§1); a screen's inner structure is shape, which the
  code owns. Without an address a place cannot be sent to someone, and a self-standing job cannot be returned to.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `ASuggestionIsFoundByItsIdWhateverItsStatusTest`
<!-- /generated -->

#### UX-I15 · An operation whose effect stays in the conversation lives on the conversation screen
- **When**: an operation is considered for allocation
- **If any**:
  - its effect remains after this conversation ends
  - its effect is visible on another channel
- **Then**: allocate it
- **Otherwise**: it lives on the conversation screen and is not allocated
- **Why**: clearing, shrinking or restoring a conversation's context is the conversation's own state,
  not a capability, and allocated it has nowhere to go: as a tool the agent erases its own context; on a
  screen the person leaves the conversation. An effect that goes outside is a write of shared state, so
  it is no exception; choosing which canonical source to work from is the typical case.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I20 · A screen has no capability the tools lack; a write a person is responsible for is a confirmation card
- **Applies to**: every console operation, read or write, permission settings and the fences agents work inside
  included
- **Rule**:
  - every console operation is an operator tool. A read is a tool. A write is a tool, or, when a person is responsible for it
    or it is not yet worth leaving to the agent, a confirmation card the person confirms (UX-I6). Confirming runs the
    screen's core path with the confirming person's own roles, and keeps any approval step the screen has; nothing
    else is asked of the person.
  - operations that share a question, input and result share one tool (UX-I5): a screen's settings are an area of its
    sidebar bundle's setting pair (UX-C3), and an operation whose question differs is a tool of its own.
  - no operation is kept on a screen alone. What a screen does is a subset of what the tools do: it is optional, stands
    beside the tools on the same core path and offers nothing they do not. The exceptions are this short list, each decided on its own; nothing else joins it
    without a decision of its own:
    - Semantic Layer file import and export — it only moves a file, with nothing to decide. On the admin App the
      export is a view of `ReadVersions`, not a tool of its own, and the app saves what it reads through its host (QAP-I9);
    - the inquiry purpose settings and record (IP-A2) — they customize what the chat screen asks people and are not
      curation work the operator tools do.

    Each stays on its screen because as a tool or area it would add a name the agent never has to choose (UX-I5).
  - a secret the operation takes is typed by the person (SEC-I8); a secret it issues is shown to the person only
    (SEC-I9).
- **See**: UX-I1 (a console write's card and screen) · UX-I8 (when a read earns a screen)
- **Why**: the person's part in an admin operation is the judgment and the confirmation; the reading behind it (a turn's
  trace, a Training Set, a diff) is what an agent reads and a screen can only dump. An operation only on a screen is
  one an agent cannot help with. Permission settings and fences were once kept on screens on the reasoning that a
  conversation could widen its own reach, but the person confirming the card holds the same roles as the person on the
  screen and sees what changes before it runs, so the screen guarded nothing the card does not. A second approver or a
  new sign-in for the widening direction would judge one act differently per door (UX-I2) (ADR
  [pcz014](../adr/pcz014-quvibot-is-the-door-of-every-screen-operation-permission-settings-and-fences-included.md)).
  Uploading a file the person already holds, or downloading the Version, is faster to click than to ask for (ADR
  [n98w15](../adr/n98w15-semantic-layer-file-import-and-export-stay-on-the-screen.md)). Asking people for an inquiry
  purpose is a choice about the chat screen, made where its other questions are set (ADR
  [6wq3pk](../adr/6wq3pk-inquiry-purpose-stays-off-quvibot.md).
  The principle outlives the name it was first written under: the agent that the console tools served is no longer
  named, and the screen is a subset of the tools (ADR
  [2nftij](../adr/2nftij-the-screen-is-a-subset-of-the-tools-and-the-agent-that-carried-them-is-not-named.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `ApiKeysSettingAreaTest` · `DecodingRuleColumnProfileTest` · `DetectionReviewTest` · `DocumentQueryCardHandlerTest` · `EditUniversesHandlerTest` · `EvalCaseImportIsAnOperatorToolTest` · `EvalRunStopAndDeleteAreOperatorToolsTest` · `ImportTablesHandlerTest` · `ListFolderPartTest` · `PermissionSettingAreasTest` · `QueryGuardButtonsTest` · `SettingAreaCardTest` · `SettingsToolsTest`
<!-- /generated -->

#### UX-I21 · One place decides the chat commands, and the composer and `/help` show that list
- **Applies to**: the chat screen's slash commands
- **Rule**: one place decides the list of chat commands, and the composer's autocomplete and `/help` show that list. The list: `/resume` `/clear` `/compact` `/context` `/help`. The command router takes every command on the list except `/compact` and `/context`, which are the conversation session's own and go to it as plain text. If the commands the router accepts and the list diverge, the list is what gets fixed.
- **See**: UX-I7 · UX-I15 · CCH-C1
- **Why**: the list once lived in a chat app's registration console, a human procedure, and nobody knew when it diverged from the code. One list in the code is the source of truth for autocomplete and help.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I22 · The operator tools are an explicitly chosen subset of quvi-data core, never derived
- **Applies to**: every quvi-data core service op that could become an operator tool
- **Rule**: a new service op is not offered by default. Offering it is an explicit decision on four criteria:
  1. **Reversibility** — can Branch isolation or self-scope recover the effect?
  2. **Blast radius** — how large is the impact on other users, the system, production?
  3. **Audit sensitivity** — is the record of "who did exactly what" the essence of the op?
  4. **Payload size** — do input and output fit naturally in an LLM context?

  One service op need not be offered on both channels (agent tool, web admin screen) at once.
- **Why**: one backend owner serves every channel, but front-end exposure is per channel. Ops suited to autonomous LLM
  calls differ from ops suited to explicit operator input, and automatic derivation loses on safety, LLM ergonomics and
  operational risk alike. Claude Code does not expose every shell command either: an agent's tool surface is curation.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentStepConfig#linkedToolDefinitions`
- **Tests**: none
<!-- /generated -->

#### UX-I23 · A list screen's filter state lives in the URL, except values whose number depends on the data
- **Applies to**: each filter condition of a list screen
- **If all**:
  - the number of its values does not depend on the data (a scalar the user picked: tab, search term, sort, page)
- **Then**: carry it in the query string. That URL is the screen's canonical state, so reload, back and link sharing
  are the browser's job.
- **Otherwise**: (an id list and the like) do not carry it in the URI; make the server know it itself (join,
  EXISTS).
- **Why**: two different constraints. Edge devices block *methods* (PUT, DELETE), not query strings, so lookups stay
  GET. URI length incidents came only from data in the URI: the VOC filter sent N workflowIds, got a 500 cap, and the
  cap silently dropped old VOC; a few typed scalars come nowhere near a cap. Trap: the signal is not "the parameter
  is long" but **"I cannot count the parameters"**. What you cannot count gets a cap, and a cap always yields
  silently wrong answers.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `EvalCaseSearchServiceTest` · `VocMarksOfASessionTest`
<!-- /generated -->

#### UX-I24 · Leaving a screen that holds unsaved work confirms first
- **When**: something is about to drop a screen's unsaved work: in-page navigation that replaces the edit, a Branch
  switch, logout, a language or name change, reload, closing the tab or window, going to another page
- **Evaluation**: first matching row, top to bottom

| # | Condition | confirm |
|---|---|---|
| 1 | no screen on the page holds unsaved work | no |
| 2 | the app performs the move: in-page navigation, Branch switch, logout, language or name change | yes, naming what would be lost, **before** any server call; declining sends nothing |
| 3 | otherwise | yes, as far as the browser lets a page ask (reload, closing, an address the browser follows); not again for a move the person already agreed to in row 2 |

- **Also**: a field holds unsaved work as soon as its value differs, not only once the person leaves it.
- **See**: CW-I18 (the report in the chat workspace)
- **Why**: each screen guarding itself missed the moves the shell owns (Branch switch, logout), which cannot see the
  screen's edits, so typed work was lost without a word. Asking after the server call leaves nothing to stay for: the
  session is gone or the Branch pointer has moved under the screen. Counting "touched" instead of "differs from what is
  stored" asks after saving, and people learn to agree without reading.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I25 · A dialog holding a person's work closes only when they mean it
- **Applies to**: a dismissal or a save outcome reaching a dialog, on any screen
- **Evaluation**: first matching row, top to bottom

| # | Condition | close |
|---|---|---|
| 1 | the dismissal was meant for another dialog opened from it | no: one dismissal closes one dialog |
| 2 | the dismissal was accidental (a stray gesture the person did not aim at closing) | no |
| 3 | it holds a result shown only once, not yet taken | no: dismissals do nothing |
| 4 | its save failed **or** was cancelled (the server refused it, the person declined a confirm the save asked, the person backed out of choosing a Branch) | no: every value stays, and the person is told the reason (backing out of choosing a Branch has already warned) |
| 5 | a dismissal of an edit dialog where a field differs from its opening value | confirm first; close only if the person discards |
| 6 | otherwise | yes: an untouched dismissal, a save that succeeded |

- **Also**: dismissing a dialog does nothing else on the page; it does not stop a running console conversation turn.
- **Why**: what a person typed into a dialog exists nowhere else until it is saved. A stray gesture, a dismissal that
  also reached the dialog it was opened from, or a dialog that closed before its save was refused each threw it away
  with no way back. Generated passwords are gone for good once their dialog closes. Asking only when something changed
  keeps an untouched dialog as quick to leave as before.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-I26 · The character stands at the top of the agent's conversation, and only there
- **When**: a conversation screen opens
- **If any**:
  - it is a new conversation not yet begun
  - it is the person's default chat
  - the person keeps no default chat, and it is a conversation with the agent
- **Then**: show the character at the top middle of the conversation, in a round of the brand colour, its label under
  it. What is said passes beneath it, and it takes no press.
- **Otherwise**: it is not there: a conversation other than the default chat of a person who keeps one, a room between
  people, and every other screen.
- **Also**: it is decoration. Whatever it shows, the conversation also says in words, and a screen reader passes over it.
- **See**: UX-I27 (what it does) · QRG-I7 (the product's name)
- **Why**: the person sees at a glance what the agent they talk to is doing. A sign that only the character gave would
  be lost on whoever cannot see it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/NewConversation.tsx` · `quvi-web/frontend/src/session/SessionMascot.tsx` · `quvi-web/frontend/src/session/SessionScreen.tsx`
- **Tests**: none
<!-- /generated -->

#### UX-I27 · The character shows one mood, chosen by what the conversation is doing
- **Applies to**: the character, wherever it stands (UX-I26)
- **Evaluation**: first matching row, top to bottom

| # | Condition | play | label |
|---|---|---|---|
| 1 | a card or a question waits for the person | hops three times, each higher, then stands tall with eyes wide and the hanging ear flipped up | 대기 중 |
| 2 | a tool runs in a turn the conversation shows | head down, nods fast, the eyes running along lines | 일하는 중 |
| 3 | a turn the conversation shows runs with no tool | head leant, two round eyes growing in turn | 생각 중 |
| 4 | a failure stands on the screen | ducks out of sight, then only the eyes peek out | the product's name |
| 5 | words stand in the message box and the person typed within the last 4 s | ears up, leans its head, nods | 듣는 중 |
| 6 | an answer was completed within the last 3.3 s; a turn that failed or was stopped completed none | floats up flapping its ears, eyes smiling | the product's name |
| 7 | nothing has happened for 90 s | nods off, starts awake, shakes its head | the product's name |
| 8 | otherwise | breathes, blinks, twitches an ear | the product's name |

- **Also**: when it first appears in row 8 it comes up from below, leans its head and hops. One mood flows into the next
  without a cut. For a person who asked for less motion it stands still in the mood's pose. The labels follow the screen
  language (UX-I16).
- **See**: UX-I26 (where it stands) · QRG-I7 (the product's name)
- **Why**: a card comes first because only the person can move it on, and a running turn comes before an earlier
  failure because it is what happens now. Joy over a turn that brought no answer, or thought over one the person is not
  shown, would tell them something untrue.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/components/Mascot.tsx` · `quvi-web/frontend/src/session/mascotMood.ts`
- **Tests**: none
<!-- /generated -->

#### UX-I28 · A confirmation card says in the person's words what a press does, and folds only what it does not change
- **Applies to**: every card on which a person approves a write: an operator tool's (MSF-C16), a data-surface or screen tool's
  (MSF-C8), a secret card's page (MSF-C9), and one quring-agent raises itself
- **Rule**: in this order, in the language of the person who presses (UX-I16):
  1. one sentence that says what the press does, naming the thing it does it to;
  2. what follows from it, if anything does;
  3. a table of `item · now · after`, one row for each value the write changes. The item and its values are words a person reads,
     never a field name, an enum code, a cron expression or JSON;
  4. what the write carries along that is no changed value (the objects a delete takes with it, the SQL it runs);
  5. the warning.
- **Also**:
  - Two things are folded, and one press opens them: the items the write leaves as they are, and the stored values and the tool's
    name behind the words. Nothing else is: a warning, a deletion and a changed item always stand open.
  - A value that has no words stands as it is stored. A card never leaves it out and never guesses at its meaning.
  - What the card shows is what is written: every value the write changes has its row, also one that is emptied.
  - Every sentence exists in every screen language (UX-I18), and a customer's own names and values stand as they are written.
  - A client that draws no table gets the same content as text, with each stored value beside the words that stand for it (MSF-C8).
  - The card of a server that sends only text shows that text as it came, under the server's name.
- **See**: UX-I6 · UX-I16 · UX-I18 · UX-I20 · MSF-C8 · QAP-I7
- **Why**: the press is the person's judgment (UX-I6), and nobody can judge `scheduleCron: 0 17 2 * * WED,FRI`. The card was once the
  agent's preview shown to a person, so it spoke in field names; the agent reads those from the tool's result and the person
  reads the card (ADR [w8k3tc](../adr/w8k3tc-a-confirmation-card-carries-its-content-as-data-in-the-persons-words.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `CardSpeech` · `CardValue` · `CardWords` · `ConfirmRequiredData` · `McpCard` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/AreaSupport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ConfirmCard.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ServerCard.java` · `quvi-web/frontend/src/components/ChangeTable.tsx` · `quvi-web/frontend/src/session/ConfirmationCard.tsx`
- **Tests**: `CardWordsTest` · `CardsSpeakThePersonsWordsTest` · `CronSaidTest`
<!-- /generated -->

## 4. Contracts

#### UX-C1 · Deciding a new capability's outlets
- **When**: a capability is created
- **Rule**: judge in this order. The caller is guaranteed that *the order is fixed and each step's
  answer decides the next*.
  1. **Does an outside system call it, and can its shape be kept?** Expose an external API only if
     both are yes; the default is no (UX-I3 · UX-I4).
  2. **Read or write?**
  3. **A read judges each outlet separately** (UX-I1). Offer a tool if an agent has a value to read,
     adding to an existing tool or not by UX-I5. Show a screen if a person has a reason to see it
     directly (UX-I8). If both, both.
  4. **A console operation goes out as an operator tool** (UX-I20). A write a person is responsible for, or one
     not yet worth leaving to the agent, is a confirmation card the person confirms, and the first never
     reverses (UX-I6). Any other write has one outlet per channel (UX-I1).
  5. **If a screen is added beside it: which bundle** (UX-I12), **whose bundle** (UX-I13), **does the
     concept exist for that audience** (UX-I10).

  How the screen holds it inside the bundle is not decided here; the `/frontend-component` skill guides it
  (UX-I14). This procedure never asks about slash commands; one is attached separately after step 3 creates a
  tool (UX-I7).
- **Why**: a fixed order keeps the answer from being taste (§1).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

#### UX-C2 · Adding an agent tool
- **When**: an agent tool is added
- **If all**:
  - it is not called on nearly every task
- **Then**: defer it
- **Otherwise**: it may be Resident
- **See**: UX-I5 (compare it with existing tools first, to merge or split)
- **Why**: Resident cost falls on every call, used or not.

<!-- generated: spec-links — do not edit -->
- **Code**: `ToolDeferral` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `ToolDeferralTest`
<!-- /generated -->

#### UX-C3 · A setting screen is reached by its sidebar bundle's tool pair — its settings, records and buttons — one area at a time
- **Applies to**: reading and changing a console setting through the operator tools: a Version's settings (the Effort
  Preset switch and default, agent runtime values, grading defaults), the Universe's and the deployment's values on the
  Settings screen, and the settings of the other screens (Notification recipients, conditions and mail, MCP Event
  conditions and subscriptions, DB Sources, MCP Servers, announcements, Starter Questions, Drift Watch, Custom Roles,
  Approval Rules), secrets included
- **Rule**:
  - **a change to a console setting is a confirmation card the person confirms**, never a write the agent makes; each
    screen also writes it, on the same core path with its roles and approval steps (UX-I20, UX-I6).
  - **one tool pair per sidebar bundle** — a read tool and a card tool serve every setting area of the bundle (UX-I12):
    `ReadResources`/`EditResources` the Resources bundle and the setting screens outside a bundle (Users, and the
    Settings screen's Universe and deployment values), `ReadQuFeed`/`EditQuFeed` the QuFeed bundle (MCP
    Events, Notifications). An area belongs to exactly one pair; called on another pair, it is refused with the pair
    that holds it.
  - **the Context bundle keeps a tool per screen.** A setting area of a Context-bundle screen is taken by that screen's
    own tool with an `area` argument — the same area, view, op and test as on a setting pair — and a call without `area`
    is that tool's own work: Agent and Context on `ListContexts`/`EditContext`, Version (with the Settings screen's
    Version values as area `settings`) on `ReadVersions`/`EditVersions`, Eval on `ReadEval`/`EditEval`, the
    Semantic Layer's settings, with the reads of the Semantic Layer and Analysis Evidence screens (SL-C15, SLR-C42), on
    `ListTables`/`EditTable`. A Context-bundle screen no tool reaches gets a pair of its
    own: `ReadProspector`/`EditProspector`, `ReadStarterQuestions`/`EditStarterQuestions`. A screen tool that takes an
    area is loaded for the roles that save on that area's screen too, and the area judges its own roles. Where the role
    table puts its Suggest tool in its place (a Universe Admin or System Admin without a Semantic Layer level and
    `EditContext` or `EditTable`), the screen tool stands beside the Suggest tool for its areas only: a call without
    `area` leaves a Suggestion as the Suggest tool does and writes nothing.
  - **data work is a pair of its own** — work whose definition is too large for an area's row and whose runs pile up:
    `ReadPipelines`/`EditPipelines` (DP-C1), as Code Mapping has its own. Its one area is implied, so it takes none.
  - a pair over a bundle or a screen is named `Read…`/`Edit…`; reading one item is `Get…`, a list `List…`.
  - an area is one screen: its settings, the records it shows and the buttons it has, read and run through that
    screen's core path with that screen's roles. A new area, a new record view or a new button on an area adds no
    tool. The Settings screen's own values are split by axis: the Universe's and the deployment's on the Resources pair,
    the Version's on the Version tool.
  - the read lists the areas the person reads in this deployment, each with what it changes, its views, its
    operations, its tests and whether the person may change it. Reading an area gives its rows with the identifiers
    the card takes and the fields it takes: their type, whether one is required, whether it is a secret, and the
    values allowed. A view gives one of the screen's records (a history, a log, a run's result) with that screen's
    filters and paging. An area of a feature switched off in the deployment is neither listed nor taken, as its screen
    does not open.
  - the card does one operation on one area per call: a change to one row, showing each changed field's current and
    new value, or one of the screen's buttons (run now, test send, review, restore), showing what it acts on.
    It is raised only for a person holding the role the area's screen gives that operation, and confirming it is
    judged by the confirming person's own roles (MSF-C16).
  - an approval step the screen has stays: a change that is a request on the screen is a request on the card, and
    judging it is its own card, never confirmed by the requester.
  - permission settings and the fences agents work inside are areas like any other, read and changed on their screens'
    paths and roles (UX-I20).
  - a field marked secret takes no value from the agent (SEC-I8); a value the area's save issues is shown to the
    person only (SEC-I9). On MCP both happen on a QUVI page the client links to, so a setting that needs a secret is
    done there as on the screen (MSF-C9).
  - reading one row of an area by its identifier gives the row in full, as its screen shows it opened: an MCP Server's
    version history and the tools found on it, where a Webhook is used.
  - an area whose items Resources Version records (Semantic Table Owners, DB Source and its Execute as subject, Pipeline,
    MCP Server, Tool Policy, Guardrail, API Key, Request Attribute name mapping) has its history as a view: the entries
    newest first, one entry's before and after, and the shapes in force at a time, never a secret value. Its restore
    is one operation of the card tool taking one entry, and an MCP Server has that restore only. The whole log, every
    item together as the Resources Version screen lists it, is a read-only area of its own (RV-C9); who did what beyond
    these items' shapes is the Audit Log's read.
  - a screen that only shows (Resources Version, License) is an area with no operation: it is listed and read like any
    other, under that screen's roles, and the card tool refuses it as read only (RV-C9, DEP-C7).
  - a screen's test button (a connection test, a preview, a condition test) is an operation of the card tool that
    raises no card: it stores nothing, so it runs at once, as the person calling, with the role the screen's
    test button needs. It takes no secret; a stored row's secret is used. It may reach the
    LLM provider, the customer DB or a remote server. A test send, a restore and a run-now are card operations.
  - a card or Audit Log line under a former name keeps reading: a card of a former pair (`EditSettings`, or a pair an
    area has since left) is applied by the tool that holds its area now, an area's former name is read as its current
    one, and the Audit Log keeps its former-name rules beside the current ones. A Tool Policy stored for a former tool
    holds for every pair it became; a node that carried a former tool carries every tool split from it.
- **See**: UX-I20 · MSF-C16 · MSF-I15 · UX-I5 · UX-I12 · UX-I20 · SEC-I8 · SEC-I9 · DP-C1 · RV-C9 · DEP-C7
- **Why**: a setting screen's records and buttons are the same screen as its settings. A tool per question put one
  screen behind two to seven tools, and the descriptions had to say which of them holds what (ADR 8gqjgu, ADR 9rtxtt).
  One pair for every area went the other way: at 59 areas its description filled the column, and before a Deferred
  tool is expanded the agent sees only its name and its group's sentence, so a question about a failed Pipeline run
  never led to "settings". A bundle is the screens one job needs, so a pair per bundle asks the agent the question a
  person asks when choosing the menu, and stays three pairs, not thirty (ADR fhzxrx). A test changes nothing a person
  would confirm, so a card for it would only add a press; what goes out to someone or puts back a version waits for one.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchWriteTools#AREA_HOSTS` · `ConfirmCardApplyService` · `EditSettingAreasHandler` · `ReadSettingAreasHandler` · `ResourcesVersionPart` · `SeedLoader` · `SettingArea` · `SettingAreaEdit` · `SettingAreaMount` · `SettingAreaRead` · `SettingBundle` · `SettingEvalRun` · `SettingToolsPolicyMigration` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `AgentWiringSettingAreasTest` · `BranchAutoCloseSettingAreaTest` · `DetectionReviewTest` · `EditSettingAreasTestOpTest` · `GuardrailEventsViewTest` · `PermissionSettingAreasTest` · `QueryGuardButtonsTest` · `ResourcesVersionsAreaTest` · `SettingAreaCardTest` · `SettingAreaMountTest` · `SettingAreaResourcesVersionTest` · `SettingBundlesTest` · `SettingToolsPolicyMigrationTest` · `SettingToolsWiringMigrationTest` · `SettingsToolsTest` · `VersionCustomContextSettingAreasTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### UX-A1 · The same capability on a tool and on a screen is normal, for reads only
- **Applies to**: a read with two outlets (UX-I1)
- **Rule**: the execution trace is the case: two outlets give one fact for different reasons, one for
  an agent to read, one for a person in a hurry.
- **Why**: each outlet has its own reason under UX-I8.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetWorkflowTraceHandler` · `TraceController` · `TraceReadService`
- **Tests**: `TraceAgentOutletCarriesSubRunsTest`
<!-- /generated -->

#### UX-A2 · A screen's capability keeps its logic outside the screen
- **Applies to**: capabilities on screens, above all those shown under a temporary refusal (UX-I6)
- **Rule**: looking only at the screen, the logic seems absent. That is intended.
- **Why**: see UX-I6.

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService`
- **Tests**: none
<!-- /generated -->

#### UX-A3 · The same capability has a write outlet on each channel
- **Applies to**: a write offered on more than one channel
- **Rule**: one outlet per channel is normal under UX-I1: a screen on each channel that draws one, and a handle on a
  channel that cannot. Counting gives two; inside one channel it is always one, and every outlet calls the same
  core logic (UX-I2).
- **Why**: see UX-I1.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-A4 · Some audiences have no screen at all for a concept
- **Applies to**: an audience for whom a concept is abstracted (UX-I10)
- **Rule**: not a permission block: the concept is not in that person's world. Blocked and
  nonexistent are different things.
- **Why**: see UX-I10.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-A5 · Korean screen sentences carry English product vocabulary
- **Applies to**: Korean screen strings ("Semantic Layer 에서 Expression 을 고칩니다")
- **Rule**: this is UX-I17, not a missed translation; translating it "naturally" reverses the decision.
  In one file, comments are Korean while string-file keys are English.
- **Why**: their readers differ: comments go to maintainers, sentences to the person at the screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/check_glossary.py`
- **Tests**: none
<!-- /generated -->

#### UX-A6 · Product vocabulary stays protected from translators even with a chosen language
- **Applies to**: product vocabulary on every screen
- **Rule**: it stays protected from browser translators on English and Korean screens too, though that looks useless
  there.
- **Why**: a user of another language may still turn on a translator over either language, and the vocabulary must
  come through unchanged (UX-I17).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-A7 · Tool placement and prompt and response format tags are edited with the node wiring
- **Applies to**: which node uses a tool, and which agent a prompt or response format is tagged for
- **Rule**: which node uses a tool is node wiring itself, so it is edited where the wiring is: as a
  confirmation card the person confirms, and on the Agent screen's node editing beside it (UX-I12, UX-I20); no
  argument of a context edit decides it. Tools carry no agent-level tag: execution reads only the node's list, and
  choosing agent candidates first would state one fact twice. The only consumer of prompt and response format
  agent type tags is the grouping of the Agent screen's prompt and response format lists, so the tags are
  edited with that wiring, on the Branch like other version wiring: by card, or on the Agent screen.
- **Why**: the consumer decides the place (ADR hnd7rh). Wiring a tool onto the agent's own node widens what the
  conversation reaches, which is why it is a card under the confirming person's roles, never the agent's own write
  (ADR pcz014). The tags' filter was once a console slash
  command's list; when that command went (UX-I7), the filter moved to the screen, later became the
  list's grouping, and the edit followed
  (ADR [bolsc0](../adr/bolsc0-quvibot-context-slash-is-removed-and-the-context-button-edits-your-own.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextEditController#updatePromptAgentTypes` · `ContextEditController#updateResponseFormatAgentTypes` · `EditContextHandler` · `NodeEditorService#apply`
- **Tests**: `AgentWiringSettingAreasTest` · `EditContextHandlerTest`
<!-- /generated -->

#### UX-A9 · An overlay only operators keep sits on the operator's settings screen
- **Applies to**: a Universe Admin's Prospector overlay for their own turns (UNI-I17)
- **Rule**: it is on the Prospector screen, read against the Universe default it overlays, not on a personal
  screen. The default and the overlay are each a write a person is responsible for: as a confirmation card
  the person confirms, with the Prospector screen beside it on the same core path (UX-I20); no external API (UX-C1).
- **Why**: only people holding the Universe Admin role keep one (UNI-I10), and they are exactly the people that
  screen admits; the overlay is read against the default it overrides. No personal screen in the admin console holds
  settings it would belong with.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProspectorController`
- **Tests**: none
<!-- /generated -->

#### UX-A10 · A deployment-wide floor sits on the screen of the settings it floors
- **Applies to**: Anomaly Watch's deployment floor (`anomaly_watch.md` AW-I8)
- **Rule**: it is on the Prospector screen, read with the Universe rules it floors, writable by System Admin only
  and read-only for Universe Admin and Auditor. It is a write a person is responsible for: as a confirmation
  card a System Admin confirms, with the screen beside it on the same core path (UX-I20); no external API (UX-C1). The same screen shows the coverage of Prospector's Detection reading (what was read,
  failed, skipped, waiting) so that no Detections can be told apart from turns that could not be read.
- **Why**: the floor is read against the rules it limits, and the people who tune those rules must see what they cannot
  go below. A Universe-scoped screen holds a deployment-wide value here because no deployment settings screen
  holds settings of one feature's rules.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### UX-A11 · The MCP connection details are a screen though read once and not urgent
- **Applies to**: the MCP connection details in the person's own settings (the chat settings; on quring the card
  the agent puts up, QRG-I9): the address, the configuration JSON, the tools this person may call there, and its connection guide
- **Rule**: it is a screen, against UX-I8. It falls under the chat floor (CW-I13), open to everyone by default,
  and absent where the MCP server is off. The tool names in it follow the tool names floor; below that floor the
  details say what each tool does, without its name.
  - The connection guide is part of the same details. It says that no key is issued (the person signs in and allows
    once), what that allow screen asks, how each common MCP client is connected with this deployment's address
    filled in, and what to do when connecting fails.
  - On quring the details name every address the deployment added for the token issuer to mint tokens for, in
    address order, then the address of quring's own MCP Server while it is open (AGH-I41); the person picks one and
    the rest of the details follow it. They show no tool list: quring has none for an address it only mints tokens for,
    and its own differ by the person's roles. With no address to name the details say so.
  - When the address cannot be reached from the internet (it is not https, or its host is a private address or an
    internal name), the guide says so for the clients that connect from the internet. The judgment reads the
    address only; an address it cannot rule out gets no warning.
- **Why**: an outside agent can call nothing before it is connected, so no tool can carry the address; the screen
  duplicates nothing, which is what UX-I8 guards against. Tool names are hidden below that floor because SQL and tool
  names are absent from that person's world (UX-I10); Tool Policy decides only who may call a tool (UX-I13). Connecting
  by sign-in and consent (MSF-ID1) is still unfamiliar, so people ask for a key that does not exist; the guide answers
  that before they ask. A wrong warning would turn away a connection that works, so the warning speaks only when the
  address alone proves it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpConnectionService#reachableFromInternet` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccountController.java` · `quvi-web/frontend/src/account/McpConnectionModal.tsx`
- **Tests**: `McpConnectionInternetReachabilityTest`
<!-- /generated -->

#### UX-A12 · Drift Watch's switch is on the Semantic Layer screen
- **Applies to**: a Universe's Drift Watch switch and its DB Source switches (`semantic_layer.md` SL-C13)
- **Rule**: they are on the Semantic Layer screen, with the reads and flags they produce, not on the Settings
  or DB Source screen. Each is a write a person is responsible for. The switches go out as a confirmation
  card the operator confirms, with the screen beside them on the same core path (UX-I20, UX-C3). None has an external
  API (UX-C1). There is no read-now button on either: turning a switch on reads at once (`semantic_layer.md` SL-I67).
  The screen's hand-off to the agent is a draft the person sends, not a second outlet for any of them.
- **Why**: turning it on and reading what it found are one job (UX-I12), and notices and drafts point at it by its
  address (UX-I14). The Settings screen holds deployment-wide values with nothing to read with them, and a DB
  Source can sit in several Universes, so its screen cannot say which Semantic Layer a switch compares with.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlDriftWatchController`
- **Tests**: none
<!-- /generated -->

#### UX-A13 · The switch that refuses statements outside the semantic schema is on the Settings screen, with the other Version settings
- **Applies to**: a Version's setting whether statements that reference anything outside the semantic schema are
  refused (`semantic_layer.md` SL-I69, `universe.md` UNI-I9)
- **Rule**: it is on the Settings screen with the other values of the Version (Table top-K, custom context), and
  follows them: read-only to a person without the Semantic Layer's write role, and a save on main asks for a Branch.
  Switching it to allow requires the person's explicit confirmation first, after being told that hidden columns' values
  can then go out unmasked. It is a write a person is responsible for: as a confirmation card the person
  confirms (UX-C3), with the Settings screen beside it on the same core path (UX-I20), and no external API (UX-C1).
  The card switching it to allow carries the same warning, and confirming it is the explicit confirmation.
- **Why**: the values the queries of a Version run under are read and tried together (UX-I12), and a value of
  the Version moves by branch and Pull Request like its neighbours. The agent never switches it itself: only a person
  holding the Semantic Layer's write role confirms the card, as on the screen (ADR pcz014). The confirmation, because
  allowing is the direction that loosens.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditSettingAreasHandler#KEYS`
- **Tests**: `SettingsToolsTest`
<!-- /generated -->

#### UX-A14 · Integration guides are read on the screen where the integration is set up
- **Applies to**: the guides a customer needs to connect another system to this deployment — calling the API, connecting
  an IdP, providing an MCP Server
- **Rule**: each guide opens from the screen where that integration is set up (API Keys, Users, MCP Servers) and is
  not kept as a document outside the product. Values that differ per deployment and that the deployment
  knows (addresses to register, whether a door is on) are shown filled in; a value it cannot read says so instead of
  staying blank. The guide can be printed on its own, so an operator can hand it to a developer without an account.
- **Why**: a document in the repository never reaches the customer, and a copy sent by hand drifts from the product. Its
  readers seldom hold an account, so the hand-over is printing; a blank slot would be copied into the IdP as an empty
  value. It is a screen against UX-I8 because no agent can be asked before the integration exists.

<!-- generated: spec-links — do not edit -->
- **Code**: `RemoteMcpServerController#list`
- **Tests**: none
<!-- /generated -->

#### UX-A15 · The approval screens sit with the people who do each part
- **Applies to**: Custom Roles, Approval Rules, and a Masking release request with its decision (`approval.md`)
- **Rule**:
  - Custom Roles are a tab of the Users screen: the place where roles are given (UX-I13). Only an Access Admin writes
    them (AP-I2); a Universe operator reads them to choose a decider.
  - Approval Rules are a window of the Universes screen, for the Universe the person operates and no other: a rule is
    one Universe's setting, set where the Universe is.
  - a person asks for a Masking release beside the result table on the conversation screen, and follows their own
    requests under Settings ▸ Mine as My release requests. A decider decides under Settings ▸ Mine as Requests to
    decide, shown only to those an Approval Rule names (AP-I4).
    On quring there is no Mine tab (QRG-I8): a person asks the agent for their requests and for those waiting on their
    decision, and the result line in the conversation still opens a request.
  - the deciding place is not Inbox: a decider may hold only a Custom Role and no console role (AP-I1), and an item of
    Inbox is an Issue.
  - the writes of the first two are operator tools, setting areas `customRoles` and `approvalRules`, with the screens
    beside them on one core path (UX-I20). Asking and deciding are the person's own act on the conversation screen
    and have no setting area. Only the external source's signed callback goes outside (AP-C2); nothing else is an
    external API (UX-C1).
- **See**: UX-I12 · UX-I13 · UX-I20 · AP-I2 · AP-I4
- **Why**: each part goes where its people already work. The roles are given by those who give roles, the rule is set
  by those who run the Universe, and the asker and the decider, who may hold no console role, come through the
  conversation screen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Visual style, layout, parts, colour**: this domain decides only which door; the
  `/frontend-component` skill guides authoring parts. The frame every screen shares, its tokens, time display and
  shortcuts: `app_shell.md`. The character is the one exception (UX-I26, UX-I27).
- **Whether an answer is right, and whether the user can check it**: verification surfaces, a separate domain.
- **Roles and the permission model**: who reaches what belongs to `auth_and_roles.md`. This domain
  decides only that roles are not used to divide screens (UX-I13).
- **Whether to build a capability at all**: each domain decides; this one decides only where it goes out.

## Appendix

### Open questions

- **May a deployment turn the character off or change it?** Whether it belongs with the name and look a deployment
  sets (QRG-I7) has not been decided.
- **How many bundles are there?** How many groups UX-I12 yields over today's screens, and how they
  mesh with UX-I13's three kinds of knowledge, has not been counted.
- **A guideline checklist for selective offering (UX-I22)**: an operating checklist that applies the four criteria
  (reversibility, blast radius, audit sensitivity, payload size) at PR time — a PR template, a rationale written in the
  tool declaration, and the like.
