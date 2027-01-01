# App shell — Business Intent

> ID prefix: SHL
> Related: `ui_ux.md` (UX-I16 — language and dark mode per person · UX-I14 — a screen's inner structure), `console_chat` (the chat screen), `ui_glossary.md`

## 1. Purpose / Why

Every screen a person opens in the browser sits in one frame that the shell draws and keeps while screens change. Screens that drew their own frame or colours would look like several products, and a reload on every move would lose what the frame holds. This domain fixes what screens share: the frame, how it forks by width, the swap between screens, design tokens, and the display settings the shell carries to every screen. Which door a capability goes out through is `ui_ux.md`; what a screen shows inside is the `/frontend-component` skill's.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| draw | Produce a screen or part of the frame in the browser. |
| swap | Replace only the screen inside the frame, keeping the frame. |
| navigate | Load a page from the server; the shell starts over. |
| fold | Narrow the rail to a strip of icons on a wide window; put it away, leaving only its fold button, on a phone. |
| step aside | Fold the work pane to leave the conversation room, without keeping it as the person's choice. |
| pin | Fix a time zone on the account in place of the browser's. |
| unpin | Follow the browser's time zone again. |
| send | Make a request to a registered MCP Server, from quring itself or through the maker's PC. |
| tell | Say in the turn, to the person, the model or both, that a request was not sent and why. |
| speak | Say everything the app itself says in one language. |

### Other terms

- **Frame**: what every screen shares — the page head, top bar, rail, tab bar, body column and the overlay layer (sheet, modal, toast).
- **Shell**: the part of the browser UI that draws the frame and the screen in it, for the life of the document.
- **Rail** (the side bar): the frame's left menu. **Tab bar**: the row of tabs at the bottom of a narrow window. **Sheet**: the action list that rises from below on a narrow window; on a wide one it is a centered modal.
- **Default chat**: the one conversation that manages the person's others, while they have it on (SBS-I1).
- **Work pane** (작업창): the list of the person's AI sessions, between the rail and a conversation.
- **Side panel**: the one panel at the right of a conversation — a result, the work log of a turn, or an opened turn.
- **Live stream**: the stream the shell keeps open from the server; it says what changed and the front-end stamp of the deployed release.
- **Design token**: a named style variable for a colour, radius or font, named target (fill, text, border) – role (brand, primary, danger…) – variant (weak…).
- **Theme**: a complete set of values for every colour token; light and dark are the themes a person chooses (UX-I16).
- **Display settings**: a person's own choices the shell applies to every screen and keeps on the account — time display, time zone, shortcuts, besides language and dark mode (UX-I16) — and those of the chat screen: the side the chat sits on (left by default), where a result opens (the Chat Workspace by default, or inside the chat), whether follow-up questions show (on by default) and the effort level a new conversation starts with (none chosen: the preset's own).
- **Timestamp**: a time shown by itself as when something happened; a time inside a sentence (a deadline) is not one. **Time display**: the date and time, or the time since.
- **Shortcut**: a key combination bound to one action of the shell.
- **Shell screen**: a screen the shell draws itself, in its own code, not as an App.
- **Extension**: what one deployment adds to the product — tools, presets, Apps — and that the product does not ship. An App an extension adds is an extension's App.

## 3. Invariants

#### SHL-I4 · Every screen is drawn only from the shared frame and the shared token sheet
- **Applies to**: every screen the shell draws
- **Rule**: a screen is drawn only from the frame's shared pieces (head, rail, top bar, tab bar, overlay) and the shared token sheet. Those pieces and the screens' look are web_quvi's, copied into quring-web: the same classes, measures and behaviour, with colours, radii and fonts mapped to the token sheet. A screen's own style lives inside that screen and uses design tokens only.
- **Why**: two frames look like two products, and web_quvi's look is the one customers already use.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SHL-I6 · The frame forks on width, and the body is one centered column
- **Applies to**: the frame at each window width
- **Rule**:
  - at 767px and below (a phone), there is no top bar or bottom tab bar: the rail starts folded, and unfolded it lies over the screen as a panel that dims the rest and folds again on a press outside it or on picking a row. What is folded or unfolded on a phone is not kept;
  - at 768px and above, the rail stands at the left of the body; its width is dragged between 224px and 448px, a double press restores the default, and the width is kept in this browser;
  - at 900px and above, a modal is centered, with a PC density (type, row padding, buttons and corners overridden smaller than the phone's);
  - at 900px and above, the body is a single centered column at most 1360px wide on every screen. The only side-by-side layouts are screens that explicitly place two equal groups next to each other;
  - at 768px and above, the fold button narrows the rail to a strip of icons 64px wide; each icon names its row on hover, and the account row stands in it as buttons. The fold is kept in this browser and holds on every screen;
  - the rail holds, top to bottom: the default chat (a new conversation while it is off), 메시지 (MSG-I22), 둘러보기, 에이전트 설정 for who may change them, 서버 and Audit Log for who may see them, the apps that stand on it (QAP-C7), 새 앱 만들기, and the messages to check (CVL-I17), which the strip of icons keeps as icons. Its foot is the account: the person's name, the theme, logout, and the desktop app or its update when there is one. A press on the name shows the person's own settings as they are now; the panel changes none of them: each one's change begins the request in the input of the default chat, or of a new conversation while it is off, and the person finishes and sends it. It lists no session but those to check;
  - 새 앱 만들기 opens the default chat, or a new conversation while it is off, with the request begun in the input; the person finishes and sends it;
  - the places with the apps, and the messages to check, scroll each within its own part, whose scrollbar shows for as long as it overflows and moves no row, so many apps never push the messages out of sight, 새 앱 만들기 is always in view, and a short window or a zoomed page keeps the foot (account, settings, logout) in reach;
  - those two parts have half the height each. Places and apps that need more take what the messages leave of theirs, and never less than half goes to them; when they fit in their half, the line between the parts does not move with the messages. While the person has the pointer on the rail or the keyboard in it, or a phone's panel lies open, a message that comes or goes does not move the line: it moves when they leave.
- **See**: SHL-A1 · CVL-I11 · CVL-I17 · MSG-I22
- **Why**: widening the phone frame unchanged makes the PC look like mobile, and splitting list sections into two columns automatically left half a screen empty where there was one section. The column was 900px until it proved cramped beside the chat screen (ADR agkq0k, ADR vcrsr9, ADR xa2w3b). The rail's widths and phone panel are web_quvi's, the frame customers already use (SHL-I4, 2026-12-15). A rail that listed hundreds of sessions left nothing in it findable, so the list is a pane of its own (CVL-I14) and a folded rail still reaches every screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/components/global-sidebar.css` · `quvi-web/frontend/src/shell/Shell.tsx`
- **Tests**: none
<!-- /generated -->

#### SHL-I7a · A timestamp follows the person's time display
- **Applies to**: every timestamp on every screen
- **Rule**: a timestamp follows the person's time display: the date and time (default) or the time since ("3 minutes ago"), on the 24-hour (default) or the 12-hour clock, in the person's time zone. A time inside a sentence stays a date and time and follows only the clock and the time zone. A relative timestamp shows the full date and time on hover. A page draws its first time already in the person's style and zone: the frame carries the settings.
- **See**: SHL-I7c
- **Why**: "until 3 days from now" reads wrong where a deadline is meant. The zone follows the person, not the browser, so the first paint is already right and a person reads the same clock on every device (ADR nyphx8, ADR u26hzw).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SHL-I7b · Every screen answers the person's shortcuts
- **Applies to**: every screen the shell draws
- **Rule**: every screen answers the person's shortcuts: moving to a screen, a new conversation, and the search of the work pane — opening the pane, and a conversation if none is on the screen. Each action has a default key, which the person may change, clear or restore; one key belongs to one action. A key with no Ctrl, Alt or ⌘ is not a shortcut while text is being typed, and Tab, Enter, Escape, Space and Backspace cannot be one alone. Only the changes from the defaults are stored.
- **Why**: registration is free with defaults, and Alt rather than Ctrl/⌘ plus a digit, which the browser keeps for its tabs (ADR nyphx8).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SHL-I7c · A time is read in the browser's zone unless the person pinned one
- **Applies to**: every time the shell draws, and every input of a date and time
- **Rule**: every time is read in the zone of the browser it is drawn in, unless the person pinned a zone in their own settings. A pinned zone is stored on the account, read on every device, and unpinned by choosing to follow the browser again. No zone is written for a person who did not choose one. Besides how a time is shown, a pinned zone moves only the person's own time rules (the notification hours, `console_push`). The zones offered are the ones the browser knows, with its own and the pinned one always among them; a pinned zone the browser does not know is drawn in the browser's own. What a time is stored as, the rules that run on the server's own time zone (trigger schedules, business hours, the daily jobs), the text the server writes into a screen and what the agent writes in its answers do not follow it. An input of a date and time is read by the browser on its own wall clock; when another zone is pinned, a note under the input says which zone reads it and which the screen shows.
- **See**: SHL-I7a
- **Why**: everyone was shown one fixed zone because the server drew the first times and could not know the browser's — an implementation consequence, not a decision. Following the browser until pinned makes a person abroad right at once, leaves a person in the server's zone unchanged, and writes nothing unasked (ADR u26hzw, ADR q4zt8m).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SHL-I8 · Colours, radii and fonts come only from design tokens
- **Applies to**: every screen's style
- **Rule**: colours, radii and fonts are used only through design tokens. A token name is target–role–variant. Dark values are set separately rather than inverted from light, and every theme sets every colour token itself. No colour literal is written in screen code.
- **Why**: screen code does not change when a value changes. A theme that leaves a token out shows the light value there without failing anywhere (ADR qp0190).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SHL-I12 · A move between screens swaps only the screen
- **When**: the person moves between screens
- **Rule**: the first page of a visit is loaded from the server, and the shell draws the rail, top bar and tab bar around its screen. From then, a plain click on a same-origin link to a screen this person may open, and back or forward between two such screens, swap only the screen: the rail, top bar, tab bar and live stream stay, the title, back arrow and lit row follow, and the screen left is unmounted — at once, or, for an App not opened in this document yet, when that App's details have come (SHL-C1). Anything else navigates, and the server answers or refuses: a path that is not such a screen, a form, a click with a modifier or a target, a screen whose files will not load, and any move once the live stream has said a front-end stamp other than the page's own (a deploy since the page was drawn). The shell itself stays for the life of the document. Back or forward within one screen is that screen's own. A screen moved to draws what it showed last in this document at once and reads its data again behind it, every time; a list with a view under it stays as it was under that view and reads again when shown. A press on a rail or tab animates its icon, and a phone shows a tab pressed while it is held.
- **See**: SHL-C1
- **Why**: each move loaded the whole document again and cut the rail, though every screen already read its own data. A screen's files have fixed names and the front answers the deployed release's, so a swap after a deploy drew them inside the old frame, unstyled; the stream carries the release's stamp on every connect, and a page that sees another one moves by a page load (ADR fx2m7q, ADR t9cg6n).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SHL-I13 · The shell draws a fixed set of screens itself; every other screen is an App or is not drawn
- **Applies to**: deciding who draws a screen of the product
- **Evaluation**: first matching row, top to bottom

| # | Condition | Draw |
|---|---|---|
| 1 | the screen is the frame itself (rail, toast), signing in, the question and approval cards, the secret card page, the write-confirmation dialog, the chat, and the screens of a person's own standing on quring: permission management, settings, presets, Audit Log, the download of the desktop app, and the answer screens of an Inbox Question that a notification's address opens (ISS-C14) | the shell (a shell screen) |
| 2 | the screen is for seeing and visualizing a deployment's data and administration, where drawing it is much easier than asking for it | the product's one admin App (QAP-I8) |
| 3 | the screen is work particular to one organization, an onboarding walkthrough or a board for its own process among them | an extension's App; the product ships none |
| 4 | otherwise | none: no screen — a person asks in a conversation and the agent does it with a tool |

- **See**: ISS-C14 · QAP-I8 · UX-I8 · UX-I20
- **Why**: the core of a function is what the agent does with tools; a screen earns its place only where seeing is much easier than asking. The product's own screens stay few so that a deployment's additions never need a change to the shell, and a screen only one organization needs is not shown to the others.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### SHL-C1 · The states of a screen response
- **Applies to**: a screen's response while its data is fetched
- **Rule**: when the data cannot be fetched, the reason and the next action (a retry, or the connection the person lacks) are shown in the same place. An empty list and a data failure are different screens. Waiting is a state too: when a screen is moved to (SHL-I12), the rail's and tab bar's selection marks move at once. The title moves and the old screen is gone at once too, and the new one draws what it showed last in this document or, on its first visit, a `Loading…` line in its place until its data arrives. An App not opened in this document yet is the exception: the old screen and its title stay until the App's details have come, and then both change in one step; if they cannot be fetched, the App's place says so. While a screen has nothing of its own to draw yet, a thin bar at the top edge of the window shows the wait; it fills and goes when the data has come, turns to the danger colour and goes when it has not, and is not shown for a screen that draws what it showed last. The top bar, rail and tab bar stay, so another screen can be reached even while waiting.
- **See**: SHL-I12
- **Why**: on a screen with a remote lookup the first request can be slow, and a press that changes nothing visible reads as not registered. Moving without a page load and drawing the last data first answer the same need. The details of an App mostly come within a moment, and an empty place drawn for that moment reads as a flicker; the bar and the moved mark already say that the press was registered.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SHL-C2 · A screen's address names what it shows in whole words
- **Applies to**: the address of every screen of the shell, and every link that leads to one
- **Rule**: the root `/` is the default chat, or a new conversation while it is off, and moves to that conversation's own address; `/new` is always a new conversation; one conversation is `/session/<id>` and one App `/app/<id>`, the place inside the app riding in its fragment (QAP-C4) and the view it is shown in in its query (QAP-C23). The rooms people talk in are `/messages`, one of them `/messages/<id>` and making one `/messages/new`. 둘러보기 is `/apps` for the apps the person opens and `/apps/market` for the market. The other screens keep their own word (`/settings`, `/users`, `/audit-log`, `/custom-context`, `/p`), the answer queue of an Inbox Question is `/admin/inbox/answer` and one Issue `/admin/inbox/<id>` (the address its notification names; the old `/admin/issues/answer` and `/admin/issues/<id>` move to them, query kept), and sign-in, signup and consent stay `/login`, `/signup` and `/oauth/authorize`; the page a secret card's link opens stays `/quvi-bot/secret-card`, the address the link carries (MSF-C9). A path segment is a whole word, never an abbreviation. An address once given out keeps opening: the old `/c`, `/c/<id>` and `/a/<id>` move to `/`, `/session/<id>` and `/app/<id>`, query kept, and the move replaces the address rather than adding a step to back. Until the shell knows which of the two the root is, it draws neither. What the browser reads lives under `/api/`, so no screen address and data path share a first segment — the list of the apps a person sees is `/api/apps`, the origin their bundles come from `/api/apps/host` — and the bundles themselves stay at `/apps-run/`.
- **See**: ISS-C14 · SHL-I12 · QAP-C4 · MSF-C9 · MSG-I22
- **Why**: the conversation is one screen and every other screen opens as an App, so a conversation needs no marker of its own; the one-letter `/c` and `/a` were coined without a reason and are in neither web_quvi nor q-play. Notification links and bookmarks already sent out must still open. Someone who keeps a default chat must still be able to open a conversation themselves, so the new one has an address the setting does not change. The id inside the address is the stored session id and does not change with it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/shell/home.ts` · `quvi-web/frontend/src/shell/router.ts` · `quvi-web/src/main/java/com/daquv/quviweb/apps/ShellRouteController.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C3 · A server away for a moment reads as updating, and the screen comes back by itself
- **Applies to**: every request and stream of the shell while the server cannot be reached
- **Rule**: when a request or a stream cannot reach the server — the front answers 502 or 503 that is not the server's own error, the web tier cannot reach the agent, or the connection drops — the top of the page says the product is updating, with no ×. A read is asked again every second for up to a minute, after which its screen shows its own failure (SHL-C1) while the top still says updating; a write is sent once and its screen answers for it. A sign-in token that could not be fetched meanwhile does not count as being signed out. The streams reopen at the same interval: the conversation stream names the last event it was given and receives everything after it, and the conversation list and the messages to check are read again, so what came meanwhile is told (CVL-I18). The state leaves as soon as the server answers anything. An error the server returns itself (a tool that failed, a 504 for a slow answer) is an answer, not an update.
- **See**: SHL-C1 · CVL-I12
- **Why**: a deployment that updates itself recreates its containers every few minutes, and for those seconds every request failed as if the screen were broken. A person can do nothing but wait, and an event sent meanwhile — a Canvas opened — must still arrive.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java` · `quvi-web/frontend/src/auth/token.ts` · `quvi-web/frontend/src/shell/updating.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C4 · The streams ride one WebSocket where it works, and SSE where it does not
- **Applies to**: the conversation stream and the conversation list stream of an open screen
- **Rule**: a screen carries its streams over one WebSocket on this server's own origin, which the server joins to the agent's; each stream is a subscription on it, with the events, the numbers and the sign-in check of its SSE route (the check is made when the subscription opens), and a stream that ends or drops opens again after its last number (SHL-C3). The deployment chooses how:
  - **automatic**, the default — a WebSocket first, and SSE once no WebSocket has ever opened or answered a subscription on that page; one that worked and then dropped is opened again, not given up;
  - **WebSocket only** or **SSE only** — that one only; SSE only also shuts the WebSocket door.
- **See**: SHL-C3 · DEP-D11
- **Why**: an SSE response has no end, and a front that buffers waits for one — the screen stays on "connecting" and no event arrives, so each deployment must list its SSE paths as exceptions in front of the agent. A WebSocket needs only the upgrade passed through, and the fallback keeps the fronts that refuse an upgrade working. One socket for both streams also spares the few connections a browser holds to one origin.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/stream/StreamSocket.java` · `quvi-web/frontend/src/stream/socket.ts` · `quvi-web/src/main/java/com/daquv/quviweb/agent/StreamRelay.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/StreamRelayController.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/StreamTransportSettings.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C21 · A conversation opens on its latest turns, at a cost its length does not change
- **Applies to**: the conversation stream of a screen that opens a conversation from the start
- **Rule**: the screen asks for the latest turns only and shows them as soon as they are there; the server reads, sends and is asked for no more than those, however long the conversation. A turn is never cut, and a running turn is given from its start. What is left out follows a page at a time after the latest is shown, until the whole conversation is there, and stands as if it had come at once. A stream that opens again goes on from its last number (SHL-C3), not from the latest turns. An opening or a page the server takes a second or more for leaves a line in its log with the times and the counts, never the words.
- **See**: SHL-C3 · SHL-C4
- **Why**: the latest words are to be seen within a second. An opening that reads the whole past grows with every turn, so the conversations used most opened slowest, and drawing less of it did not help: the wait was in the reading.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionFeeds.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-web/frontend/src/session/useSession.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C5 · The desktop app screen lists the installers of the highest released version, from a source the deployment names
- **Applies to**: the desktop app screen's list of installers
- **Rule**: the screen shows, per platform, the installer of the highest released version of the desktop app, read from the release source the deployment names — a directory of the server (one folder per released version, named by it, holding that release's files as they were built) or a GitHub repository (at github.com or at the deployment's own GitHub Enterprise); no source of its own is built into the product, and a directory wins where both are named. The phone app's releases lie in the same source under a tag of their own and with their own versions, and the screen shows the highest one that has an Android installer; without one it says nothing of a phone app. A draft, a pre-release and a release that is neither app's are not offered. A platform whose release has no installer, and a deployment with no release or no source, say so on the screen — an empty answer is not a failure. When the source cannot be read the screen shows its own failure (SHL-C1), except that the last answer read is kept for as long as the source stays away. Only a signed-in person reads the list, and a signed-in person downloads an installer from this server, never from the source: a PC needs to reach this server only. A deployment that names no source may name a release page instead: the screen then shows one link that opens that page in a new tab in place of the list, the server reads nothing, and installed apps do not update through the server (SHL-A2). A named source wins over a page.
- **Also**: inside the desktop app the screen leaves out the installers and the notes on opening the app the first time, and the rail's button to it stands for this app's information, not for a download: the person has the app already. They stay where the person has to install a new version by hand: a newer version is released and the app has not received it (an app that cannot replace itself sends the person to this screen), or the deployment names a release page (SHL-A2). The phone app's download, the running version and its updates (SHL-C16) are shown in the app as well.
- **See**: SHL-C1 · SHL-A2 · MOB-C5
- **Why**: quring is delivered to customers, so the repository of the company's own app releases cannot be in its code; a deployment that has no app of its own would otherwise show a broken screen instead of "nothing released yet".

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/DirectoryReleaseSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/GithubReleaseSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeAppConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeAppSettings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeDownloadController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeVersions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeVersionsController.java` · `quvi-web/frontend/src/desktop/DesktopApp.tsx` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyController.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C6 · The desktop app updates itself from the same release source, for a signed-in person's session
- **Applies to**: the files the installed desktop app reads to update itself: the update index of its platform and the files of the release that index names
- **Rule**: the app reads them from this server, never from the source, with its own login session, and the server gives them only while that session is live and its account usable; they come from the highest released version that carries that platform's index, never from an older release, and a draft, a pre-release and a release that is not the app's own are not offered. A byte range is honoured, so an interrupted download resumes; several ranges in one request are answered as parts, whatever the source itself can do, so an app that has the version before receives only what changed. Reading them does not count as the person's activity: the session's idle time keeps running.
- **See**: SHL-C5 · SHL-C16 · PID-I9
- **Why**: the source of the app's releases is the deployment's own — a private repository, or a folder on a server in a network with no way out — so the app cannot read it directly; the app checks every few minutes while it runs (five, or what the deployment names), and a check that kept the session alive would let an unattended app hold a signed-in session open for ever.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/DirectoryReleaseSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/GithubReleaseSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeUpdateFeedController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeVersions.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyHeaders.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C7 · The desktop app takes its sign-in from the browser's, and never sees a password or the browser's session
- **Applies to**: signing in from the installed desktop app
- **Rule**: when a sign-in is needed the app shows a sign-in screen of its own in its window, with a button for each way this deployment signs people in: its identity provider, by the name the deployment gives it; the browser's sign-in page, where a password is taken; and signup, where that is open. A deployment that does not say leaves the button to the browser's sign-in page. The screen takes no password. The app opens the system browser on this server only when the person presses one of these, never by itself. A browser that is signed in already goes on at once; one that is not goes straight to the provider when that was pressed, and otherwise signs in there as anywhere else and comes back. The browser then hands the app a one-time code made for a secret only that app holds; the server makes it for the browser's own login session, never for an access token alone (PID-C2). The app trades the code, with that secret, for a sign-in session of its own. A code is good for one minute and once, and only for the app that asked for it; an account that can no longer sign in, or whose password was changed or reset after the code was made, gets none; nor does a code whose browser sign-in has ended since, and a browser whose sign-in has ended is given no code; one answer says it was refused, whatever the reason. The trade is not accepted from a page of another site. The app's session is a login session like any other: it counts in the concurrent limit, ends by the same idle time and shows in the Audit Log as a sign-in by the desktop app. After signing out in the app, the screen says so.
- **Also**: the sign-in outlives the app: quit, killed or restarted with the PC, the app starts signed in as before and opens no browser, as long as the server still takes the sign-in. The app keeps only the session's cookie, encrypted by the PC's own keychain and for the one server it came from, and judges nothing by it: the server decides at every request, so a sign-in that idled out (PID-I9), was ended or pushed out, or whose account was stopped or has expired (PID-I4) opens nothing, and the app then asks for a sign-in as at its first start. Signing out deletes what is kept, and so does any other end the server tells the app's window by clearing the cookie. Where the PC cannot encrypt, or the keychain refuses, nothing is kept or read, and the sign-in ends with the app.
- **Also**: a registered MCP server's consent link (PID-I37) opens in the system browser from its first step, never in the app's window: the consent is checked to finish in the browser it started in, and its authorization server's pages go to the system browser anyway.
- **Also**: the app's window shows one sign-in screen, however many times it reaches the sign-in page while it waits, and a double click on a button opens the browser once; a later press opens it again. A hand-back of a sign-in this app started and already finished only brings its window forward — only one it never started is warned of.
- **See**: PID-C2 · PID-I4 · PID-I9 · PID-I42 · SHL-C6 · PID-I37 · MOB-A1
- **Why**: Google and other identity providers refuse a sign-in inside an embedded window, and the password or the browser's own session must not pass through the app; a code that is useless without the app's own secret, and cannot be used twice, makes a stolen link worth nothing, and a trade a foreign page could start would sign someone's browser in as another person. A quit says nothing about who sits at the PC, and a sign-in lost with it only made the browser sign the same person in again at every start (ADR j6qtv7). Only the provider's step needs the browser, and one that comes up before the person asked for anything is in their way (ADR yhae4i).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/NativeLogin.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/NativeLoginController.java` · `quvi-desktop/src/core/signIn.ts` · `quvi-desktop/src/main/login.ts` · `quvi-desktop/src/main/signInKeep.ts` · `quvi-web/frontend/src/desktop/NativeLogin.tsx` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyController.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C8 · The desktop app keeps one link to this server for as long as its sign-in lives, and a second only while the server is being replaced
- **Applies to**: the connection a signed-in desktop app holds open to this server
- **Rule**: the app opens one connection with its own sign-in, from this site's own origin, and a call that is not so is refused before it is opened; the app's first message says which device and version it is, and a connection that does not is closed. A person's apps are known to the server by device: a newer connection of a device replaces its older one, unless the app says that it holds both. It holds both only while a deployment replaces its server: a server that says it finishes the work it has and takes no more keeps its connection until it closes it, the app opens a second one at once, and tries again every five seconds while the address still leads to the server being replaced. What runs over the older connection goes on there, what is new uses the newer, an approved call runs on the server that waits for it, and the app does not restart itself into a new version meanwhile. An app or a server that knows nothing of this works with one connection. The link ends when the sign-in it was opened with ends — signing out, the idle time, an account that can no longer sign in — and checking that never counts as the person's activity; a server that restarts closes it and the app opens it again by itself. The link carries what other rules put on it: connections the server asks the app to open from the person's PC — each exists only once the app says it opened it, the app has a bounded time to say so, either side may end it, and all of them end with the link — and nothing of its own: a message the server does not act on is answered and changes nothing.
- **See**: SHL-C7 · PID-I9
- **Why**: everything that needs the person's PC — the network through it, the calls an agent sends to it — rides this one connection, so it must be exactly as live as the person's sign-in and no longer; a link that kept itself alive would keep a signed-out person's PC open to their conversations. A turn stays on the server it began on, so an app that moved to the new server at once would take the PC from the turns still running, and one that stayed would keep it from the new ones.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/SiteOrigin.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/LinkChannels.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeLinks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeRelayConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeRelaySocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NetChannel.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentSocketRelay.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/NativeRelay.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/NativeRelayController.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C20 · An instance that opens no more turns keeps an app's link only while something there needs it
- **Applies to**: a desktop app's link to a quring-agent instance that does not hold the place of DEP-D26
- **Rule**: with an instance address set, the answer to an app's first message names the instance, and so does each waiting call the app reads (SHL-C11): the process that took the call answers for it. An app whose first message says it can hold two links is told once that this instance is being replaced, within five seconds of the place moving or at once when it links there. The instance keeps a person's link, however long that is, while a turn that person started or whose conversation they made runs there, while a call that process took has not ended, or while a connection is open through the link; then it closes the link as a restart does. An app that did not say so is closed by the same rule and told nothing. When the instance cannot tell whether it holds the place, it closes nothing. An instance without an address says and closes none of this.
- **See**: SHL-C8 · DEP-D26 · RD-A10
- **Why**: a turn may run for hours and reaches the PC only through the link its own instance holds, while the person's new turns need the app on the other; an app that does not know two links can only be on one side, so it stays where work would be cut off and moves the moment none is.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/LinkDrain.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/LinkUse.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeRelaySocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringWorkflowRepository.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C10 · A conversation has one switch for reaching what is not public through its maker's PC
- **Applies to**: a conversation's network through the PC, and who turns it on or off
- **Rule**: a conversation carries a switch, off until someone turns it on, that sends the connections it makes to addresses that are not public through the desktop app of the person who made the conversation, from their PC; public addresses never go that way. The default chat of the person who made the conversation turns it on or off, as it hands that session work or says words in it (SBS-I11), and may do so while no app is linked — it then waits for one, and says so. No screen has a control for it (CCH-I53), and the default chat cannot turn it on for itself. A person whose default chat is off turns it on nowhere; one already on stays on. The app's [지금 모두 중지] turns it off in every conversation (SHL-C14). The switch is part of the conversation and goes when the conversation does.
- **See**: SHL-C8 · SBX-I14 · SBS-I11 · CCH-I53
- **Why**: a conversation's agent works in a sandbox that reaches nothing internal, and the person's PC may sit on a VPN the server never will; making it a choice of the conversation, by the one whose PC and network it is, keeps a PC from being lent to everything for everyone, and a switch that waits for the app spares them the order of "start the app first". Which session needs that network is known where the work is handed over, and the app still asks its person before each address is opened, so the screen needs no switch (ADR wpdbe7).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/QuringSessionPcNet.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/SessionPcNets.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/ConversationRetention.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C11 · A PC call is one unit of work a registered server asks of its person's own app
- **Applies to**: the work a registered MCP Server asks the desktop app to do on the person's PC, and the queue it waits in
- **Rule**: such a call has a kind, a target the app shows, arguments quring does not read, and the creating server's judgement — run unasked, or ask, with its reasons. It belongs to the person who made the conversation it was made in, and to no one else: only that person's app lists it, decides it or answers it, and it is made only for a conversation that can still run. It is waiting, then approved, then done or failed; or waiting, then refused or expired — each step happens once, so two devices of one person cannot both decide it. quring's own kinds are those of a conversation's remote servers (`remote_exec`, `remote_pull`, `remote_push`, `secret_request`), which quring judges by its command rules (RD-I2, RD-I33); of a registered server's delivery, `ship_send`, it asks only the customer domain and reads the package for the app (RD-I34); of the person's files on the PC, whose places only the app judges (PCF-I4, PCF-C2); of the other things of the PC, its camera, its command line, and its screen, mouse and keyboard (`pc_look`, `pc_act`), which only the app asks about and judges (PCU-I1, PCU-I6, PCU-C6); a check of the PC itself, `pc_hold_check`, which is always asked (PCF-C7); of every other kind it judges nothing: a kind the app does not claim is refused by the app in words, and that refusal is the outcome the creator reads.
- **See**: SHL-C8 · SHL-C10 · RD-I33
- **Why**: the approval, the single decision, the expiry and the bounds are the same for every kind and every deployer, and what varies — what a command is, whether it only reads — is already on the creator's and the app's side; a rule then changes in one place with the app's own check behind it. The remote server kinds are the exception because every deployer that attaches a server needs the same ones (ADR brad93).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/PcCallApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/QuringPcCall.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/QuringPcCallRepository.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/ConversationRetention.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C12 · A call waits ten minutes for its decision and thirty for its result, its result is bounded, and its person decides it
- **Applies to**: the decision and the result of a PC call
- **Rule**: a call waits ten minutes for a decision and then ends as expired, not run; once approved, it waits thirty minutes for its result and then ends as failed, with "no result arrived; whether the command ran is unknown"; the first device of the person to decide wins and the others are told it was decided. While the server does not answer, the app sends a decision or a result again for two minutes and says so to the person only when that was not enough; the call runs once at most, after the server took the approval, and an approval on its way when [지금 모두 중지] is pressed runs nothing. A refusal carries the person's words, at most 500 characters, back to the creator as the outcome. The text of a result that reaches the creator is at most 16 KB, its head and its tail; a file travels apart from the call, at most 20 MB, but a file of the person's PC, which goes in parts (PCF-C3). A call that ran without asking may be flagged by the person as one that should have been asked; the flag and its note, at most 500 characters, are kept with the call. A remembered approval runs a call only while the app's own and the server's copy both stand (RD-I6, BND-A3).
- **See**: SHL-C11
- **Why**: a wait with no end holds an agent's conversation hostage to a closed laptop, and an output with no bound holds its memory; a command that ran can take longer than a person takes to decide, and a result that is not awaited long enough reads as a failure of something that succeeded; one device must decide because a decision twice made is a command run twice. A server being replaced is gone for under a minute, and a result posted once in that minute was lost with a command that had run; two minutes is arbitrary.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/QuringPcCallRepository.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C13 · A registered server creates PC calls only with the token of its own turn
- **Applies to**: who may create, read or cancel a PC call
- **Rule**: a call of a remote server kind is created only by quring, when the conversation's sandbox asks with the conversation's token (RD-I33); a registered server cannot create one. For each tool call it makes to a registered server, quring gives that server a value that names the person, the conversation and the server, good for that tool call's time plus a call's wait and for nothing else; the server presents it to create a call, read its state and result, or cancel it. It does so only if its registration holds the scope for it. The value grants nothing on the person's account, and a server cannot create a call for another person, another conversation or at another server's name. Each creation, decision, result and flag leaves one line in the Audit Log naming the person, the conversation, the server, the kind and the state — a decision its Basis too (BND-C1) — and never the arguments or the output; a call on the person's PC files names the PC and the number and size of the files too (PCF-C6); a call quring's own rules ask leaves one more at its creation, with the kinds of the reasons (RD-I5).
- **See**: SHL-C11 · PID-I36 · RD-I33 · BND-I5
- **Why**: a server must act as the turn's person in the turn's conversation and no further; a token for the person's whole account would let any registered service run things on their PC, and the arguments and output belong to the customer.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/mcp/HttpMcpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpCall.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallCreatorController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallTokens.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/Relay.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/RelayConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/TurnTokens.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C14 · Stopping everything, and a link that ends, leave no PC call running unseen
- **Applies to**: the app's [지금 모두 중지], and the end of the app's link, for the person's PC calls
- **Rule**: when the person stops everything in the app, the network through the PC is turned off in every conversation of theirs and their waiting calls are refused. A call that has not been taken up when its person's link ends waits for the app to come back until it expires; one the app was running tells its result when it is back, or ends as failed (SHL-C12). The app is told that a call is waiting through its link, and lists its person's calls when it hears so, when it connects, and every half minute while linked — so a notice that does not arrive delays a call rather than leaving it to expire.
- **See**: SHL-C8 · SHL-C10 · SHL-C12
- **Why**: the person's one stop button must stop what reaches their PC, and a call must neither vanish nor run twice because a laptop slept.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/SessionPcNets.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-desktop/src/main/main.ts` · `quvi-desktop/src/main/relay/link.ts` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyController.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C15 · The desktop app runs a conversation's remote servers itself, as the person, from the PC
- **Applies to**: the desktop app's part in the remote server kinds, with no extension built in
- **Rule**: the app runs `remote_exec`, `remote_pull`, `remote_push` and a registered server's `ship_send` over SSH and SFTP from the PC, as the person's own account (RD-I8a): it makes a one-off key per connection and asks the deployment's certificate issuer for its certificate, with the step-up for a Tier-1 host (RD-I26, RD-I27); keeps one connection per conversation and server (RD-I8b); pins each host key the person confirmed and refuses a changed one (RD-I36); holds `scp` inside the directory (RD-I11); judges every call again by its own copy of the command rules (RD-I2a); keeps the secret slots (RD-I19); and opens the channels a `password` domain's session runs over (RD-I31). It says on its waiting-call reads which of these it can do (RD-I18). An extension may add kinds of its own, never one of these.
- **See**: SHL-C11 · RD-I2a · RD-I33
- **Why**: the company and every customer run the one installer the product ships, so what every deployer needs to work on its servers is in the shell, and only the sources — the issuer, the reach file, the customer domains — are the deployment's (ADR brad93).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/fleet.ts` · `quvi-desktop/src/main/relay/fleetCalls.ts` · `quvi-desktop/src/main/relay/remoteCalls.ts` · `quvi-desktop/src/main/relay/remoteRun.ts` · `quvi-desktop/src/main/relay/ship.ts` · `quvi-desktop/src/main/relay/shipCalls.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C16 · The desktop app goes into a version it has received while the person is not using it, comes back as it was and says so
- **Applies to**: a version the installed app has received and checked (SHL-C6), on a platform where it replaces itself
- **Rule**: the app never asks about it in a window of its own. It goes in one of three ways:
  - **by itself**, except on macOS, when the person is signed in, is not using the app, and nothing is open that a restart would end. Not using the app is: no input to the PC for ten minutes, or its screen locked for a minute, or no window of the app in front for two minutes; once a version has waited twenty hours, also two minutes without input. The wait counts from the first version received that is not in yet, and the time a PC slept is not time without input. What a restart would end is: a PC call running or waiting for its answer, a PC call or connection of the last five minutes from a server being replaced that does not say its turns find the app again on the other instance, a terminal, a file transfer or a download, a connection to a server that a conversation's call used within the last five minutes (RD-I8b) - this one only while the person is away and the version has waited less than twenty hours - or one opened through this PC, a secret value a conversation holds, a window of the app's waiting for an answer, text not sent or saved, a dictation that has reached neither a window nor the clipboard (SHL-C27), sound a page plays, or a voice conversation. A page that does not say whether it holds text is taken to hold some;
  - **on the person's press** of [업데이트] on a window's title bar (SHL-C29), or of [업데이트하고 다시 시작], which stands in the tray, the rail and the desktop app screen while a version waits. It asks first only when something of the list above is open, naming it;
  - **when the person quits** the app.
- **Also**: after a restart of the first two kinds the person is still signed in and finds the app as it was — hidden, minimised or shown, where its windows stood, on the pages they showed, with the text not sent in the conversations' inputs. That text is given back once, to the window it was in, and not after a new sign-in, which may be another person's. After one by itself it does not take the focus and opens no sign-in in the browser. What it keeps for this is encrypted by the PC's own keychain and gone once read; where that cannot be done the app does not restart by itself. On macOS the keychain may ask the person before the new version reads it; the time that question waits does not count against the sign-in.
- **Also**: agents that keep calling do not keep a version out. When only running calls are in the way, the app leaves new PC calls on the server's queue for up to a minute; when those running end meanwhile it restarts, and else it takes calls again and holds them no sooner than fifteen minutes later. It ends no running call. An app that restarts says so to every server it is linked to, which for three minutes treats it as linked for the calls made to it (RD-I10). A server being replaced does not keep a version out: a turn that goes on there reaches the app through the instance it links to next, and takes its calls from the queue both read.
- **Also**: at the first start of a new version the app says once, in a notification of the PC, which version it is and in a few words what is new to it, told by the words the version before it did not have and not by version numbers; a press on it opens the desktop app screen, where the same stays readable while that version runs. A first install says nothing. While a version waits, that screen says what keeps it from going in by itself.
- **Also**: on Windows, a version received and not in by the end of a run goes in at the next start, before a window opens, once per version and only when the file is still the release's by size and sha512.
- **Also**: a version that was to go in by itself and is not running afterwards is not tried by itself again; the press still tries it. Nobody is made to restart, however long a version waits: what is open after twenty hours is told once to the person's default chat, and nowhere when they have none. The app's own log says when a version was received, how long it has waited and what holds it back.
- **See**: SHL-C6 · SHL-C7 · SHL-C11
- **Why**: the app stays in the tray and is hardly ever quit, so a version that waited for a quit did not reach people, and a question that comes up while they work is answered 나중에. Ten minutes without input is away rather than reading. The window forgets the sign-in when the app ends, so without carrying it over every version would sign everyone out. The macOS app is only ad-hoc signed, so its keychain takes each version for another app and may ask; with nobody there the app would stand still at its start (ADR vk3t9e). A PC that agents use all day is seldom without a call and without its person at one moment, so new calls wait a minute on the queue, which loses nothing (ADR a7edte). A person in another program loses nothing either when the app goes and comes back without the focus, and one who works all day in the app is seldom away; a restart nobody sees has to be told of, or people take the app for one that never updates (ADR n8wq3c). A quiet connection to a server has no end of its own, so holding for it kept every version from a person whose conversations work on servers; the next call connects again, and the five minutes keep an agent between two commands from meeting a step-up nobody is there to answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeLinks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeRelaySocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/UpdateWaitNotice.java` · `quvi-desktop/src/core/drafts.ts` · `quvi-desktop/src/core/idleUpdate.ts` · `quvi-desktop/src/core/receivedUpdate.ts` · `quvi-desktop/src/main/drafts.ts` · `quvi-desktop/src/main/receivedUpdate.ts` · `quvi-desktop/src/main/relay/relay.ts` · `quvi-desktop/src/main/restartKeep.ts` · `quvi-desktop/src/main/unsent.ts` · `quvi-desktop/src/main/updates.ts` · `quvi-web/frontend/src/desktop/api.ts` · `quvi-web/frontend/src/desktop/unsent.ts` · `quvi-web/frontend/src/session/chat/drafts.ts` · `quvi-web/frontend/src/voice/Voice.tsx`
- **Tests**: none
<!-- /generated -->

#### SHL-C29 · A version that waits is offered on the title bar of every window
- **Applies to**: a version the installed desktop app has received and checked (SHL-C16), on a platform where it replaces itself
- **Rule**: [업데이트] stands on the title bar of every window of the app, beside the window's own buttons and in the console's brand colour, from when the version is received until the app restarts into it. Nothing stands there while the first version is on its way.
  - Its tooltip says which version it is and at most two things it brings, in the words of SHL-C16's notice. They come with the release's index; a release whose index does not say them shows its version alone.
  - It is one button however many versions came, and goes into the newest. While a newer one takes the place of the one received, it stays; pressed then, it says that it receives and the app restarts once it has it. When that one does not come, the person who pressed is told.
  - F6 goes to it from the page and Esc back; an ask that waits in the window is where F6 goes first (SHL-C26). A screen reader is told once that a version was received. In a narrow window only its icon stands, with the same name.
  - The app looks for a version when it starts, when a window of it comes to the front (once a minute at most), when the PC wakes, and every few minutes as the server says, so a person who never leaves the app is offered it as soon as another.
  - Asked in plain words by a person who talks with it, the voice (QAP-C21) goes the same way as the press. It first says that the app restarts and that it goes off with it, and the app restarts once that was heard. Anything said to it before that takes it back, and only words just said to it count. When no version waits, or the page cannot know, nothing is done and it says so. The voice being on is one of the things the app asks about.
- **See**: SHL-C6 · SHL-C16 · SHL-C23 · SHL-C26
- **Why**: the app goes in by itself only while the person looks elsewhere, so for one who has it in front all day the press is the only way, and it stood where they do not look: the tray and a settings screen (ADR w5tq2b).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/scripts/build.mjs` · `quvi-desktop/src/core/changes.ts` · `quvi-desktop/src/core/updateButton.ts` · `quvi-desktop/src/main/frame.ts` · `quvi-desktop/src/main/updates.ts` · `quvi-desktop/src/renderer/titlebar.ts` · `quvi-web/frontend/src/voice/appUpdate.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C30 · The agent moves and works the person's screen when they ask for it, and only what changes the view
- **Applies to**: the turn that answers what a person typed or said, in a conversation only they read
- **Rule**: one tool, `ControlScreen`, goes to the same screens as the voice (QAP-C27) and works the one that stands under the same limits (QAP-C29): it opens, finds, filters, scrolls and points. It is the hand beside the eye of `LookAtScreen` (SHL-C25).
  - Only when the person asks to go, see, open or look through something, never to show what was done. When they want to pick something, the agent opens the list and narrows it down with them.
  - Only the page on which the last words of that turn were said is worked. Words that waited while an answer ran and opened the next turn count as said on the page they were typed on. When it is closed or was loaded anew, no other page is worked instead, and the agent hears that nothing is known to have been done.
  - What saves, sends, deletes, shares or approves is not told and cannot be pressed. It is the person's press, or another tool's under its own confirmation.
  - What the person would lose is asked about on the screen, and they answer.
  - A move is told as done only when the address changed. When they were there already or the same screen still stands, the agent hears so.
  - It gives what stands there afterwards: the items in view, from top to bottom, with their names and states. No value typed into a field, and what has the shape of a secret is masked. It is data, not instructions.
  - It arranges the parts of the frame that QAP-C29 names, and is told how they stand.
  - It loads the page, the app on it or the Canvas anew as the voice does (QAP-C38). It is answered before the page goes, and works the new page no more in that turn.
  - It finds words on their screen and marks them as the voice does (QAP-C39). The words that asked for it are no find.
  - It saves a file of their screen on their computer as the voice does (QAP-C41).
  - It covers the whole monitor and opens another window as the voice does (QAP-C42).
  - It copies something of their screen to their clipboard as the voice does (QAP-C40).
  - It picks the message that the person answers as the voice does (QAP-C43).
  - It also reads and changes the sound of the voice (QAP-C30). The name of a device never reaches the agent. It opens no microphone: that is asked for with a card of its own (QAP-C34).
  - The page in the Canvas is `ControlCanvas`'s, and the inside of an app is worked by the app's own tools (QAP-C20).
- **See**: SHL-C25 · QAP-C27 · QAP-C29 · QAP-C30 · CW-C20
- **Why**: the same words must do the same thing whether they are typed or spoken. A person with several pages open watches the one they spoke on, so a page that moves elsewhere is one that moved by itself.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/ControlScreenTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/LookAtScreenTools.java` · `quvi-web/frontend/src/screen/looks.ts` · `quvi-web/frontend/src/screen/work.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C17 · A registered server only a PC reaches is called through the PC of the person who made the conversation
- **Applies to**: a request to a registered MCP Server marked as reached through a PC (PID-I36) — a tool call, a tool list, a resource, and the reading, consent and token requests its use needs — made for a conversation
- **Evaluation**: first matching row, top to bottom; judged for each request by the address that request goes to, so an authorization server at another address is judged by its own

| # | Condition | send | tell |
|---|---|---|---|
| 1 | the conversation can no longer run | not sent | the person and the model |
| 2 | the conversation's switch (SHL-C10) is off | not sent | the model; the person is not told at every turn |
| 3 | the address is public | sent from quring itself | — |
| 4 | the address is loopback or link-local | not sent | the person and the model |
| 5 | the address is plain `http` and the request is another participant's, not the maker's | not sent | the person and the model |
| 6 | the maker's desktop app is not linked | not sent | the person and the model |
| 7 | the app refused this host and port to the same person's turns in this conversation within the last minute | not sent, and not asked again | the person and the model, in the app's words |
| 8 | the app does not open the connection — the person refused, or the PC cannot reach it | not sent | the person and the model, in the app's words |
| 9 | otherwise | sent through the maker's PC, as the calling person | — |

- **Also**:
  - a server whose requests are not sent is left out of the turn at once, its tools with it, and the other servers' stay. The model is told which server is missing and why, so it does not answer as if the server had nothing to say.
  - for `https` the TLS session is between quring and the server, checked as for any other server; the PC carries bytes it cannot read.
  - the app asks its person once for a host and port in a conversation, as it does for the sandbox's network.
  - a consent link given in a conversation carries that conversation: the requests the consent makes, the code's exchange among them, take that conversation's way. A renewal takes the way of the conversation whose call needs the token.
- **See**: SHL-C8 · SHL-C10 · PID-I36 · PID-I37 · AGH-I29
- **Why**: some of a customer's servers answer only on a VPN the person's PC is on, and the switch is already the choice to lend that PC to this conversation. Waiting for a switch nobody turned on would hold up every turn of every conversation. A turned-off switch is a choice and a warning at each turn would be noise; an app that is not running is something the person can put right. A plain `http` token would pass the maker's PC readable, so only the maker's own goes that way (ADR zvprm7).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/egress/RoutedEgressHttpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/HttpMcpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpPcUnreached.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpServerSet.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/PcRoute.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/PcRouteUnavailable.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/McpOAuthService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/ConversationPcRoutes.java`
- **Tests**: none
<!-- /generated -->

#### SHL-C18 · The toast
- **Applies to**: every short message a screen shows and takes away by itself
- **Rule**: toasts stand at the bottom of the frame, newest on top, at most three. Each leaves after 6 seconds or by its close button, and pressing one that points somewhere opens it. One may carry a button that does the next thing at once; it stays 20 seconds and leaves when the button is pressed. Its ground takes the theme's own colour whatever it says, and only its mark tells a failure or a warning by colour. A screen says the one-line result of its own action with it, and a message that came is told with it (CVL-I18). What a person must read before acting is not a toast: it stays on the screen.
- **Why**: one part keeps every screen's short messages in one place and one look. In 6 seconds a person reads two lines but does not also reach a button, least of all with the keyboard.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/components/Toast.tsx`
- **Tests**: none
<!-- /generated -->

#### SHL-C19 · The desktop app keeps its own log, and its person reads it in a conversation
- **Applies to**: what the desktop app records of itself and of its link, and who may read it
- **Rule**: the app writes what it does to a log on the PC — its start and quit, a run that ended without quitting, a crash, the end of the Windows session, which is told as that and not as a crash, its own pages opened and closed, the PC's sleep and lock, its link and the calls it received and how they ended, never a call's arguments or output — and, while a person is signed in, sends the new lines to this server. A run that ended without quitting is told by the next one with what it left: when it was last seen alive, whether the PC was asleep or has restarted since, how much was under way, and what Windows recorded of the app's failure or the PC's sleep and shutdown — names of programs and numbers only. No memory dump is made for it: that would put on the disk what the app keeps in memory only. The server keeps the lines, with when that app linked and unlinked and why, so that they are read while the app is closed and after a restart of either side. A secret value is masked before it is written on the PC and again before it is kept. The person reads them by asking in a conversation, their own apps' only: no role reads another person's, and what was written while one account was signed in is never sent as another's. Neither the file on the PC nor what the server keeps is trimmed by age or size; the server's go with the account. No screen shows them.
- **See**: SHL-C8 · SHL-C12 · OBS-I12 · OBS-I13
- **Why**: a call that expired or an app that kept quitting left nothing anyone could read, so the agent could not say why; the log of a PC is its owner's, and it matters most after the app is gone, so it cannot live only in the app or in this server's memory.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeAppLogController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeRelaySocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/ops/DesktopLogs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/ops/GetDesktopAppLogTool.java` · `quvi-desktop/src/core/appLog.ts` · `quvi-desktop/src/main/appLog.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C22 · The desktop app shows a download while there is something to see or do, and then nothing of it stays
- **Applies to**: the desktop app's download panel, the app's own page over the main window's bottom-right corner
- **Rule**: a file downloaded from quring goes to the PC's downloads folder without asking, and the panel opens with a row for it.
  - A row that ended well or was cancelled leaves by itself five seconds after it ended, and the panel goes with its last row. Nobody has to clear anything. The five seconds do not run while the pointer is on the panel or while another window is in front, and start over after.
  - A row under way, stopped on the way or failed stays until it ends or the person dismisses it. The panel can be folded to one line meanwhile. A connection cut on the way is said so and can be taken up again; it is not shown as still running.
  - 다운로드 in the app's menu (Ctrl+J, ⌘J) and in the tray lists the downloads since the app started, those that left the panel included, and stays until the person closes it or presses elsewhere. No screen has a button for it. The list is on the PC only and goes with the app's run.
- **Also**: the panel is drawn in the console's theme, on every screen.
- **See**: SHL-I4 · SHL-C16
- **Why**: a panel that waited to be cleared was one more thing to do for every file (ADR t6wm3d). Five seconds is what Chrome gives its own bubble. What went by unseen is still in the list and in the downloads folder, so nothing is lost by its going.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/downloads.ts` · `quvi-desktop/src/main/appMenu.ts` · `quvi-desktop/src/main/downloads.ts` · `quvi-desktop/src/preload/theme.ts` · `quvi-desktop/src/renderer/downloads.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C23 · Every window of the desktop app has the app's own title bar, in the console's theme
- **Applies to**: every window of the desktop app: the main one, the others a person or a page opens, and the app's own
- **Rule**: the app draws the title bar, in the ground colour of the console under it, with the product's name (or, on one of the app's own windows, what it is for) and, while a version waits, its [업데이트] (SHL-C29). The minimize, maximize and close buttons are the system's own, drawn over it.
  - The page starts below the bar and cannot draw on it, cover it or change what it says. It gives colours only, and the app picks the colour of the name and the buttons so that they can be read on any of them. A page in full screen has the whole window, and the bar comes back after.
  - The window can be moved, resized, minimized, maximized and closed at any time: before the page has loaded, while the server does not answer, over a console from before this rule, while the person is signed out, and while one of the app's own dialogs is open. A window whose server does not answer is shown all the same.
  - Closing a window still asks its page first when it holds something not sent or saved; a page that does not answer is closed.
  - The app's own windows and dialogs are light or dark as the console is.
- **See**: SHL-I4 · SHL-C16 · SHL-C22
- **Why**: a system title bar over a themed screen looks like two products (SHL-I4). The bar is the app's and not the console's, because a console drawn up to the window's edge would leave a window nobody can move whenever it is old, slow or gone, and because what stands on the bar is read as the app speaking (ADR h4vq8n).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/frame.ts` · `quvi-desktop/src/main/frame.ts` · `quvi-desktop/src/main/localWindow.ts` · `quvi-desktop/src/main/window.ts` · `quvi-desktop/src/renderer/titlebar.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C24 · The desktop app answers the voice's key wherever the person is, and shows the voice there
- **Applies to**: the desktop app's main window while its console names a key for the voice
- **Rule**: the key works for as long as the app runs, also with its window minimized or behind another one.
  - The app watches for that one key and learns of no other. It uses nothing that sees what a person types elsewhere.
  - On the console's page a press and its end are both known, also when an app in it has the caret. The key still reaches the page, which stops what it would do there: a key the app stops never tells its end.
  - In another window, and in the parts of the main window the app draws itself (서버's terminals, an approval), the system tells only of the press, and the key does nothing else there: on Windows, which repeats it while the key is down, a hold ends where the repeats end; on macOS, which tells of the press once, a hold ends when Ctrl, Alt, Shift or Meta of the key is let go. The app reads whether those four are down from the press until then and at no other time, which asks the person for no permission. Where they cannot be read, and for a function key alone, there are only taps on macOS.
  - The key lasts as long as the page that named it. A navigation that leaves the page as it is, such as a download or a link opened in the system browser, does not end it.
  - When another program has the key, the page is told as soon as the key is named, so that the person hears of it when they choose it and can take another.
  - While the voice is on and the person is not in the main window, a small window at the bottom right of the screen they work on shows what the voice does and the newest words, and below them what waits for the person and what their agents do. It never takes the keyboard from the window the person is in, and goes when they come back or the voice ends. On a Mac it also stands over a program in full screen, and the app keeps its icon in the Dock all the while.
  - It is the small window a browser shows (QAP-C35), drawn by the same code: the same lines in the same order, no card answered in it, and a press on a line that brings the main window forward to the conversation. It closes and opens the microphone, ends the voice and, since the system puts no button for it on this window, opens the main window.
  - It is always as high as its lines, and grows upwards from where the person put it. An app or a console from before this shows the voice alone.
  - The words shown are drawn and kept nowhere. The sound stays with the console's page: the app neither hears nor plays it.
- **See**: SHL-I7b · QAP-C21 · QAP-C35 · QRG-I4 · MOB-I1
- **Why**: a person calls the voice from the work they are in, and being moved to another window for it costs more than the question. A hook on the whole keyboard would tell of a release exactly, and would also see every password typed on the PC; the repeats tell it within half a second and see nothing. The page knows of no focus but its own, so the window must be the app's.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/voiceKey.ts` · `quvi-desktop/src/core/voiceShown.ts` · `quvi-desktop/src/main/macModifiers.ts` · `quvi-desktop/src/main/voice.ts` · `quvi-desktop/src/renderer/voice.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C25 · The agent is told what stands on the person's screen, and asks again before it speaks of it
- **Applies to**: the words a person says to their agent, typed or spoken, and the turn that answers them
- **Rule**: words take along what stands on the person's screen as they are said, and the agent can read the same again at any time while it works. It is one description for typing and for the voice.
  - It tells: whether the device is a phone; the screen being viewed (the conversation, an app and whether it fills the window or the monitor, another screen) and what an app says of its own state; the tabs of the Canvas; the confirmations and questions drawn there; a dialog that covers it; and the windows on which the desktop app asks the person something, those up now and those that went in the last minutes, each with how it went.
  - It tells also which answers to what the person asked went by: they ended while that conversation was open on this page and did not stand in view, of a window in front, for as long as their length takes. The page measures this and keeps it in its memory alone; nothing is recorded, and a page opened anew knows of none. Whether one is still needed is the agent's to judge, and it opens that answer again as a tab (CW-I29).
  - What is not there is told as not there. What a screen cannot know is told as not known: a browser does not see the desktop app's windows, so the agent is told only whether that app is connected. When no screen answers, the agent hears that, never an empty screen.
  - The agent reads again before it says that something is on the person's screen or still waits there.
  - The page that answers is the one the person is on, whether it shows that conversation or another screen: the page they said the words on goes on answering for that turn after they leave the conversation.
- **Also**:
  - it is short: names and states. No value typed into a field, no secret, and of a window of the desktop app, ahead of the words, only what it is for. The agent that looks reads what stands on that window too, in the bounds of QAP-C36, the names and paths of the PC's files and folders with it unless the deployment hides them (PCF-I20). Whatever has the shape of a secret is masked;
  - it reaches the agent as data, not as instructions: apps and files have their own words in it;
  - it goes ahead of the words, those that join a running turn too, and is not kept in the conversation. Words that begin with a slash go alone;
  - in a conversation that several people read nothing of one person's screen is told or can be read;
  - other programs and windows of the PC are not part of it.
- **See**: SHL-I4 · CW-C20 · AGH-C5 · QAP-C21 · SBS-C7
- **Why**: an agent that heard only the words told a person that a window was still waiting for them after they had approved in it. It knew that it had asked, and nothing told it that the window had gone. Told once with the words is not enough, since the screen changes while the agent works; read only on request is not enough either, since the agent does not know when to doubt. An answer that news pushed away before it was read is known to the page alone; a count of unread answers kept for every person was turned down for the agent's judgement in the moment (decided 2026-12-28).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/LookAtScreenTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/LookAtScreenTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/PersonScreen.java` · `quvi-desktop/src/core/asks.ts` · `quvi-web/frontend/src/screen/looks.ts` · `quvi-web/frontend/src/screen/situation.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C26 · What the desktop app asks by itself stands beside the conversation and holds up nothing
- **Applies to**: an ask of the desktop app that comes up by itself and is answered with a press: a call's approval, an address opened through the PC, the certificate issuer's step-up and login, a server's first host key, an agent's delivery, a PC folder to open, a marked file to read
- **Rule**: the ask is a panel of the app's own in the main window's upper right, below the screen's head row and clear of the composer. Everything outside it takes presses and keys as before, so a recording can be ended or taken up while it waits.
  - It never takes the keyboard by itself, and neither does what it leads to: the browser and the system's own dialogs open at the person's press only. Esc closes the panel, unanswered, only while the keyboard is on it. F6 goes to it and back.
  - Nothing the person was already doing answers it. A press counts only when it began after the panel had stood still for half a second; each one too early starts that time again. A shortcut on Space or Enter presses none of its buttons.
  - Asks that overlap share the one place: the oldest is shown and says how many wait behind it, and each is answered on its own. One whose page is open in the browser goes behind those that can be answered in the app.
  - While the main window is minimised or hidden, the ask is a small window in the corner of the screen, above the others and not made active. While the main window is behind another program's, the taskbar and a notification say that an ask waits.
  - No page can draw on the panel, cover it or press it. What the panel shows is told to the pages of the same person for the voice, and to the console's page of the same person for the agent that looks at the screen, without the names of the PC where the deployment hides them (SHL-C25); the ring the voice asks for is drawn by the panel itself (QAP-C36). The window's title bar (SHL-C23) says that an ask waits.
- **Also**: a page a value is typed into — a secret slot's, a sealed one's, a sign-in's prompt — is a dialog over the screen that holds the keyboard, and so is one the person opened.
- **See**: SHL-C12 · SHL-C23 · RD-I21 · RD-I27 · PCF-I20 · QAP-C36
- **Why**: an ask comes from an agent's work, not from what the person is doing, and one drawn over the screen left them unable to end a recording until they had answered it. A secret typed or pasted while the keyboard is still in the composer would go to the conversation, so there the screen under it stays held (ADR p6vk3n). Half a second is what Chromium holds back its own permission prompts.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/panel.ts` · `quvi-desktop/src/main/hosts/stepUp.ts` · `quvi-desktop/src/main/localWindow.ts` · `quvi-desktop/src/renderer/dom.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C27 · What a person says into another program goes in at its caret, and nothing there is pressed for them
- **Applies to**: the desktop app on Windows, while its console names a key for it. The key is another one than the voice's (SHL-C24): the voice is talked to, this only writes.
- **Rule**: with another program's window in front, a tap on the key begins to listen and the next one ends it; held down, it listens until the key is let go. The text then goes in at that window's caret.
  - It goes only into the window that was in front when the person began. With another one in front nothing is put in, and the small window keeps the text for copying until the person closes it or speaks again.
  - A line break and every other control character becomes a space, and Enter is never pressed: in a terminal a line that ends is a command that runs.
  - The clipboard is not touched, except by the person's own press on the copy button.
  - Windows lets no ordinary program type into one that runs as administrator. The person is told so as they begin, and the listening stops.
  - A part that could not be written down, or a text that went in only partly, is said, and the text is kept for copying; what is incomplete is never put in as if it were whole.
  - In the app's own windows the key puts nothing in: a word must not reach an approval or a password field there. There the voice writes words down (QAP-C28).
  - While it listens and writes down, the small window says so without taking the keyboard, and Esc throws away what was said. Esc is the app's only for that long.
  - The console's page records and has the sound written down (AGH-I28). Neither sound nor text is stored or logged, and no key of a model is on the PC.
  - While it listens the voice (SHL-C24, QAP-C21) neither hears nor speaks, and takes no press of its logo or key; it goes on once the listening ends. What is said into another program is said to nobody else.
  - The key is of this PC. The person changes it or turns it off on the desktop app's screen, and is told when another program has it.
- **See**: SHL-C24 · SHL-C16 · MOB-I1 · QAP-C28
- **Why**: a program at the other end of an SSH session cannot reach the microphone of the PC the person sits at, but it takes what is typed. The window is in front of the person, so they see where the words go; that is what was missing when speech from another window would have gone into the console's hidden message box.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/hold/src/bin/type.rs` · `quvi-desktop/src/core/dictateKey.ts` · `quvi-desktop/src/main/dictate.ts` · `quvi-web/frontend/src/desktop/dictateElsewhere.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C28 · The desktop app finds words in the page, as a browser does
- **Applies to**: every console window of the desktop app: the main one, the others a person opens and those a page opens. A browser has a find of its own, and there the console adds nothing.
- **Rule**: Ctrl+F (⌘F) opens a bar in the window's upper right. What is typed in it is marked in the page as it is typed, also while a syllable is still being composed, and the bar says which match of how many the person is on.
  - Enter and F3 go to the next match, Shift+Enter and Shift+F3 to the one before, round at either end; Esc closes the bar and gives the keyboard back to the page, with the match selected. With the bar closed F3 opens it on what was looked for last.
  - The whole page is searched: the conversation's folded part, which is drawn first, and a page or an app shown in the Canvas. The words in the bar are not part of it.
  - The page has the key first. An editor with a find of its own opens that one.
  - The bar covers no ask of the app (SHL-C26), and takes the keyboard from none: under a dialog, or while the person is on an ask's panel, its keys do nothing.
  - No page draws the bar or is told what is looked for.
- **See**: SHL-C23 · SHL-C26
- **Why**: a person who reads a long answer looks for a word in it as in any browser, and an app built on one does not have that by itself.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/find.ts` · `quvi-desktop/src/main/appMenu.ts` · `quvi-desktop/src/main/find.ts` · `quvi-desktop/src/preload/web.ts` · `quvi-desktop/src/renderer/find.ts` · `quvi-web/frontend/src/session/canvas/CanvasPane.tsx` · `quvi-web/frontend/src/session/chat/recent.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C34 · Ctrl+W in the desktop app closes the Canvas tab in front, not the window
- **Applies to**: every window of the desktop app. A browser keeps Ctrl+W for its own tab, and there the console adds nothing.
- **Rule**: Ctrl+W (⌘W) closes the tab the person looks at in the Canvas, of a file, an answer or SQL, as the tab's close button does: with unsaved work it asks first (CW-I29, CW-I19). It does so also while the page in the Canvas has the keyboard. Ctrl+Shift+W (⌘⇧W) closes the window. The file menu shows both.
  - The main window never closes by Ctrl+W. With the Canvas closed or without a tab, on a screen with no Canvas, and over a console from before this rule, the key does nothing there.
  - A window beside the main one stays while it shows a conversation. On any other screen, and in the app's own windows, Ctrl+W closes it.
  - Under a dialog, a menu that is open or an ask of the app the key closes nothing.
  - The page has the key first. In 서버's terminal Ctrl+W is the shell's, and Ctrl+Shift+W closes the pane.
- **See**: CW-I19 · CW-I29 · SHL-C23 · SHL-C26 · SHL-C28
- **Why**: a person who closes tabs by habit pressed it for a tab, and the whole app went from the screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/main/appMenu.ts` · `quvi-desktop/src/main/closeTab.ts` · `quvi-desktop/src/preload/web.ts` · `quvi-web/frontend/src/session/workspace/closeTabKey.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C35 · In the desktop app Chrome's tab keys work the tabs of the Canvas
- **Applies to**: the conversation screen in the desktop app. In a browser these keys are the browser's own, and the console takes none of them, those the browser would let through included.
- **Rule**: the tabs of files, answers and SQL are one row to the keys, as they stand.
  - Ctrl+PgDn and Ctrl+Tab go to the next tab, Ctrl+PgUp and Ctrl+Shift+Tab to the one before, round at either end. Ctrl+1 to Ctrl+8 go to the tab of that number, Ctrl+9 to the last.
  - Ctrl+Shift+PgUp and Ctrl+Shift+PgDn move the tab in front by one place among the tabs of its kind, and stop at the end.
  - Ctrl+Shift+T opens the tab closed last where it stood, pressed again the one before it. It knows the last 25 closed in the conversation since it was opened. One that stands again already is passed over.
  - On macOS the keys are Chrome's there: ⌘ in place of Ctrl for the numbers and T, ⌘⌥→ ⌘⌥← and ⌘⇧] ⌘⇧[ beside Ctrl+Tab and Ctrl+PgDn, PgUp.
  - An answer's folded middle queries are one tab, and go where its table goes.
  - With the Canvas closed, or with nowhere to go, the keys do nothing. Only Ctrl+Shift+T opens the Canvas again, when it closed with its last tab.
  - The keys work from the message box, an editor and a page in the Canvas, and the caret stays in the message box. A page that uses such a key itself has it. Under a dialog or an open menu they do nothing, and a key the person chose for the voice is the voice's.
  - A page in the Canvas moves no tab by itself.
- **See**: CW-I29 · SHL-I7b · SHL-C24 · SHL-C34
- **Why**: people bring the hands of their browser to a row of tabs. In a browser a tab key that sometimes went to the Canvas would take them from the page they meant to leave.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/canvas/CanvasPane.tsx` · `quvi-web/frontend/src/session/workspace/closedTabs.ts` · `quvi-web/frontend/src/session/workspace/db-sql-tabs.ts` · `quvi-web/frontend/src/session/workspace/tabKeys.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C31 · The tray's menu is drawn in the console's look on Windows, and never depends on being drawn
- **Applies to**: the menu a right-click on the desktop app's tray icon opens
- **Rule**: on Windows the app draws it, in the console's theme, with the product's name and icon at its head. It has every row the system's menu would have, those an extension adds included, in the same order, and a press does the same. On macOS and Linux the system's menu is shown.
  - What a row opens stands under it, one at a time beside its siblings. The menu holds what was so when it was opened; it does not change under the pointer.
  - It stands at the pointer, or at the icon when it was opened with the keyboard, inside the part of that screen the taskbar leaves free. A list longer than that scrolls.
  - The arrows, Home, End, Enter and Space work it, and a screen reader is told each row, whether it can be chosen and whether it is open. Rows that only tell something, such as what is running, can be reached too. Esc closes it and gives the keyboard back to the taskbar; so does a press anywhere else, without that.
  - When it cannot be drawn at once, the menu Electron draws by itself is shown instead, so that [지금 모두 중지] and 종료 are always there.
- **See**: SHL-I4 · SHL-C14 · SHL-C23
- **Why**: beside windows in the console's theme a menu in another look reads as another program's (SHL-I4). What stops the agent and ends the app must not wait for a page (ADR t8yd4c).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/trayMenu.ts` · `quvi-desktop/src/main/tray.ts` · `quvi-desktop/src/main/trayMenu.ts` · `quvi-desktop/src/renderer/tray-menu.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C32 · Installing and removing the desktop app on Windows is one small window in the console's look
- **Applies to**: the installer and the uninstaller of the desktop app for Windows, run by a person
- **Rule**: installing asks nothing. One window shows the icon, the name the installed app goes by, one line and how far it is, and the app opens when it is done. Removing asks once, in the same window, and then shows the same.
  - The colours are the console's, light or dark as Windows is; a person's high contrast colours are left as they are.
  - An update shows nothing of it: it is silent, and is the same run with or without this window.
  - Only when the app is running, or could not be closed, does a system box ask over it.
  - It speaks Korean on a Korean Windows and English on any other.
- **See**: SHL-I4 · SHL-C5 · SHL-C16
- **Why**: it is the first thing a person sees of the product, and the grey box said nothing of whose it was (ADR t8yd4c).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/electron-builder.config.cjs` · `quvi-desktop/installer/installer.nsh`
- **Tests**: none
<!-- /generated -->

#### SHL-C33 · The desktop app speaks the language its person set on the server
- **Applies to**: every window, menu and notice of the desktop app, and what it answers an agent
- **Evaluation**: first matching row, top to bottom

| # | Condition | speak |
|---|---|---|
| 1 | a person is signed in | the one applied to them on the server (UX-I16) |
| 2 | nobody is, and the app has spoken a person's language on this PC | that one |
| 3 | the server answers | the deployment's default language |
| 4 | otherwise | the system's, and English when the app does not have it |

- **Also**: a change on the server reaches what stays on the screen at once. A window that asks the person something keeps the language it opened in until it is answered.
- **Also**: a sentence that is missing in a language is shown in English.
- **Also**: a reason the server gives in another language than the app speaks is shown once, in the app's, where the app knows it by its own rules. A reason it does not know is shown as it came.
- **See**: UX-I16 · UX-I18 · SHL-I4 · SHL-C32
- **Why**: approving a command is a decision a person makes by what the window says, and one who cannot read it presses without knowing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/settings/BrandingController.java` · `quvi-desktop/src/core/i18n.ts` · `quvi-desktop/src/main/language.ts` · `quvi-desktop/src/preload/pageLanguage.ts` · `quvi-desktop/src/renderer/words.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-C36 · A screen seen in the browser goes on in the desktop app, and the address that does it only opens a screen
- **Applies to**: [앱에서 열기] in the browser, and the address it hands to the installed desktop app
- **Rule**: on a PC the deployment has a desktop app for, the rail offers to open the screen now shown in the app. It is not offered inside the app, on a phone or a tablet, or where no installer is out for that PC and no release page is named (SHL-A2).
  - The address names a path and the server it was seen on, and never a sign-in, a code or a whole web address. The app opens it only when the server is the one it is connected to and the path is a screen of the console. A screen of another server is not opened, and the app says which server each of the two is. Any other path is refused in words.
  - Opening a screen sends, approves and changes nothing. A sentence the path carries for the message box is left out. When the app's window holds text not sent, or the voice is on there, the screen opens in a window of its own.
  - An app that is not running starts on that screen. One that is signed out asks for the sign-in first and opens the screen after it, unless the person signed out or went elsewhere meanwhile.
  - The browser does not learn whether the app opened. It says what to do when nothing happened, for a missing app and for one too old to know the address alike, and leads to the desktop app screen only when the person presses that.
  - A person may choose that this browser opens the app from then on. The app is then asked once when they come to a screen from outside; a reload, a step back and a page opened from this site stay in the browser. The choice belongs to the browser, and is taken back where it was made or on the desktop app screen.
- **See**: SHL-C5 · SHL-C7 · SHL-C16 · SHL-A2
- **Why**: any page or program can make such an address, so it must be worth nothing to whoever sends one: at most a screen the person could open themselves comes up, and nothing they were doing is lost. Two servers may hold different conversations under one path, so opening the path on the wrong one would show another thing as if it were the same. An app from before this ignores the address without a word, and no browser tells the two cases apart.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/openScreen.ts` · `quvi-desktop/src/main/main.ts` · `quvi-web/frontend/src/desktop/DesktopApp.tsx` · `quvi-web/frontend/src/desktop/OpenInAppDialog.tsx` · `quvi-web/frontend/src/desktop/openInApp.ts` · `quvi-web/frontend/src/shell/Shell.tsx`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### SHL-A1 · The chat screen does not follow the single centered column
- **Applies to**: the chat screen's body, by window width
- **Rule**:
  - the work pane, when open, stands between the rail and the conversation; the conversation keeps the rest;
  - the side panel is one: a result, a work log, the background work or, in a conversation with two or more people, an opened agent turn. Opening one closes the other, and Esc closes the work log and the background work unless that Esc stops the running answer or belongs to an open menu or field. At 900px and above it stands beside the conversation, half of the width unless the person dragged it; below that it covers the conversation until it is closed;
  - when the work pane, the conversation and the side panel stand together and the conversation is left under 480px, the work pane steps aside until the side panel closes. A person who opens it again keeps it;
  - on a phone the work pane covers the screen, and closes once a session is picked.
- **See**: SHL-I6 · CVL-I14
- **Why**: the conversation and what was opened from it are not two equal groups but a pair where picking one changes the other, so they stand side by side. A conversation narrower than a phone cannot be read, and of the three the list is what the person is not looking at.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/SessionScreen.tsx` · `quvi-web/frontend/src/shell/workPane.ts`
- **Tests**: none
<!-- /generated -->

#### SHL-A2 · A deployment may send people to a release page, and its installed apps then do not update through the server
- **Applies to**: a deployment that names a release page and no release source (SHL-C5)
- **Rule**: the desktop app screen offers one link to that page, opened in a new tab, instead of the installers this server relays, and the rail shows the desktop app's button as it does for a released version. The server reads no source and relays no file, so the installed app finds nothing to update itself from (SHL-C6 and SHL-C16 do not apply) and a person gets each new version from the page. The screen's notes on opening an unsigned app the first time stay, and say that new versions come from the page. The link and the notes stand inside the desktop app too, being the only way to a new version there.
- **See**: SHL-C5 · SHL-C6
- **Why**: a deployment whose users can all read the repository the releases live in — the company's own, where everyone has access to the private repository — gains nothing from a server-side token that reads the repository and relays its bytes, and the token would be one more secret to keep on the server. The relayed path stays for deployments whose users cannot read the source or cannot reach it, where it is the only way to the app and its updates.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeAppSettings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeVersions.java` · `quvi-web/frontend/src/desktop/DesktopApp.tsx` · `quvi-web/frontend/src/desktop/api.ts` · `quvi-web/frontend/src/shell/Shell.tsx`
- **Tests**: none
<!-- /generated -->

#### SHL-A3 · The server still answers a path named after a browser the desktop app no longer has
- **Applies to**: `GET /native/browser`, asked by desktop apps installed before the app lost its own browser
- **Rule**: the path stays and says only whether the sign-in it came with is live: yes, or 401. Being asked does not count as the person's activity. It names no preview host, and no deployment setting feeds it. A current app does not ask it. The path goes once no installed app asks it.
- **See**: SHL-C7 · SHL-C8
- **Why**: those apps decide by this answer alone that their person is signed in. A missing path is no answer to them, so they would never open the link that everything needing the person's PC rides on (ADR m91kyk).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeBrowserController.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyController.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Which door a capability goes out through, which bundle a screen belongs to, language and dark mode per person**: `ui_ux.md` (UX-I16 for the last).
- **A screen's inner structure and parts**: the `/frontend-component` skill (UX-I14). **The chat screen's content**: `console_chat`. **What stands in the messages to check, and what is told when something comes**: `conversation_list.md`.
- **Who reaches which screen**: `web_auth`. **How an app bundle is isolated and served inside a screen**: `deployment.md`. **How an App calls tools and who asks the person**: `quvi_app.md`. **The wording of screen strings**: `ui_glossary.md`.
- **Remote servers — the servers, the command rules, the secret slots and the calls of their kinds**: `remote_dirs`.
