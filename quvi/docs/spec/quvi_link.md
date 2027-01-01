# quvi — the internal quvi, memory and UI 점검 — Business Intent

> ID prefix: QLK
> Related: `mcp_server` · `mcp_server_forward`

## 1. Purpose / Why

The conversation claude that quring-agent runs works with quvi in three ways; this domain owns what is quvi-specific in them: the **internal quvi** every turn carries by default, the **memory** that gives claude the rules and procedures for working on quvi, and the **UI session** — a browser signed in to a quvi's screens. A quvi-data's own MCP surfaces (the operator tools, NL2SQL) are not among them: each is an ordinary registered MCP server (`mcp_server`, ADR a1sr86), registered at its own address, picked in the conversation's setup, entered by the person's own consent and relayed like any other — nothing in quring knows that an address is a quvi-data's. What the attached tools do is quvi-data's business; running the conversation is `claude_agent_harness`'s.

The **internal quvi** is the quvi that answers over the internal DB (the quring DB: assets, customers, the roster, etc.) (q-play#398). When quring took over "calling the internal quvi as the speaker's identity" from the q-play Chat bridge, the conversation claude came in between and the identity risked becoming model output — a quvi-data API key can call as any user, so inside the wall the model could read the internal DB under someone else's identity. This domain also owns the rule attaching the internal quvi every turn by default, and the **relay** that attaches the identity outside the wall.

Only tools were attached; the context was not (q-play#499) — a tool schema carries no rules ("never write directly against a deployed version", "read before you edit", "expr is the identity key", "logs are customer data"), no vocabulary, no working procedure. A person previously had to open that context as a bundle of documents in a separate repository, in their own terminal. This domain also owns where that context lives — the **memory** (a named document, a DB revision an admin edits) — and how it rides along on a turn.

A quvi change is tried on quvi's shared staging server, and an agent trying it through the screens must be signed in as the right account — each has its own Universe (DB Sources), roles and LLM setup. quvi opens a door for that, keyed by a value set on its server. This domain owns the **UI session**: where that key is kept, and the tool that turns it into a browser session for any agent, as any account, without the key reaching it (ADR 6z758r).

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| save | Store the memory as a new revision, always. |
| revert | Re-apply old memory content as a new revision. |
| relay | The quring-agent main app's `/mcp-relay/quvi` (the internal quvi); a registered server has `/mcp-relay/server/<server number>` (`mcp_server`). The sandbox's claude uses it as the MCP server address; the relay attaches credentials and forwards. |
| consent | A person's one-time yes, given on a quvi's own screen (the quvi logs them in), letting quring act on that quvi as them. Per person and upstream — the internal quvi, mcp-fuse, or one registered MCP server (two quvi-data surfaces are two consents). |

### Other terms

- **quvi UI 점검 registration** ("quvi UI 점검" on 공용 컨텍스트 관리): one quvi an admin registers for the UI session — name · base address, with the UI check key and account descriptions that hang off it. It is the door's list only, always shared (an admin's), not a quvi-data's MCP (those are registered servers, `mcp_server`).
- **conversation setup**: CCH-I45's per-conversation pick (ADR qp0162); its MCP section lists the internal quvi and the person's own registered MCP servers (a quvi-data's surfaces among them, when registered), each with where the person stands with its consent.
- **conversation session**: the READ_ONLY session of `conversation_model`. `/clear` opens a new one.
- **MCP config**: the JSON list of servers to attach to claude. The internal quvi is `internal-quvi`; registered servers keep their own names (`mcp_server`).
- **internal quvi**: the NL2SQL surface of the quvi that answers over the internal DB (the quring DB). It is turned on by deployment configuration (the surface's full address and the API key) and, when on, is attached to every conversation turn. It is separate from the quvi-data surfaces a person registers as MCP servers.
- **turn token**: the only credential that can call the relay. It lives for one turn — and, when that turn leaves background work running, as long as that work runs on it (CCH-I42b) — and points at the speaker's email and that turn's conversation session. The internal quvi's token is separate from the other servers'.
- **grant**: what the consent leaves in quring — the person's access and refresh tokens for one quvi-data, sealed in the DB (QLK-I28).
- **hint line**: the sentence in the conversation claude's system prompt saying which server, what is attached, and what is not and why.
- **memory** (공용 메모리 on the console): a named markdown document an admin edits in the console (shared) or a person keeps (personal) — the rules, mental model, vocabulary, tool list and working procedures for using quvi-data's tools. A conversation carries it only when picked (QLK-I13). The current text is the latest revision.
- **revision**: the unit in which the memory is saved.
- **UI check key** (UI 점검 열쇠 on the console): the value set on a quvi's server, kept on a quvi UI 점검 registration. Presented as `X-UI-Probe-Token` to that quvi's door `/ui-probe-entry?user=<quvi user id>`, it signs a browser in as that account with its own roles; a wrong key or an account the door does not allow is the same redirect to `/login`. Presented to `/ui-probe-accounts`, it lists the accounts the door allows (below).
- **UI session**: the session cookies that door sets for one quvi account — what the tool `quvi_ui_session` (server `quvi-session`) hands an agent, with the registration's base address and the path the door landed on.
- **Allowed account**: an account the door lets the UI check key enter — one an Access Admin has turned UI 점검 on for on that quvi's Users screen. quvi lists them at `/ui-probe-accounts`, each with its **mode** — `READ_ONLY` (a session that only views; quvi refuses every write and the chat and operator tool channels) or `FULL` (the account's own roles with writes; an admin account is never `FULL`) — its Universe (id and name) and its role names. Which accounts, and in which mode, is quvi's.
- **Account description** (계정 설명 on the console): a short text an admin writes, on a registration with a UI check key, about one account the door allows — what it is for, in the admin's words. quring keeps it; the accounts tool returns it as `purpose` (`null` when none).

## 3. Invariants

#### QLK-I1 · Registrations: one shared table, admin-made
- **Applies to**: the registrations
- **Rule**: The source of truth (SoT) is a single DB table. A registration is made, edited and deleted by an admin on a console screen, and is everyone's; there is no personal registration and no auto-registration path. Names are unique. No value distinguishes dev network, cloud and customer network.
- **Why**: wherever it runs, whether the door answers shows up when the key is used (decided 2026-09-22). Nothing is auto-registered from the `/use` exploration copy: it does not know the public address, and the dev-network quvi is on another VM. No personal registration: a quvi-data's MCP is a registered server (ADR a1sr86), and a row with an owner is not read.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I2 · A registration is a name, base address and key
- **Applies to**: a registration's fields
- **Rule**: A registration has a name · a base address, and the UI check key beside them (QLK-I34); the address is the quvi deployment's own, from which the door's paths (`/ui-probe-entry`, `/ui-probe-accounts`) are made. It starts with `http(s)://` and is stored with any trailing `/` removed; a deployment with a path prefix writes it up to the prefix (e.g. `https://host.example/quvi`). A registration carries no label selecting a memory — the conversation picks it and the agent reads the quvi's own schema (ADR 670ft8).
- **Why**: quvi's paths are constants here, not an edit of every registration. ADR 5qbm2x.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I6 · A turn's MCP config is per run, strict, credential-free
- **Applies to**: a turn's MCP config
- **Rule**: It is attached to that run only, in strict mode — nothing is registered in the configuration directory; the config goes inside the wall as env, is written to an owner-readable file in the working directory, and is deleted when the turn ends. A server entry is only the relay address and the turn token; no credential is in the config (QLK-I15). If the internal quvi is on, its server goes into the same config first (QLK-I14); if there is no server to attach, strict mode alone is attached with no config (QLK-I20).
- **Why**: user-scope registration leaks into other headless runs and repeats per slot; in arguments, the token shows in the process list.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I8 · MCP responses stay in history
- **Applies to**: responses of a quvi-data's MCP surfaces, the internal quvi's included
- **Rule**: They stay in the conversation history like any other conversation answer. There is no exclusion rule.
- **Why**: existing MCP clients keep records too (decided 2026-09-22).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I12 · Memory is append-only revisions, admin-written
- **Applies to**: the memory's source of truth
- **Rule**: A single DB table of append-only revisions per memory name — the latest is the current text, a save is always a new revision, a revert re-applies old content as a new revision, and content identical to the current text is not stacked. The only writer is an admin — a console POST, or the press on a conversation's `context_edit` card; claude never writes unasked. The body is at most 60,000 characters (arbitrary).
- **Why**: the tool list and vocabulary differ per quvi version, so an admin usually names a memory after the version it was written for; the name is only a name, and no link selects a memory by it. Without history a bad edit cannot be undone. No auto-update, decided 2026-09-23 — the document is touched only when quvi changes, so a person edits it. A conversation may draft the edit; the admin's press writes it — ADR v4rq2k.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I13 · A setup-less turn carries the picked memory
- **Applies to**: turn assembly without a setup
- **Rule**: It appends the current text of the picked memory (QLK-I13a), whole, with a header (name · revision), to the end of the system prompt. If none is picked nothing is appended; a quvi selects no memory. A header sentence says that where the memory and a tool schema disagree, the schema is right.
- **Why**: a file with "read this" produces turns that do not read it — the rules become an incident when you move without knowing them, so they must always be there. The schema wins because the document is a snapshot from when it was written.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I13a · Docs are shared or personal; a pick names one
- **Applies to**: a person's doc pick
- **Rule**: Docs are shared (no owner; admins edit them) or personal (only the owner sees and edits them). A turn carries the person's pick, which names one or the other (`shared:<key>`/`mine:<key>`), when it still resolves, else none; a pick is carried whatever else is attached. A pick of a doc that does not exist or is someone else's is refused. A conversation with a setup carries the docs it picked instead — any number, in their order, none when none is picked (ADR qp0162).
- **Why**: no default by the link's version, ADR 670ft8.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I14 · The internal quvi is on by deployment, on every turn
- **Applies to**: attaching the internal quvi
- **Rule**: It is on when the deployment configuration has both the surface address and the API key, and then attaches to every conversation turn as server `internal-quvi` — a person does not choose it. A conversation with a setup attaches it only when it picked it (ADR qp0162). It is merged into one MCP config with the turn's other servers (the internal quvi first; on a name collision it wins), and the hint line likewise. When it is off, no turn token is created. When the quvi-data has an authorization server and the person has not consented yet, nothing is attached and no turn token is created; the hint line gives the page to consent at and says the consent is the person's to give (QLK-I27, QLK-I29).
- **Why**: what the server can derive the identity for and is safe for anyone is the default — a question about internal data has to work while someone works against another quvi. The name is kept separate so tool names do not mix with a quvi-data a person registered as another MCP server.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I15 · Only relay address and turn token go inside the wall
- **Applies to**: credentials inside the wall
- **Rule**: Only the relay address and that turn's token go inside, for the internal quvi and a registered MCP server alike — the quvi-data address, the internal quvi's API key, the speaker's email and the person's quvi-data tokens do not. The relay address is quring's public server address + the relay path (`/mcp-relay/quvi` · `/mcp-relay/server/<server number>`).
- **Why**: an API key can call as any user, so inside the wall the model picks the identity, and a person's token acts as that person wherever presented. The wall blocks private ranges so the host cannot be reached directly, hence the public domain.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I16 · The turn token ends with the turn
- **Applies to**: the turn token
- **Rule**: An unguessable random value, held in memory by the slot that issued it and, as its SHA-256 with an expiry (40 minutes from issue or last extension — the slot holding the turn or the session's watch extends it every 20 minutes; a slot that lets go leaves it to expire), in the shared DB, so a slot swap mid-turn does not refuse it. The internal quvi (when on) receives one of its own, apart from the registered servers'. It is issued at the start of the turn and discarded however it ends (success, failure or cancellation) — the setup's 다시 읽기 opens one set the same way outside a turn and discards it once the session has said how its servers stand (CCH-I45c, ADR m3tl8q) — except that a turn leaving background work running hands its tokens on, discarded once a later set is on the session, not before that work is over (CCH-I42b); a token issued for a turn that ran on the kept ones is discarded unused at that turn's end. Discarding it cuts off any relay request in flight under it. A relay request has no numeric time limit beyond the connect limit (10 seconds). A request with a discarded token does not go to quvi-data.
- **Why**: a request's lifetime is bound to the turn's. A turn has no length limit (a hung one is stopped by its silence limit), so the token lives while someone holds the turn; a holder that dies stops extending it. Only the hash is stored, so a leaked table cannot call a relay; a slot that learned the token from the DB rechecks it every 5 seconds (the turn may have ended on the other slot) and then cuts its own in-flight requests. The 10 seconds is arbitrary, as for other remote lookups. ADR v7k2qd.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I17 · The relay sets the identity itself
- **Applies to**: what the relay forwards
- **Rule**: The relay looks the speaker up by the turn token and forwards to the internal quvi with `Authorization: Bearer <API key>` and `X-Quvi-User-Id: <speaker's email>` attached. Credential headers the request carried in (user id, password, attributes and so on) are dropped. With no token or an unknown token it is 401, with the internal quvi off 503; either way nothing is sent to quvi-data. Toward a quvi-data that has an authorization server the request carries instead `Authorization: Bearer <the person's access token>` alone — no API key, no identity header — and with a consent missing or ended the relay answers in words the model reads (a tool error for a tool call, a JSON-RPC error otherwise), posts one connect card into the conversation and sends nothing (QLK-I27, ADR 7yvofl); a quvi-data that could not be asked at all is 401. Toward one that has none, the headers above.
- **Why**: the identity comes only from the speaker the web login verified (WAU-I2); nothing the sandbox puts on the request changes it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I18 · The relay is transparent
- **Applies to**: relay forwarding
- **Rule**: It forwards GET, POST and DELETE as they are, carries only the request headers for negotiation, sessions and stream resumption (`Accept` · `Content-Type` · `Mcp-Session-Id` · `MCP-Protocol-Version` · `Last-Event-ID`), returns quvi-data's status code and `Content-Type` · `Mcp-Session-Id` unchanged, and streams the body as it arrives. A failed quvi-data call is a 502.
- **Why**: MCP negotiation, sessions and streams are quvi-data's to decide — a 404 (session expired) signals the client to re-initialize and must not be altered. A header not on the list is as if quvi-data never had it. One lump of JSON and an SSE stream take the same path.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I19 · quring does not decide the internal quvi's permissions
- **Applies to**: permissions on the internal quvi
- **Rule**: quring neither decides them nor makes the model decide or relay refusals. What is visible is decided by quvi-data access shaping. The hint line says no more than "the lookup goes under the speaker's own identity and what is visible is quvi's to decide". quring attaches no attribute header to any quvi-data: the attributes an Access Rule uses are the ones quvi-data reads from the person's IdP claims.
- **Why**: permissions are deterministic post-processing outside the generation loop — `access_shaping` AS-I1 · AS-I2. A second source of attributes here would be a second answer.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I20 · Strict mode on every turn
- **Applies to**: a turn with no MCP config
- **Rule**: The conversation entry point comes up in strict mode even on such a turn.
- **Why**: the conversation's MCP is the server's to decide — without strict mode an MCP registered at user scope in the slot's configuration directory attaches, making the default set a function of slot state.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I11 · Registration checks only address format
- **Applies to**: registering
- **Rule**: quring checks only address format, not reachability. Whether the door answers shows up when the key is used (QLK-I36, QLK-I39). The app server calls the door from the host, so an address the host reaches (internal IPs included) works; one it cannot reach is said plainly as unreachable.
- **Why**: decided 2026-09-22, "register it and it attaches or it doesn't". Reachable internal addresses, decided 2026-09-28 — the earlier "an internal IP does not attach" was a by-product of the wall, not a design; only an admin registers. This domain does not open the sandbox firewall (ADR qp0002·ADR qp0028).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I26 · The shared memory `common` rides first on every turn
- **Applies to**: the memory `common`
- **Rule**: It is carried first in every turn, with or without a setup, and is not offered as a pick; a setup's picks are measured with it against the one-argument limit. It holds the general rules that left the orchestrator's instruction file (how to answer, the quvi-data tool rules); admins edit it like any shared memory.
- **Why**: those rules apply to every conversation but must not need a deploy to change — 김하정's pick in chat 2026-10-02, ADR 6tq0mz.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I27 · Consent is the person's, through OAuth
- **Applies to**: a quvi-data with an authorization server
- **Rule**: It serves a person only with the access token that person consented to; quring is the OAuth client that gets it. The consent starts at a page of quring-web's (`/quvi-oauth/connect?upstream=internal`, `…=fuse`, or `…=mcp:<server number>` for a registered MCP server with OAuth — a quvi-data's surface included, `mcp_server`) that only a logged-in person reaches and that sends them to the quvi's consent screen; the quvi's redirect returns to quring's own callback address, from configuration, never from the request. The callback is accepted only from the person who started it, once, within 10 minutes, and only from the quvi it was started with. A consent a person starts that cannot begin (the quvi not reachable, nothing to consent to) is said on a page with the reason and the way back, and logged — never a quiet return to the button's page; only the login's own run (QLK-I31) goes on to its destination. A link a conversation hands out names that conversation (`&session=<the conversation>`, for a registered MCP server): when the quvi's address is not public and that conversation's PC 경유 네트워크 is on, the consent's own requests — metadata, registration, the code's exchange at the callback and every later renewal — go through the person's PC, each by its own address; the callback follows the conversation the consent began in; a link naming none (the context screen's button, the login's run) is the server's own, so a server only the PC reaches is consented to from a conversation's link (ADR jr8dtx). Whether a quvi-data has an authorization server is found from its MCP address and remembered 5 minutes; for one that has none, see QLK-A6.
- **Why**: quvi-data no longer identifies a person on its data surfaces by a key and a header — anyone holding the key could name anyone; only the person can consent, and only a server their browser can reach can take the redirect. The times are arbitrary.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I30 · Which OAuth client quring presents
- **Applies to**: the OAuth client identity
- **Rule**: For the in-house quvi, it is the client the deployment names when it names one (with a secret when confidential); for a registered MCP server, the client its registration names; otherwise it identifies itself in the MCP authorization specification's order: by the HTTPS address of its own client-metadata document when the authorization server says it fetches those, else by registering. The authorization request asks for the scope the quvi-data's resource lists (`scopes_supported`); a confidential client proves itself with HTTP Basic unless the server's metadata offers only the body. A stored grant is shown the secret only while its client is still the configured one; a server that registers no clients, with no client named, is treated as having no authorization server. A registered MCP server never uses the configured client; it takes the metadata document or registration.
- **Why**: the identity provider in front of the in-house quvi registers no client anonymously and puts the quvi-data's address into the audience by scope. The metadata document before registration: ADR xe41x7.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I31 · Login sends company accounts through the consents once
- **Applies to**: company-domain accounts at login
- **Rule**: A company-domain account with no live consent for the in-house quvi, or for 회사 DB when on (QLK-I32), is sent through those consents once at login, after the session exists and after GitHub's step, one after the other (the in-house quvi first), and returns to where it was going; each is best effort, and any outcome sends the person on to the next and then the destination, so a consent that did not happen never stops the login or the other. A consent is asked for only when the deployment names the client and holds the key (for 회사 DB, also when its address is set). An account outside the company domain is not sent. A button or card for a missing consent stays only for a person whose login step did not finish. The app does not decide who may use the quvi — the identity provider and the quvi do; a partner does not use the internal quvi because the provider gives them no token.
- **Why**: the set that enters quring and the set that uses the quvi differ, and the provider tells them apart; an account it would refuse is left out only so the refusal is not the last page the person sees. 회사 DB goes in the same step because once mcp-fuse's authorization server is the one that already signs the person in, its consent ends without a screen and nobody should have to press anything; the remaining button and card are the fallback, ADR 7yvofl.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I28 · A grant is sealed and renewed under lock
- **Applies to**: a stored grant
- **Rule**: It is kept sealed in the DB, one per person and upstream (the in-house quvi, mcp-fuse, a registered server), under a key of its own that is not in the DB; without that key nothing is stored and a server that asks for consent is not attached. A renewal runs while holding that person's grant, re-reads it first and keeps the rotated refresh token. quvi-data refusing a renewal, or the refresh token expiring, ends the grant; quvi-data unreachable or failing leaves it, and the request is not sent. A grant made for another address of the quvi-data is not used.
- **Why**: quvi-data spends a refresh token on use and takes the grant back when a spent one comes again, so two renewals at once — two turns of one person, or the two slots of a deploy — would end the consent; ending it on an outage would make every outage a re-consent.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I32 · The mcp-fuse consent is a grant of its own
- **Applies to**: the consent to mcp-fuse (`access_tools` I22)
- **Rule**: A person's consent to mcp-fuse (the MCP address 회사 DB is called through) is a grant of its own, apart from the in-house quvi's: given at the consent page for mcp-fuse, at the authorization server mcp-fuse's address names, by the OAuth client the deployment names for the in-house quvi (QLK-I30), and kept, renewed and ended as QLK-I28 says, one per person. Its token is sent to mcp-fuse only, and the in-house quvi's token never. The login sends a person through it after the in-house quvi's (QLK-I31); where that step did not finish, the person gives it from the conversation's hint or setup panel. While mcp-fuse's address is empty there is no such consent to give.
- **Why**: two grants cannot be mistaken for each other, and each ends without ending the other; the store, key and renewal are the ones already there, so nothing new guards it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I29 · No consent, no attach; the hint says why
- **Applies to**: the internal quvi's data tool without consent
- **Rule**: It is not attached, and the hint line says so: where to consent (the login has already sent a company account there once, QLK-I31), that the consent is theirs to give, and that the model cannot give it. A quvi-data that could not be asked (unreachable, or no key to keep a grant with) is not attached either; the hint line says that instead.
- **Why**: attached without a token, the tool only answers 401 and the model cannot tell why.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I34 · The UI check key is sealed and write-only
- **Applies to**: the UI check key
- **Rule**: It is kept only sealed, under the grants' key (QLK-I28), and is write-only. Only an admin sets, replaces or clears it, and only on a registration; without the sealing key it is not kept. No answer of the app carries it, sealed or not — the screen and its data say only whether one is set — and its admin POST leaves a marker in the audit log, not the value (WAU-I11).
- **Why**: the key signs anyone in as any account on that quvi, so it weighs as much as an API key and is stored like the grants — one key, not a second. Admins are who may edit the registrations. ADR 6z758r.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I35 · The UI check key never leaves the app server
- **Applies to**: the UI check key's travel
- **Rule**: It is opened for the one request to the door and goes nowhere else — not into a turn's MCP config, the sandbox, a prompt or a hint line, a tool result, an error text or a log.
- **Why**: a key in a sandbox would stay with everything in it and opens every account; a cookie is one account's session and ends with it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I36 · The UI session tool hands out only what the door set
- **Applies to**: the UI session tool's answer
- **Rule**: It hands out only the session cookies the door set, the registration's base address and where the door landed. It does not follow the door's redirect; a redirect to `/login` is answered as "the key or the account was refused", with no cookie, and nothing distinguishes the two. A registration that does not exist or has no key is refused with the names of those with a key; a timeout (10 seconds for the whole call, the same arbitrary value as QLK-I16) and a network error are said plainly.
- **Why**: following the redirect would hand the cookie to whatever the landing page does; the login redirect is the door's only word for no — quvi does not say which.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I37 · Anyone takes a UI session; attach follows the quvi repository pick
- **Applies to**: UI session access and attachment
- **Rule**: Anyone may take a UI session, as any quvi account the door lets in; quring excludes no person and no account. The server attaches to a turn of a person whose setup picked the quvi repository (`daquv-core/quvi`) — or that has no setup, as every setup-pick does — while at least one UI 점검 registration has a UI check key, else to none; it answers only a token issued for it. Every session call leaves one log line — person, conversation, registration name, quvi user id and outcome — never the key or a cookie's value.
- **Why**: each account has its own Universe, roles and LLM setup, and a test needs the account whose setup it reads; the screens most under test are the admin ones. ADR yovfbw.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I38 · The accounts tool lists exactly what the door allows
- **Applies to**: the accounts tool
- **Rule**: It lists exactly the accounts the door allows, and hands on only user, mode, Universe id and name, role names and the account's description. It is attached on exactly the turns that carry the session tool, for the same registrations, and calls the registration's `/ui-probe-accounts` itself — GET, the key in `X-UI-Probe-Token` and nowhere else (QLK-I35), the redirect not followed, the whole call within the door's 10 seconds (QLK-I36). A row that is not an object with a user id and a mode of `READ_ONLY` or `FULL` is dropped; a Universe that is not a number and a name, or role names that are not text, are left empty; nothing else a row carries is passed on; the answer's own count is not read — the count is the rows kept.
- **Why**: an agent chooses the account by purpose, and a list of what the door would refuse is no help; an Access Admin bounds the list on quvi's side; the app adds no filter. The allowed accounts' user ids, Universe names and role names reach every person's agent — decided 2026-11-27, "anyone". ADR rjvhrm.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I39 · Every accounts-tool outcome is said in words
- **Applies to**: the accounts tool's outcomes
- **Rule**: A 404 — a wrong or missing key, a quvi without the key, a quvi without the endpoint — is "this quvi gives no account list", with the two causes; an empty list is "no allowed account", with who turns UI 점검 on; a timeout, an unreachable quvi, any other status (a redirect included) and an answer that is not a list or has no usable row are each said as what they are. Each call leaves one log line — person, conversation, registration name, outcome, count — never the key or any account's id.
- **Why**: the agent has nothing else to go on — a 404 from a quvi not yet deployed with the endpoint and one from a wrong key look the same, and an agent told only "failed" retries or guesses accounts. ADR rjvhrm.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-I40 · An account's description is an admin's note
- **Applies to**: an account's description
- **Rule**: It is written only by an admin, on a registration that has a UI check key, and is kept by quring per (registration, quvi user id) — quvi stores nothing of it. It is at most 500 characters; an empty text clears it. The console lists the accounts by asking the door with the sealed key, as the agents' tool does, so a description can be written for an account the door allows and is shown only while the door lists it. The accounts tool gives it as `purpose` — `null` when none — and tells the agent to read it before choosing and, when `null`, to ask the person rather than choose by the name. The text goes to every person's agent, so the screen tells the admin not to write a password or customer details; it is a claim — what an account may do is its mode and roles.
- **Why**: an agent chooses an account by purpose, and the list's own fields do not say it — three Universes may carry near-identical names, and which account holds a proof of concept's data is something a person knows. The note is for the agent that picks, not something quvi acts on, so it is not a column in every customer's build. 500 characters is arbitrary. ADR 52lqr9.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### QLK-C1 · Registration screen
- **Applies to**: registration screen (GET, admin)
- **Rule**: "공용 컨텍스트 관리" in the admin group (ADR 7dji64). Output: the quvi UI 점검 registrations (row tab → edit/delete in a sheet) + the new-registration form (name · base address — no path fields, no credential, QLK-I2). A quvi-data's MCP servers are not registered here: each person registers them under MCP (`mcp_server`).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C2 · UI check key set and clear
- **Applies to**: [열쇠 넣기] · [열쇠 바꾸기] · [열쇠 지우기] (POST, admin)
- **Rule**: In a registration's sheet, under 「UI 점검 열쇠」 with 있음/없음. Set input: registration number · the key (required, printable ASCII only, at most 1,024 characters). Clear input: registration number, after a confirmation. Output: one flash line + one audit line (the key as a marker, QLK-I34). A row with an owner (left from before), an unknown registration, an empty key or a server without the sealing key gets a refusal.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C3 · Quvi UI session tool
- **Applies to**: `quvi_ui_session`
- **Rule**: Input: `link` (a registration's name as the person sees it; the tool lists those with a key) · `user` (a quvi user id). Output: on a redirect that is not `/login`, a sentence and `{link, baseUrl, user, landingPath, landingUrl, cookies: [{name, value, domain, path, secure, httpOnly}]}` — a cookie with no `Domain` attribute is the door's host only, one with no Path takes the door's default path; otherwise a refusal the model reads (QLK-I36). Side effect: one log line (QLK-I37). It opens no window: the agent puts the cookies into its own browser; an agent that wants to use the screen is sent to the browser tools, which take the session themselves by the same door call, keeping the cookies out of the model.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C4 · Quvi UI accounts tool
- **Applies to**: `quvi_ui_accounts`
- **Rule**: Input: `link` (a registration's name; the same choice as the session tool's). Output: a sentence and `{link, baseUrl, count, accounts: [{user, mode, universeId, universeName, roles}]}` — `mode` `READ_ONLY` or `FULL`, `universeId` a number or null, `universeName` text or null, `roles` role names; or a refusal or plain statement of the outcome the model reads (QLK-I39). The accounts are those quvi's `GET /ui-probe-accounts` lists for the link's UI check key — `{count, accounts: [...]}`, 200 on success and 404 for a wrong or missing key, a quvi without the key or one without the endpoint (QLK-I38). Side effect: one log line (QLK-I39). The server carries both tools on the same turns; the model reaches them as `mcp__quvi-session__quvi_ui_session` and `mcp__quvi-session__quvi_ui_accounts`.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C5 · Register, edit and delete a registration
- **Applies to**: register / edit / delete (POST, admin)
- **Rule**: Input: name (letters, digits, `.`, `_`, `-`, at most 64 characters, no spaces, no duplicates) · base address (QLK-I2). Output: the table refreshes + one flash line + one audit line. Edit and delete reach the registrations only — a row with an owner, left from before, is not touched.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C6 · Opening and closing an internal quvi turn
- **Applies to**: turn open and close
- **Rule**: Open input: speaker's email · conversation session id. Output: nothing if the internal quvi is off; else a turn token + one MCP server entry (`{type: http, url: <relay address>, headers: {Authorization: Bearer <turn token>}}`) + a hint line (an internal-DB lookup tool · under the speaker's own identity · what is visible is quvi's to decide · a quvi-data the person registered as another MCP server is not the internal DB). Close: discard the token (QLK-I16). A turn must call open while preparing and close at its end (success, failure or cancellation).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C7 · Merging the MCP config
- **Applies to**: MCP config merge
- **Rule**: Input: the internal quvi entry (may be absent) · the turn's other servers (the app's own and the registered ones). Output: the merged config JSON (QLK-I14), or empty if all are absent. One turn-log line records whether the internal quvi was attached.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C8 · Relay
- **Applies to**: `/mcp-relay/quvi`, outside the gate
- **Rule**: Input: `Authorization: Bearer <turn token>` + the MCP request (the header list of QLK-I18 + the body). Output: QLK-I17·QLK-I18. Side effect: one log line (method · path · speaker · JSON-RPC method · status · elapsed) — 401 and 503 leave none. A request cut off because the turn ended gets one line saying so.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C9 · Memory screen
- **Applies to**: memory screen (GET, admin)
- **Rule**: The lower section of the same 「공용 컨텍스트 관리」 screen. Output: one row per memory name (name · current revision · character count · last saved) → a sheet with a body editor (pre-filled with the current text) · a one-line note · [새 리비전으로 저장] · the history (revision · note · time · who, [되돌리기] on rows that are not the current text; the newest 20, older behind 더 보기 — ADR ff6sb3) + a form for a new memory (name · body · note).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-C10 · Manual save and revert of a memory
- **Applies to**: memory save / revert (POST, admin)
- **Rule**: Save input: memory name · body (markdown, at most 60,000 characters) · note (optional). Output: a new revision + one flash line (name · revision, effective from the next turn of a conversation that picked it), plus one audit line (the body truncated at the audit log's length cap — the revisions are the SoT). An empty or over-cap body, content identical to the current text, or a malformed name gets a refusal. Revert input: name · revision. Output: the old content as a new revision (the note records what it was reverted to); if it equals the current text, a refusal.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### QLK-A1 · A changed pick or consent does not recreate the sandbox
- **Applies to**: the conversation sandbox
- **Rule**: Not recreated.
- **Why**: only the turn env changes, not the mounts.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A2 · The memory is bound to a name, not to a quvi
- **Applies to**: a memory's owner quvi
- **Rule**: A quvi selects no memory; a conversation picks it (QLK-I13a). Several quvis share one document when a conversation picks it; per-link circumstances (which README to read first, which issues to watch) do not go in it.
- **Why**: those belong to the `/use` target, to issues, or to skills.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A3 · The memory rides whole every turn, so length is cost
- **Applies to**: the memory's length
- **Rule**: The 60,000-character cap is arbitrary, set below the argument-length limit; the real document is better kept far shorter. How to connect and authenticate is quring's, so it is not written in the memory.
- **Why**: it rides along whole every turn, so its length is its cost.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A4 · A memory edit leaves sandbox and session as they are
- **Applies to**: a memory edit mid-conversation
- **Rule**: Only the next turn's system prompt changes.
- **Why**: the same claude session (`--resume`) carrying on with a different memory is intended, as with the MCP flags changing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A5 · Turns with different attached servers share one session
- **Applies to**: servers changing between turns
- **Rule**: Giving or losing a consent mid-conversation, or a change to the internal quvi's configuration, takes effect from the next turn. Strict mode is on every turn (QLK-I20).
- **Why**: the same claude session (`--resume`) carrying on with a different tool set is intended.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A6 · Without an authorization server: internal quvi reached with key, registered one not attached
- **Applies to**: a quvi-data without an authorization server
- **Rule**: An internal quvi without one (an older line) is still reached with the deployment's API key and the speaker's email (QLK-I17); a registered server without one is not attached (`mcp_server`).
- **Why**: the internal quvi's key is the deployment's own and the server derives the identity from the login; a registered server's OAuth is entered only by the person's token (QLK-I17, `mcp_server`).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A7 · The DB still holds what a quvi link once carried
- **Applies to**: rows and columns of former personal links
- **Rule**: The registration rows with an owner (a person's own link), the former per-link account table, the context's link and quvi-user columns, the link's API key, path and version columns, and the grants under a `link:<n>` upstream stay until a later migration drops them; nothing reads them. A setup that still names `quvi:<n>` or `quvi` is read without it.
- **Why**: a slot of the release before still selects them while a deploy overlaps (ADR a1sr86).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A8 · The internal quvi's token is separate from the registered servers'
- **Applies to**: the internal quvi's turn token
- **Rule**: The internal relay path called with another server's turn token answers under the speaker's email — both are the same speaker's turns, so no identity leaks.
- **Why**: a registered server must attach even where the internal quvi is off.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A9 · No relay log for 401 or 503
- **Applies to**: the relay log
- **Rule**: The nginx access log tells whether the sandbox reached the relay at all. A 401 or 403 from quvi-data is left in the relay log as a status.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A10 · A 400 or 405 in the relay log is normal
- **Applies to**: a 400 (discovery) or 405 (stream GET)
- **Rule**: The relay does not alter these answers (QLK-I18); the client carries on with `initialize` and POSTs alone.
- **Why**: quvi-data does not know the client's first discovery request, and its stream is off so it refuses the GET.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A11 · The session cookie quvi-data gives back is not forwarded
- **Applies to**: quvi-data's session cookie
- **Rule**: It is not on the response header list (QLK-I18). MCP sessions are carried by `Mcp-Session-Id` (confirmed in operation 2026-09-26).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A12 · A switchover makes that turn's relay requests 401
- **Applies to**: a token whose issuing instance is no longer the public one
- **Rule**: Because the token is in memory, if the instance the public domain points at differs from the one that issued it (a blue-green switchover, or a restart), that turn's relay requests are 401 (QLK-I16).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A13 · MCP initialization is afresh every turn
- **Applies to**: the internal quvi's MCP session
- **Rule**: A quvi-data session does not carry across turns.
- **Why**: the token and the claude process are new every turn.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A14 · The UI session tool attaches by repository, not by a pick
- **Applies to**: attaching the UI session tool
- **Rule**: A setup that picked the quvi repository (or none) carries it; the registrations are those with a key.
- **Why**: anyone may use it (QLK-I37), so nothing is picked for it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A15 · The UI check key is not in the registration's edit form
- **Applies to**: editing a registration
- **Rule**: Editing the address leaves the key as it is; the key has its own set and clear.
- **Why**: "unchanged" is never a blank field mistakable for "clear".

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A16 · A row with an owner never has a UI check key
- **Applies to**: a row with an owner
- **Rule**: Such a row is a personal link left from before, no longer read (QLK-I1); the key is an admin's to set on a registration (QLK-I34).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A17 · The cookie value reaches the sandbox and transcript; the key never does
- **Applies to**: the session tool's answer
- **Rule**: The answer carrying a live session cookie is by design (QLK-I36); the browser tools take the same session without it entering the transcript.
- **Why**: it is one account's session on a staging server and ends with it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A18 · A refused door is not told apart
- **Applies to**: a refused door call
- **Rule**: "The key or the account was refused" is all quring can say (QLK-I36).
- **Why**: quvi answers both with the same redirect.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A19 · The session server answers under its earlier name too
- **Applies to**: the session server's name and address
- **Rule**: The app serves the session server at `/mcp-relay/quvi-session` and also at `/mcp-relay/quvi-ui`, with the same token and handlers, for the browser's session route too; the sandbox's session daemon looks the server up as `quvi-session` first and as `quvi-ui` when the entry has the earlier name; both names are reserved against a registered server.
- **Why**: a turn that began before a deploy keeps calling the address its sandbox was given, and a sandbox and an app are not always replaced together. A sandbox on an older image, which looks only for `quvi-ui`, gets no browser relay until it starts on the new image. ADR rjvhrm.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A20 · No `/ui-probe-accounts` means "no account list"
- **Applies to**: the accounts tool against a quvi without the endpoint
- **Rule**: The answer is the same sentence as for a wrong key (QLK-I39). The session tool does not depend on it.
- **Why**: quvi's answer is the same.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QLK-A21 · The accounts tool's answer size is unbounded
- **Applies to**: the accounts tool's answer size
- **Rule**: Only its time is bounded (QLK-I36).
- **Why**: the list is short because an Access Admin chooses its members; a bound would be a number nobody decided.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **A quvi-data's MCP surfaces (the operator tools, NL2SQL)**: registered MCP servers like any other — registering, picking, connecting, relaying and their names are `mcp_server` (ADR a1sr86).
- **The meaning of the attached tools · quvi-data-side authentication rules · MCP session expiry**: quvi-data's business (`mcp_server_forward` · ADR 0158).
- **The conversation turn's execution contract** (entry point · env · slot · outage check): `claude_agent_harness`. This spec covers only the internal quvi's entry in the MCP config in that env.
- **The persistence model of the conversation session and a person's stored context**: `conversation_model`. This spec covers only what the doc pick held there means.
- **The app prompts on the same 「공용 컨텍스트 관리」 screen** (what the gateway's own calls hand claude, by job): `app_prompt`.
- **Who can reach a screen or a POST**: `web_auth`. **Screen placement**: `ui_ux`, **the skeleton**: `app_shell`, the parts are `console_components`, the wording is `ui_glossary`.
- **MCP for PR workspaces and previews (`<prId>.host.example`)**, **downloading a registration command for a person's own terminal**, **injecting project README context**: none exist (out of scope / unresolved in q-play#489). The memory (q-play#499) is this spec, but **its content** (what quvi's rules and vocabulary are) is quvi's business, and moving and archiving the former separate repository is repository management, not this domain's.
- **The sandbox firewall**: ADR qp0028·`claude_agent_harness`.
- **How mcp-fuse verifies the QLK-I32 token and signs a person in to the servers behind it**: mcp-fuse's and the realm's (control-plane); this domain only keeps the consent and presents the token. What 회사 DB does with it: `access_tools`.
- **A screen where a person sees and withdraws their consents**: not built here — quvi has none either (ADR m8qx2c leaves it open). A consent ends by quvi-data refusing a renewal or the refresh token expiring (QLK-I28).
- **Permission enforcement (access shaping) for the internal quvi · the meaning of attributes · MCP sessions**: quvi-data's business (`access_shaping` · ADR 0158). The attributes come from the person's IdP claims, not quring or the gateway.
- **The relay path being outside the login gate and CSRF**: `web_auth`. This spec covers only the relay's own token validation.
- **The browser an agent uses a UI session with** — its screen, the record it leaves for an observer, the origin it is held to: not this domain's.
- **The UI check door itself and the key on the quvi server** — what `/ui-probe-entry` and `/ui-probe-accounts` do, which accounts the door allows and in which mode, which roles it seats, when its session ends, and setting the key on that server: quvi's (quvi#8289) and the server's operators'. Which addresses reach that server's login door: control-plane's.
- **Reporting a wrong internal-quvi answer (a VoC), the VoC record, its notices and answers**: quvi's business. The agent leaves a VoC through the internal quvi's own tool, and the person reviews and confirms it in the client's form, shown as the conversation's question card; the app has no report button and no `/voc` command (ADR eom4eo).
