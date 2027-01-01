# Web login & page permissions — Business Intent

> ID prefix: WAU
> Related: `console_chat` · `permission_lists` · `native_apps` · `work_tools`

## 1. Purpose / Why

The `quring-web` screens (the PR 라우팅 board·배포 현황·버전 관리·감사 로그) are an internal tool on a public domain. At first everything sat behind one admin account hardcoded in configuration. On 2026-08-11 the web login moved to Google OIDC (the form account stayed as a prod emergency backdoor until q-play#378 narrowed it to dev-only on 2026-09-18) and page permissions split in two — admin = the full history, the boards and revert / ordinary = one's own history (landing redirect·session ownership enforced) + reading 버전 관리; the principal name is pinned to the email (so board audit records do not leak the numeric sub ID).

This domain owns *the door through which a person enters `quring` with a browser*: it logs them in with an organization Google account, splits them into **ordinary** or **admin** and no more, and records every board operation an admin performs in the audit log under their own email. The Google-side restriction and the server-side domain re-check are layered; in prod the only login is Google.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| 도메인 재검증 | The second check: whether the token's email ends with the organization domain — or, failing that, is a 임시 협력자's. |

### Other terms

- **구글 로그인**: organization Google account OIDC, wired up only in prod, where the keys exist.
- **dev 폼**: the dev-profile-only email/password account. Always admin. Absent in prod; on dev and test it is declared but no form accepts it (WAU-I4).
- **로그인 화면**: the first screen when unauthenticated. The logo plus one means of login (the Google button / the keys-not-set notice) and one line of failure or logout guidance.
- **임시 협력자**: an outside person the member registry lists as a partner with a last day. The member sync copies that day onto the chat user row; the address is admitted on or before it, by the same rule at login and on every request.
- **관리자**: the configured CTO, or a person on the admin list — the `ADMIN` scope of the permission page (`permission_lists`). Everyone else is ordinary. The configuration names no admin but the CTO.
- **일반 / 관리자**: the two permission classes. Ordinary = the chat and one's own screens + reading 버전 관리. Admin = everything.
- **게이트 밖 경로**: webhooks, token links, the dev console and the internal quvi relay; they carry their own authentication and skip the web login gate.
- **감사 로그**: the record (time·actor email·path·parameter summary·status) of successful POSTs under the boards, and the screen that shows it.
- **라벨 맵**: the static map that turns a path into a Korean action name on the audit screen.

## 3. Invariants

#### WAU-I1 · Google login needs both keys
- **Applies to**: Google login wiring
- **Rule**: Google login is wired up only when both the client-id and the secret are present; when either is empty the path does not exist.
- **Why**: the web framework's autoconfiguration dies on startup with empty values, but dev must boot with no keys. With empty keys in prod there is no means of login and the login screen only draws the notice. ADR gjrfvv.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I2 · Off-domain email rejected unless a live partner
- **Applies to**: Login and every request
- **Rule**: an email not on the organization domain is rejected even if it passed the Google consent screen, unless the member registry admits it as a 임시 협력자 whose last day has not passed. If the email is missing, or, lowercased, neither ends with the organization domain nor has a partner's last day on or after today (Seoul) on its chat user row, it ends in an authentication exception. The question is asked again on every request, like the admin decision (WAU-I5), so a partner's session ends with the engagement, not the cookie. Nothing here writes the partner's last day; the registry does and the member sync copies it.
- **Why**: the consent screen's Internal restriction can be changed in the GCP console, so the server-side check is the defense against a console change or mistake — confirmed 2026-08-21. The allowed domain is a code constant, not a configuration value, intentionally: the company domain will not change. ADR yf34q8. Partner clause: an outside collaborator on a dated engagement uses the app without a Workspace account, and the registry — not a configuration list — knows a person and their last day. ADR 7p2mxa.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I3 · Login address always draws the login screen
- **Applies to**: Login address
- **Rule**: the login address always draws the login screen; the Google authorization address is reached only by pressing the Google button. Phone and PC get the same screen. The Google button is rendered only when OIDC is on, else only the keys-not-set notice; no form is drawn on any profile (WAU-I4).
- **Why**: decided 2026-09-18 — first opening must show the login screen, like an app. With no automatic redirect there is structurally no failure loop and no re-login right after logout. ADR yf34q8.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I4 · Google OIDC is the only login
- **Applies to**: Every profile
- **Rule**: the only means of login on every profile is Google OIDC; no username/password form exists on any profile. In prod the dev-profile-only account does not exist, so no form authentication path exists and an unauthenticated request is always sent to the login address. On dev and test the account is declared, but with no password encoder the server draws no form and accepts no form POST — the login screen instead carries one line saying the dev form is not available in this process and to use Google.
- **Why**: decided 2026-09-18, q-play#378 — the prod form account is always admin with no domain check, so once the chat screen (q-play#377) came to the web, one account opens everyone's conversations. No prod emergency path is kept for a Google outage. The form was left in dev to avoid registering a localhost redirect URI per account, but with no password encoder a form that cannot be checked would read as a broken login. ADR yf34q8.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I5 · Admin or ordinary decided on every request
- **Applies to**: Permission class
- **Rule**: someone who logs in with Google is admin if they are the configured CTO or on the admin list, ordinary otherwise, and the decision is made again on every request. The session holds the person's email, no permission; each request asks afresh by the login's rule. A change to the admin list takes effect on that person's next request, without a new login — a person taken off the list loses the admin screens at once. Admin notices go to the same people, minus accounts marked gone. The web admin marker on the chat user table is not read.
- **Why**: the permission was once pinned into a serialized login object at login, and the replacing server neither writes nor reads that object, so it derives the permission from the email by the login's rule; the earlier "log in again after the change" no longer applies. Settled as the code stands: ADR 1waich. The marker had no screen and sat outside the page where the CTO keeps every other power: ADR wv7k2b.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I6 · Principal name is the email
- **Applies to**: Google principal
- **Rule**: the Google login principal's name is the email, overriding the OIDC default (the Google numeric ID).
- **Why**: the audit actor, the self-only comparison and the "내 이력" link use the principal name as is — with the default, the numeric ID lands in the audit record. ADR yf34q8.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I7 · A read is for all; a write follows Chat
- **Applies to**: New screens
- **Rule**: the default for a new screen is "a read (GET) is for everyone logged in, a write (POST) has the same permission as the person who could do that operation in Chat". Security configuration narrows only the admin-only paths; a write's permission check is made by the controller and service with the same decision as the Chat card path (the assigner list·the permission lists·the dojo's owner/admin·the gateway role). A request that hits no explicit rule requires authentication only.
- **Why**: settled on 2026-09-17 — before, it was an accidental default from never asking "should this be admin-only" (confirmed 2026-08-21). As the console became the place for lists, boards and forms, "everyone sees, the operation's permission changes" became the principle, and since the same service decides the write for card and screen, the permission does not fork across two surfaces.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I8 · Board paths are admin-only, except 버전 관리
- **Applies to**: Paths under the boards
- **Rule**: the paths under the boards are admin-only (the one screen under `/admin` that is not a board is 권한 관리, `/admin/permissions`, whose door is the configured CTO — `permission_lists` I2); the only exception is 버전 관리 (유지보수 라인, and under each line its customers and their mail recipients), the deploy manager's. The exception is five handlers — the model's read `version-diff/data`, the two line switches and the two recipient posts — that require authentication only and ask the deploy manager list themselves (`DEPLOY_MANAGER`, `permission_lists`), refusing anyone else with 403, an admin who is not a deploy manager included; everything else under the boards, the other board writes, requires the admin role. 검수 기준 is a section of 공용 컨텍스트 관리, an admin screen, so reading it is admin's too, and so are editing it and reverting it. Registering a customer, its settings, correcting a deployment record and refreshing the settings status are the conversation's admin work tools, which ask for the admin role themselves (`work_tools` I3).
- **Why**: those who deploy keep a customer's version line and the addresses its files go to, and they are not all admins; the line switches moved to them with the screen — turning 검수 off lets that line's PRs pass unchecked, which a deploy manager now decides, asked first as before. State-changing operations stay off the ordinary developer. 검수 기준 is prompt material kept beside the app prompts, not a view of versions, so it follows that screen's door (ADR ayrcmz, ADR 3k9wqz). The 고객사 screen (`/admin/gateway/deploy`) is gone: a customer's settings are the conversation's admin tools, and ordinary users see 배포 현황 on the console's deployment screen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I9 · `/history` is a 302 to the chat
- **Applies to**: `/history` addresses
- **Rule**: there is no history screen: every `/history` address, for everyone, is a 302 to the chat. A person's past conversations are the chat's list (ADR qp0160), and how the company uses its agents — every person's questions, answers and tool calls — is read on control-plane, not in the app (ADR qp0176).
- **Why**: old links and bookmarks keep landing somewhere, and nothing is kept from anyone because nothing is there.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I10 · Hiding a tab is exposure control only
- **Applies to**: Admin-only screens
- **Rule**: hiding an admin-only tab is exposure control only; enforcement is the check each screen and operation carries itself. The view model's admin flag hides the tabs and the revert and correction buttons, but entering a hidden URL directly is refused by that address's own permission check with the custom 403 page. Matching an address decides only where a request goes, never whether it proceeds (ADR h4m8xc).
- **Why**: a request reaching an address has proved its routing only, and a check that matches paths is the shape every middleware bypass has used. A new admin-only thing gets its permission check and tab block together.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I11 · Successful board POSTs are audited
- **Applies to**: Board POSTs
- **Rule**: every successful POST under the boards is recorded uniformly in the audit log; a failure (4xx and above) is not. The record: (the current time·the principal name·the request path without its query string·a parameter summary with the CSRF token removed·the response status), the summary cut at 2000 characters. A parameter with a secret-valued name (an API key·a password·a token) is left as a marker instead of the value — the record is who changed what, not the value (QLK-I34, `mcp_server`).
- **Why**: it is an interceptor that leaves the handlers untouched, and a test fails when a controller under `/admin/gateway/` does not carry it, so no new admin operation there goes unrecorded — the source of truth for who pressed what. The audit covers the boards and nothing else under `/admin/`: the issue assignment, the deployment control API and the announcement API are not recorded (§5). ADR gjrfvv · scope as the code stands: ADR 1waich.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I12 · Audit failure does not block the operation
- **Applies to**: Audit recording
- **Rule**: a failure to record an audit entry does not block the operation. A storage exception is logged as a warning and passed over.
- **Why**: a merge or a revert must not itself be blocked by a fault in the audit table. ADR gjrfvv.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I13 · DB session, the deployment's idle limit, cookie flags
- **Applies to**: Web session
- **Rule**: the session is stored in the `quring-agent` DB and survives a blue-green slot switch; the session cookie is HttpOnly·SameSite=Lax, and is Secure in prod. A login lasts while it is used and ends once unused for the deployment's idle limit, on the row's clock (PID-I9); no fixed length is written here. The cookie itself carries no lifetime (PID-C2): a browser may forget it when it closes, before the row ends. The installed desktop app keeps its own over a quit (SHL-C7). The session row sits in the session table, its values (the login principal·the CSRF token·the original request from before login) are serialized into the session attributes table, and both slots read the same tables. Expired rows are deleted once a day, at 04:30 KST, by the slot whose scheduler is on — every row whose expiry has passed, its attributes cascading (decided 2026-10-09, ADR q4s8nv; the session library had deleted them every minute, and nothing did once the Node slot took the session over). An expired row is refused on read, so one awaiting the next run is never a login. The tables are created by the baseline migration, the session library's own creation being off — with no table, boot succeeds but every web screen request becomes a 500. SameSite=Strict would drop the cookie on the Google callback (a move to our address from outside) and break login, so Lax is the ceiling. Secure in dev (localhost, http) would stop the cookie being attached at all, so it is set only in the prod profile.
- **See**: PID-I9 · PID-C2 · SHL-C7
- **Why**: how long a login may go unused differs by deployment, so it is a setting and one rule owns it; the 12 hours of ADR wn3k7p were one company's (ADR j6qtv7). The session was in process memory only, so every blue-green redeploy logged everyone out — noted as unfinished 2026-08-21, closed 2026-09-18 with DB storage. The session values are Java serialization, so a library upgrade that changes the login principal class's serialization form makes old rows unreadable — on that deployment both tables are emptied and everyone logs in once more. The session ID and login principal (including the Google ID token) are plaintext in the DB, so read access to the `quring-agent` DB equals the ability to take over a live web session — the DB account is kept application-only. To cut one person's session immediately, delete that person's row from the session table by principal name (their email).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I14 · Audit table created only by migration
- **Applies to**: Audit table
- **Rule**: the audit log table is created only by migration; boot fails if it is not applied.
- **Why**: `quring-agent`'s own DB uses neither Flyway nor Liquibase (its migrations are generated separately) and comes up in schema validation mode.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I15 · CSP on every response; markdown never raw
- **Applies to**: Responses and markdown
- **Rule**: CSP and Referrer-Policy are attached to every response, and markdown drawn on a screen never turns raw HTML or an unsafe address in its source into markup. The CSP is self by default; scripts are self only (no inline); styles are self + `'unsafe-inline'`; images are self·data·https (avatars: Google, GitHub); fonts are self·data; connections are self; frames in and out and object are none; base and form-action are self. No page carries an inline script or an inline event handler — the console's data rides in a `type="application/json"` block, which is not run (ADR 6u31zv) — and an inline script reaching a page is not run. Inline *styles* stay allowed: the React islands set style attributes in dozens of places, as does the login page. The server renders no markdown; the browser render is the React islands' one renderer: it builds elements from the markdown tree, shows raw HTML as plain text, and empties a link or image address whose scheme is not http·https·mailto·irc·ircs·xmpp (a relative address stays), so nothing it draws is injected as HTML and no sanitizer is needed.
- **Why**: 2026-09-18 q-play#378 — what is rendered is text claude produced from reading GitHub issues, PR diffs and comments, so the input cannot be trusted. Inline script was allowed for the console frame's server-drawn inline scripts; they went with ADR 6u31zv, and the allowance on 2026-10-11 (ADR u7hm3k). Inline style cannot go the same way without a nonce or hash scheme for the islands' style attributes, which is not scheduled. ADR gjrfvv.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I16 · Console chat paths are for all logged in
- **Applies to**: Chat paths
- **Rule**: console chat's screen and API paths are all reachable by everyone logged in — reads and writes deal only with the logged-in person's own. They are not under the boards, so those paths are written separately (authentication only). The gate looks only at login — there is no channel switch. A write requires a CSRF token.
- **Why**: the same as WAU-I7's default, "a read is for everyone logged in". Before 2026-09-21 it was a laboratory stage reached by the admin role only; it opened to everyone on 2026-09-21 (ADR qp0022, third round), and on 2026-09-22 Google Chat was removed, leaving this screen the only surface. The screen's behavior is `console_chat`.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I17 · Google login, then GitHub login
- **Applies to**: Sessions with GitHub login on
- **Rule**: the login is the Google login and then the GitHub login: with the GitHub login configured, a session reaches nothing but the GitHub login until its person holds a usable GitHub token; right after a Google login a person with none passes through the OAuth App's GitHub authorization and lands where the login was going. The gate is the session gate itself, on every guarded handler, admins included. A refused navigation goes through the GitHub login and comes back; a refused fetch gets 401. A failed GitHub login lands on the login page with its reason, the GitHub login again and logout — never in the app. A check that throws is refused (a navigation gets a page saying so with 503, a fetch 503) and is not sent to GitHub. With no GitHub login configured, nothing is asked. The return address is held with the connect's state and is a path on this site only, like the login's.
- **Why**: every GitHub call for a person uses that person's token with no App fallback, so a session without one reaches screens that fail one by one; a gate that opens when it cannot decide is not a gate — decided 2026-10-01. Decisions: ADR qp0149, ADR mn4k2t; the OAuth App: ADR b4n7qk.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-I17a · GitHub login shown; logout ends it
- **Applies to**: GitHub connection
- **Rule**: the login is the Google account and the GitHub account: the GitHub login shows under the Google account — on the rail in the card that rises over the avatar beside logout, on a phone in the more page's line — and logout ends the GitHub connection of the person whose session it was, revoking its token at GitHub. No "not connected" state is shown — no page is drawn without the GitHub login (WAU-I17); with none configured it shows the Google account alone. A logout that fails to end the connection still logs out; a revoke GitHub does not answer leaves the token valid there and is logged. A 401 from GitHub for the token that cannot be refreshed and an employee's leaving also end it; a session that ends by itself does not.
- **Why**: the login connects GitHub (WAU-I17), so logout is from both. Ending it with a session that idles out would stop Google Chat's GitHub work, which has no web session. Decision: ADR qp0170; the rail's card: ADR qp0190; no connect link: ADR mn4k2t.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### WAU-C1 · Login address (GET)
- **Applies to**: Login address
- **Rule**: input: the optional parameters error/logout. Output: always the login screen (the Google button if OIDC is on, else the keys-not-set notice; on dev and test one more line says the dev form is not available, WAU-I4) — error/logout only add one line of guidance. No side effects.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C2 · Form login
- **Applies to**: Login form
- **Rule**: none on any profile (WAU-I4): nothing accepts a username and password at the login address.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C3 · Google callback
- **Applies to**: the Google authorization return
- **Rule**: input: the Google authorization code. Output: on passing the domain re-check, a session with ordinary or admin permission is created and the saved original request is followed (the home if none); on failure, the login address + error.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C4 · Desktop app's login
- **Applies to**: `/native/login` → `qplay://auth` → `POST /native/session`
- **Rule**: when the person presses a sign-in button in the app (SHL-C7), it opens the handoff address in the system browser, behind the gate like any page (signed out, it goes through the login above and comes back; straight to the identity provider, without the login page, when the address says the person chose that in the app); the browser hands the app a one-time code, which the app trades with its PKCE verifier for an ordinary session of that person — same row, cookie and idle limit as a browser login (WAU-I13, PID-I9), kept by the app over its own quit (SHL-C7), the same per-request checks (WAU-I2, WAU-I5, WAU-I17). The code, its 60 seconds and the PKCE check are `native_apps` I3–I5 (ADR ky0e5u).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C5 · Desktop app's relay socket
- **Applies to**: `GET /native/relay`, upgraded to a WebSocket
- **Rule**: it is held to a write's rules before the upgrade: the session cookie of an admitted person with the GitHub half (WAU-I2, WAU-I5, WAU-I17), and the origin rule of a write (`Sec-Fetch-Site` exactly `same-origin` when sent, else `Origin` equal to the app's own; neither is a refusal). A refusal is an HTTP status, no WebSocket. It sits outside the per-handler guard because an upgrade never reaches one, and checks the same session itself; what the socket carries is `ship_relay`'s (ADR r7xk2p).
- **Why**: a GET that opens a channel which writes.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C6 · Logout (POST)
- **Applies to**: Logout
- **Rule**: input: the CSRF token. Output: the session is invalidated, its person's GitHub connection is ended (WAU-I17a), and it goes to the login address + logout (the login screen with the logout notice).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C7 · Root address
- **Applies to**: Root address
- **Rule**: a 302 to the home.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C8 · Access denied
- **Applies to**: Role missing
- **Rule**: forward to the custom 403 page.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C9 · Paths outside the gate
- **Applies to**: Ungated paths
- **Rule**: the 2 chat webhooks, the GitHub webhook, the announcement and deployment control API, the dev console, the DDL·specification token download links, the internal quvi MCP relay (the caller is the claude of a conversation sandbox, not a browser), a conversation sandbox's 원격 서버 commands (`/mcp-relay/remote/…`) and its PC 경유 네트워크 connections (`/net-relay`, a WebSocket that checks its turn token itself before the upgrade — `remote_dirs`), the app login's code redemption (its credential is the one-time code and PKCE verifier; it refuses a request its browser says came from another site, `native_apps` I5), the login address, the static resources (including the web push service worker and manifest — why they stand at the root address is `console_push` I14) and the error pages pass without authentication; of those the webhooks, the API, the dev console, the relay and the sandbox's two are also CSRF-exempt. Each domain owns its authentication (the OIDC token·HMAC·bearer·an unguessable token with an expiry·the turn token).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C10 · Audit log screen (admin)
- **Applies to**: Audit log screen
- **Rule**: entries in reverse time order, 50 a page, with the path turned into Korean by the label map (the raw path if unregistered). On the right of the same screen, the ship history, kept separately, 25 a page. Below them, the urgent alerts' record — who sent each to whom and when, and what each recipient did, never its words, 25 a page — and the 휘발 메시지' record — who sent each to whom and when, when each opened it and whether it was taken back, never its words (MSG-I10), 25 a page. Each of the four lists pages on its own parameter, so paging one does not move the others.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C11 · View-wide model
- **Applies to**: Every view
- **Rule**: every controller view gets an admin flag and the current user's email. Only tab and button exposure looks at them.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-C12 · Authorization of console paths
- **Applies to**: Console paths (2026-09-17, q-play#349)
- **Rule**: all of the below pass the gate as "a request that hits no explicit rule = authentication only"; the write and the "only your own" are checked by the controller and the service.
  - `/home` `/more` — everyone logged in. The numbers and lists are keyed to one's own email.
  - `/my/issues/data` and the `/explain` `/start` POSTs (홈's 내 작업; the page address redirects to 홈) — everyone logged in, only issues assigned to one's own email. The POSTs go only to one's own DM.
  - `/my/prs/data` and the `/conflict-fix` `/retest` POSTs (홈's 내 작업; the page address redirects to 홈) — everyone logged in, only cycles one authored (the service compares the author email).
  - The deployment work (the delivery start·SI dev-network completion·final delivery·the three requests·the 다큐브 개발망 deployment record·tag creation) is not a web path: it is the conversation's work tools, each with its own permission (`work_tools` I3, ADR w3k9tz).
  - `/servers/**` (서버) — the page is for everyone logged in; its data answers each person their own hosts as control-plane declares them, and a manager — a deploy-request recipient or the configured CTO — every customer domain besides, while anyone else reads only the domains they reach; registering or saving a domain is the managers', and so are a customer domain's 항상 승인받기 patterns (`/servers/domains/:name/always-ask` and its `/remove` POST, 403 otherwise), each audited (`native_apps` I18, `ship_relay` I15, `remote_dirs`, ADR v2k8nq, ADR d0aw9x). There is no `/ship` screen and no ship is started from the console.
  - `/dojo/**` — listing and creating are for everyone logged in (the list is one's own; an admin sees all), and closing is for the owner or an admin.
  - `/ship/ssh/**` — reading the domains is for everyone logged in, answered as `/servers/**` answers a customer domain; setting or deleting a server-held customer account — the shared one or the agent account — and forgetting its host key are the managers'; neither account's route is in the audit log, its body being a secret (`ship_relay` I2b, ADR r7xk2p).
  - `/ship/app/**` and `/relay/**` (the desktop app's delivery and relay calls) — the gate is authentication only; every call answers only a person control-plane declares to reach the domain concerned, and the delivery list a person who reaches at least one (`ship_relay` I1b, I11). `/ship/app/jobs/:id/package` is the only way a ship package leaves the server for a device (`ship_relay` I14).
  - `/native/hosts`, `/native/ssh-issuer` — everyone logged in; the first answers only the person's own rows, the second only where the certificate issuer is and who the person is (`native_apps`).
  - `/servers/fleet-boxes` — everyone logged in, answered with the logged-in person's own internal boxes, and the configured CTO every internal box of the declaration; setting a box's switch or its 항상 승인받기 is the configured CTO's alone (403 otherwise), audited. `/relay/**` answers a call of kind `fleet` only to its speaker while the box is one of their fleet boxes.
  - `/native/fleet` — everyone logged in, read-only: the person's own fleet boxes, each box's switch and the CTO's switch for them. No route under it writes.
  - `/native/remote/stop-all` — everyone logged in; it turns off only the person's own network through the PC, in their own conversations (`remote_dirs`).
  - `/admin/permissions/fleet` (+ the `/person` and `/box` POSTs) — the gate is authentication only; each handler answers the configured CTO alone (403 otherwise), as 권한 관리's endpoints do, and each set is audited.
  - `/webchat/**` — everyone logged in (WAU-I16). Reads and writes deal only with the logged-in person's own, and the request carries no target person (`console_chat`). Among them, `/webchat/remote-candidates` answers the servers the person may attach, and `/webchat/sessions/:id/remote-dirs` (GET, POST, and DELETE `…/:alias`) and `/webchat/sessions/:id/pc-net` (GET, POST) read and change part of the setup of the person's own conversation only (`remote_dirs`).
  - `/admin/gateway/quvi-link`(+`/add` `/update` `/remove` `/prompt/save` POST) — admin (the `/admin/gateway/**` rule and the audit as usual).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### WAU-A1 · Dev form account nothing can use
- **Applies to**: Dev form; prod without keys
- **Rule**: the dev form account is declared always admin with no domain check, and nothing can log in with it. On dev and test its only effect is the one-line notice on the login screen (WAU-I4). With the Google keys missing in prod, boot succeeds but nobody can log in.
- **Why**: a dev-only account existing while no form accepts it is the code as it stands, not a half-removal (ADR 1waich); nobody being able to log in without keys is the consequence of WAU-I4, not a bug.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A2 · CSP inline allowance is structural
- **Applies to**: CSP inline allowance
- **Rule**: that the CSP allows inline script and style is not a relaxation but a consequence of the current template structure — now only the login page's style (WAU-I15). Blocking external origins and frames and restricting form-action are the effective part of this header; defense against inline XSS is WAU-I15's rendering, which never turns raw HTML in its source into markup.
- **Why**: the shared frame's two inline scripts went with ADR 6u31zv.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A3 · No 고객사 screen
- **Applies to**: Customer settings
- **Rule**: there is no 고객사 screen. A customer's settings, registration and settings-status refresh are the conversation's admin work tools; reading a customer's deployment status is everyone's tool, its settings status an admin's (`work_tools` I3). No POST under the boards is allowed to ordinary users.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A4 · 공용 컨텍스트 관리 admin-only; MCP servers personal
- **Applies to**: Shared vs personal context
- **Rule**: the 공용 컨텍스트 관리 screen (the shared quvi UI 점검 registrations, memory, skills and the app prompts — `app_prompt`) is admin-only; an MCP server is always a person's own and is on 내 컨텍스트 관리, with no admin path to one (MSV-I6). The shared list's registration, editing and deletion are a screen under `/admin/gateway/`, while picking comes through the web chat's conversation setup — authorization there is the chat paths' (WAU-I16), and a person reaches only their own MCP servers and the shared memory, skills and registrations.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A5 · Audit covers boards and permission writes
- **Applies to**: Audit scope
- **Rule**: the audit interceptor looks only under the boards and at the permission writes — 권한 관리's, the fleet switches, and 서버's 항상 승인받기 patterns, PC 경유 네트워크 addresses and box switches (§4). A ship — started by the conversation agent's `ship_prepare` and reported by the desktop app — is not a board POST and is not caught; it is recorded in a separate ship history and shown side by side on the same screen — "a ship is not in the audit log" is not a bug.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A6 · Deploy and broadcast APIs unaudited
- **Applies to**: `/admin/deploy`, `/admin/broadcast`
- **Rule**: two operations under `/admin/` are outside the audit: the deployment control API (`/admin/deploy`) and the announcement API (`/admin/broadcast`). Only the board controllers carry the audit, so a POST on these leaves no row; both are bearer-token calls from outside the web login. A work tool's write that ran is audited by the work tools themselves (`work_tools` I11).
- **Why**: that is the audit's scope as the code stands, not a gap (ADR 1waich).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A7 · Audit actor can be `?`
- **Applies to**: No principal
- **Rule**: on a successful POST with no principal, the audit actor is recorded as `?`. It does not occur on any current normal path.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A8 · Deployment board writes open to all
- **Applies to**: Deployment board
- **Rule**: writes on the deployment board (delivery start·completion records·requests·the 다큐브 개발망 deployment record) are for everyone logged in.
- **Why**: the Chat card buttons have no role check, so the screen is the same — narrowing it means narrowing the card and the screen together (WAU-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A9 · Release-tag creation by its own list
- **Applies to**: Release tags
- **Rule**: creating a new release tag, alone, is for the members of the release-tag-creator list (`permission_lists`). The decision is made in one place from the email alone; the screen (button exposure·POST) and the Chat [진행] button (the presser's email) ask that same question (decided 2026-09-21). The web admin role and every other list are irrelevant. Anyone else does not see the button and asks with a tag request (q-play#410).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A10 · Customer servers independent of web admin
- **Applies to**: Customer servers
- **Rule**: customer servers have nothing to do with web admin permission. Who uses one is control-plane's declaration (`ship_relay` I1b), and who manages them is the deploy-request recipient list (`permission_lists`) and the configured CTO; being a web admin grants neither.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A11 · Post-login destination is not the landing
- **Applies to**: After login
- **Rule**: the destination after a successful login is not "always the landing". Someone who arrived at a protected deep link and then logged in returns to the original address.
- **Why**: the "always the landing" enforcement was removed on 2026-05-13.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A12 · Google login not verifiable in dev
- **Applies to**: Dev verification
- **Rule**: the Google login path cannot be verified in dev: the keys are empty so OIDC is not wired up, and the domain re-check and the principal-name pinning only really run in prod.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A13 · Audit log's numbers are arbitrary
- **Applies to**: Audit log numbers
- **Rule**: the audit log's numbers (the 2000-character parameter cut·50 audit rows·25 ship rows·25 urgent-alert rows a page) are arbitrary, not evidenced, and may be changed.
- **Why**: the parameter cut was decided at implementation without asking (confirmed 2026-08-21), and the page sizes came with the screen's paging (q-play#621, replacing a single list of 200 beside 50 ship rows) with no recorded basis; the values are kept as they are (ADR 1waich).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A14 · Access-denied page accepts every method
- **Applies to**: Access-denied page
- **Rule**: the access-denied page accepts every method, not only GET. Denial handling forwards the original request to `/403`, and a forward keeps the method, so a rejected POST (insufficient role·no CSRF token) arrives at `/403` as a POST.
- **Why**: accepting only GET shows the 403 as a 405 Method Not Allowed and hides the cause (found in q-play#377 on 2026-09-21).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WAU-A15 · CSRF meta lives only in the shared head
- **Applies to**: CSRF token meta
- **Rule**: the CSRF token meta exists in exactly one place, the shared head fragment. Screen scripts (the 더보기 switches·chat) read `_csrf` and `_csrf_header` from it.
- **Why**: the console swaps only the body (SHL-I12), so a meta in a screen's head disappears after the first screen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **The behavior of console chat** (the channel decision·the identity of input events·reading only one's own): `console_chat`'s concern; this spec holds only those paths' gate classification (WAU-I16).
- **The GitHub webhook HMAC and the bearer token of the announcement/deployment control API**: the GitHub and deployment domains' concern.
- **Issuing and expiring the token download links** (specifications): each feature's concern; this spec holds only the no-authentication classification.
- **Minting and redeeming the desktop app's one-time login code, and the app itself**: `native_apps`; this spec holds only the two addresses' gate classification and that the session it makes is an ordinary one.
- **Issuing, verifying and revoking the internal quvi relay's turn token**: QLK-I16 · QLK-I17; this spec holds only the no-authentication and CSRF-exempt classification.
- **The operational procedure of blue-green slots and graceful shutdown**: the deployment runtime's concern; the session is in the DB and survives a slot switch (WAU-I13).
- **The meaning of the board operations themselves** (merge·hand-over·revert·deployment record correction): the gateway and deployment domains' concern; this spec holds only *who can reach it and what is recorded*.
- **Who is on the admin list**: the CTO's choice on the permission page (`permission_lists`). The list started as the web admin markers of the day before (`permission_lists` I7), themselves the roster of 2026-08-11 (**CTO + in-house staff**, confirmed 2026-08-21).
- **The Google console side of the configuration** (the OAuth client·the Internal consent screen·registering redirect URIs): a human procedure; this spec holds only the contract that the server *does not trust that configuration and re-checks it*.

## Appendix

### Open questions

- WAU-I13: whether a browser's sign-in outlives closing the browser — `decide: no, the cookie has no lifetime / yes, for the idle limit`. ADR wn3k7p decided yes for a single company's own console, for the iPhone home-screen app; on a PC that several people use, it leaves the last person signed in after they close the browser.
