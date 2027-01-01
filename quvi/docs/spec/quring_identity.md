# quring identity — Business Intent

> ID prefix: PID
> Related: ADR ac4mzq (Groups, and a Group reaching a Universe) · `universe` (UNI — what a Universe is on the data side) · `access_shaping` (AS — the Access Rules Request Attributes fill) · `agent_custom_context` (ACC — what a Group shares) · `orchestrator_adapter` (AGH-I27 — where what a Group narrows reaches a turn) · `auth_and_roles` (AR — the rules the sign-in carries over; AR-I26 is the UI check door quring repeats) · `quvi_link` (QLK — the app side that calls the door) · `config_binding` (CB-A9 — where the key is set) · `mcp_server_forward` (MSF — the issuer rules carried over) · `secret_at_rest` (SEC) · `deployment` (DEP-D20 — the hop that carries sign-in to quring)

## 1. Purpose / Why

quring is where a person signs in and what every other part of the product believes about who that person is, and what they may do on quring itself. A customer without an IdP still needs accounts, passwords and a second factor, and a customer with one still needs one place that adds roles, Custom Roles, groups and Request Attributes to the person the IdP vouched for. One deployment is one company, with no layer above it; inside it people are gathered into groups — pushed by the customer's directory, or made on quring where there is none — and a group, not a person, is what reaches a Universe, narrows what its members may use and shares skills and memories among them. A Universe is not an organization: it is the data side's unit that lets a crowd read a database with the same meaning, so one person may reach several through their groups, and each conversation stands in the one they chose. So quring keeps the people, their groups, their roles and their sign-in, and it is the only issuer of the tokens its own API and MCP surface accept. Those people are the very accounts of the quvi-data quring is deployed beside, so a person has one id, one password and one set of roles whichever screen they sign in to. When a person's work calls an MCP server — the data surface included — quring is that server's OAuth client like any other: the person consents once at the server's own authorization server, quring calls with the token that consent gave, and the server reads who is calling and what they hold itself, at each call. quring puts nothing of its own into that token and never hands on a token a person sent; it checks the person's account every time their work starts. What a person may do on quring — set what a Group narrows, publish an app, register an outside MCP Server — is a permission a component of the product declares; the customer never invents one, but decides who holds it by granting it to a Custom Role, which people receive from an Access Admin or from their IdP groups.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| usable account | An account that is not a tombstone, not revoked and not past its expiry. |
| tombstone | A deleted account; its id is never given to anyone again. |
| bound identity | An IdP `(iss, sub)` tied to one account. An account may have several. |
| login session | A browser's sign-in, live until it has gone unused for the idle limit, is pushed out, or is ended. |
| ticket | A short signed proof that a person passed one sign-in step, accepted only by the next. |
| grant | A person's consent to one outside client, holding the one refresh id that is valid now, the name the client registered with, and when it was given and last refreshed. |
| active key | The signing key that signs new tokens. |
| retired key | A signing key that no longer signs but is still published until every token it signed has expired. |
| sealed | Encrypted under the at-rest key, as stored. |
| Permission | One quring action a component of the product (the product itself, an App the product ships, an extension MCP Server) declares by name and description. Customers cannot make one. |
| holder | A person who holds a Custom Role — given by an Access Admin (direct), or by an IdP sign-in through a mapping (IdP). |
| forbidden address | An address no MCP Server is registered at: a loopback or link-local one (cloud metadata services included). A name counts by the addresses it resolves to. Every other address is allowed, a private network's included — an enterprise's MCP Servers live there. |
| registered MCP Server | An MCP Server quring keeps for the whole deployment, which every conversation and every App meets: a name, an address, whether it asks before its writes, which kind of token it is called with, who registered it and when (PID-I36). quvi-data is one. |
| Group | A named set of accounts quring keeps; an account may be a member of many groups, and a group of many accounts. |
| IdP group | A Group the customer's IdP gives — pushed through SCIM, or read from an ID token's claim at sign-in. Its name and members change only from the IdP. |
| quring group | A Group made on quring, by an Access Admin or by the first start over a quvi deployment's people (PID-I33). |
| join condition | A condition over Request Attributes a quring group may hold: a usable account whose kept Request Attributes satisfy it is a member while they do. |
| member | An account in a Group: listed in it directly, pushed into it by the IdP, or satisfying its join condition. |
| linked Universe | A Universe a Group is linked to. A Group may be linked to none, one or several. |
| the person's Universes | Every Universe linked to a Group the account is a member of. |
| default Universe | The one of the person's Universes they chose as their default; when they chose none, or it is no longer theirs, the one with the lowest id; none when they have none. |
| session's Universe | The Universe a conversation stands in, fixed when it opens (PID-I30). |
| groups that apply | For one turn, the Groups of the turn's person that are linked to the session's Universe **or** linked to no Universe. |
| restriction | What a Group narrows for its members: tools turned off, the models they may choose, and tools that ask the person before each call. |
| kept Request Attribute | A Request Attribute quring keeps for an account — a name and one or more values — given by the IdP or by an Access Admin. |
| SCIM token | A bearer the deployment issues for its IdP's SCIM client; only its hash is kept. |
| agent's call | A call an agent makes on a person's behalf because a model chose it: a tool the Orchestrator calls in a turn — a Conversation Trigger's turn among them (PTG-I2) — or a call of an outside client the person consented to (PID-I12). |
| person's own call | A call quring makes because the person pressed something on its own screens: an App's call its host makes for them, a screen's read. No model chose it. |
| server grant | One person's consent, given at an MCP server's authorization server, to quring calling that server in their name: the server's access token and refresh token, both sealed, and the client quring was when the consent was given. At most one per person and server. |
| consent link | quring's address a person opens to give a server grant; a signed ticket in it names the person and the server it was made for, and opens once, in one browser, within 15 minutes. |

### Actions

| Action | Meaning |
|---|---|
| sign in | Check a password (and a second factor, and a forced change) or an IdP's ID token, then open a login session. |
| mint | Sign an access token from the account as it is at that moment. |
| refuse | Answer without a session or token, with the refusal's own code. |
| bind | Tie an IdP identity to an account. |
| rotate | Make a new key or refresh id the current one and stop accepting the old one for signing or refreshing. |
| revoke | Delete a grant or end a login session. |
| change | Apply a person's edit to their own account: the name, the password, turning the second factor off, new recovery codes. |
| seal | Encrypt a secret under the current at-rest key before storing it. |
| record | Write one audit line naming the account, the door and the outcome, never a secret. |
| admit | Create an account from a Signup Code and count one of its uses. |
| grant | (a Permission) Make a Custom Role hold a Permission. |
| hold | (a Permission) Have it through a Custom Role granted it. No built-in role holds a Permission. |
| register | Add an outside MCP Server to quring. |
| edit | Change whether a registered MCP Server asks before its writes — nothing that moves its tool names or Permissions. |
| remove | Take a registered MCP Server off quring. |
| read | Be shown an account, a Signup Code, a mapping or a registered MCP Server as it is now, or what an address says of itself before it is registered. |
| change | Create, edit, stop, restore or delete an account, its built-in roles or the built-in roles' IdP mappings. |
| issue | Make a password or a Signup Code, show it in that one answer and keep only its hash. |
| withdraw | Take away a built-in role an Access Admin gave. |
| stop | Revoke an account or give it an expiry; roles, Groups, kept Request Attributes and grants stay, and restoring brings it back. |
| delete | Turn an account into a tombstone: its password, name, default Universe and issue reason are cleared, and its roles, Custom Roles, Group memberships, kept Request Attributes, second factor, bound identities, login sessions and grants are removed. |
| refuse a change | Answer a change with its reason's code and change nothing. |
| link | Make a Universe one of a Group's linked Universes; unlink takes it away. |
| provision | Create, change, stop or delete an account or an IdP group on the IdP's word, through SCIM. |
| choose | (a Universe) Name, when a conversation opens, which of the person's Universes it stands in. |
| narrow | Apply a Group's restriction on top of what the deployment allows; it never widens it. |
| count as a member | Treat an account as in a Group at the moment the Group's members are read. |
| keep | Store a Request Attribute for an account, or replace the one its source gave before. |
| stand in | Fix, when a conversation opens, the Universe it reads for every turn after. |
| continue | Let a turn of an open conversation start. |
| make | Create a quring group. |
| call | Send a request to an MCP server in a person's name. |
| consent | Give a server grant: open the consent link, sign in and approve at the server's authorization server, and come back to the same browser. |
| refresh | Trade a server grant's refresh token at its authorization server for a new access token, and for a new refresh token where the server rotates it. |
| skip | Leave a person's run with no person present undone this time, recording why. |

## 3. Invariants

#### PID-I1 · quring is the one issuer, whether or not an IdP exists
- **Applies to**: every access token quring's API accepts for a person
- **Rule**: quring mints them, signed with its own key; an IdP only signs the person in. quring's API accepts only tokens of this issuer and this audience. Discovery is at the standard places (`/.well-known/openid-configuration`, `/.well-known/oauth-authorization-server`) and names the published keys. The conversation, the relay and a person's settings always stand and all need this issuer, so with no issuer address quring refuses to start and names the missing setting, rather than starting with them off.
- **See**: PID-C1 · PID-I11
- **Why**: quring's parts trust one issuer whatever the deployment, so a customer's IdP choice never changes what they accept.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/IssuerConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/OAuthServer.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/QuringIdentityVerifier.java`
- **Tests**: none
<!-- /generated -->

#### PID-I2 · A person is the account's id; an IdP identity is bound to it once
- **When**: a person signs in through the IdP
- **Evaluation**: first matching row, top to bottom

| # | Condition | Bind | Sign in |
|---|---|---|---|
| 1 | the `(iss, sub)` is already bound | no | as the bound account |
| 2 | the IdP gives no email, **or** the deployment requires a verified one and it is not | no | refuse |
| 3 | a usable account has that email as its id (case ignored) **and** already has another identity of the same issuer bound | no | refuse |
| 4 | a usable account has that email as its id (case ignored) | yes | as that account |
| 5 | a tombstone holds that id | no | refuse |
| 6 | otherwise | yes, to a new account with no password whose id is the email | as the new account |

- **Also**: where the deployment names allowed domains, PID-I41 and PID-I42 are asked first, of a bound identity too.
- **See**: PID-I41 · PID-I42
- **Why**: the account's id is the person everywhere — participants, authors, settings, audit; email decides only the first binding, so a later email change at the IdP moves nobody, and a second identity of the same IdP cannot take an account by claiming its email.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/IdpIdentities.java`
- **Tests**: none
<!-- /generated -->

#### PID-I3 · IdP roles and Custom Roles come only through a mapping and are replaced at each IdP sign-in
- **When**: a person signs in through the IdP
- **Rule**: the built-in roles and the Custom Roles an IdP gives are exactly those of the mappings whose attribute value the ID token carries (a list claim matches when one element equals the value; the claim's name matches whatever its letter case and separators, and two claims that differ only in those match nothing, unless one is spelled exactly as the mapping); they replace what that person held through the IdP, so a value that disappears takes its role away. System Admin and Access Admin never come through a mapping. Roles and Custom Roles an administrator gave are untouched, and a person given a Custom Role directly is not given it again through the IdP.
- **Also**: this is the only place IdP roles change. A token quring mints carries the Request Attributes it keeps (PID-I29), not every claim of the sign-in, so no server that takes the token may work the roles out from it again (AR-I30).
- **See**: AR-I8 · AR-I30 · PID-I15
- **Why**: the customer's permission system stays the authority over what it grants, without letting it grant the deployment-wide roles.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/IdpIdentities.java`
- **Tests**: none
<!-- /generated -->

#### PID-I4 · No door mints for an account that is not usable
- **Applies to**: every place a token is minted or an access token is accepted
- **Evaluation**: first matching row, top to bottom

| # | Condition | Mint | Refuse | Record |
|---|---|---|---|---|
| 1 | a login session asks for its browser token and the account is not usable | no | yes, and the session is ended | yes |
| 2 | a person's work starts — a turn, a Conversation Trigger's fire among them (PTG-I3) — and the account is not usable | no | yes, the work does not start | yes |
| 3 | a running work refreshes a server grant (PID-I5) or mints a registered server's token (PID-I36) and the account is no longer usable | no | yes, the call is not made | yes |
| 4 | an outside client exchanges a code or a refresh and the account is not usable | no | yes; the grant is kept, since revocation and expiry can be undone | yes |
| 5 | an access token arrives whose account stopped being usable | — | yes, at the latest 30 seconds after the account stopped | no |
| 6 | otherwise | yes, from the account as it is now | no | yes, for the outside client's tokens |

- **Why**: a person who left, or whose access was revoked, must stop at the next thing they start, whether a person or a schedule starts it; a token already out lives only minutes.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AuthController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/OAuthServer.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/PersonRunChecks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/QuringIdentityVerifier.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/McpOAuthService.java`
- **Tests**: none
<!-- /generated -->

#### PID-I5 · A person's work calls an MCP server only with that person's own server grant
- **Applies to**: every call a person's work makes to an MCP server the deployment attaches — a turn's tool, a screen's read, an App's call, a Conversation Trigger's turn
- **Evaluation**: first matching row, top to bottom

| # | Condition | call | refresh | consent |
|---|---|---|---|---|
| 1 | the person has a server grant whose access token has more than a minute left | yes, with that token | no | no |
| 2 | the person has a server grant that its authorization server refreshes | yes, with the new token | yes, one at a time per grant | no |
| 3 | the server answers 401 to an access token that had time left | yes, once more with the refreshed token; a second 401 fails the call | yes, once; not again when another call already replaced the token | as row 6 when the person has no refresh token (the grant is deleted); otherwise as rows 4 and 5 |
| 4 | the authorization server refuses the refresh (`invalid_grant`, or a 4xx without a standard error) | no | — | as row 6; the grant is deleted |
| 5 | the refresh fails otherwise (unreachable, 5xx, 429, a refused client) | no; the call fails | — | no; the grant is kept |
| 6 | otherwise | no | — | yes, the person has no server grant: a turn that has no other server the person has consented to ends with the consent link as its answer, never as a tool result (AGH-I29 leaves one server out and goes on with the rest); a screen or an app is refused with it |

- **Also**: quring is a standard OAuth 2.1 client of the server: it finds the authorization server through the server's Protected Resource Metadata (RFC 9728), whose resource must be the server's address and, for an https server, the authorization server https too; reads that server's metadata (RFC 8414), all of whose endpoints are https when it is; and becomes its client by the client its registration names when the registering person gave one (a client registered in advance at that authorization server — for one that takes neither of the next two — with its secret when it has one and the scope to ask for), otherwise by quring's own Client ID Metadata Document where the authorization server takes one, otherwise by Dynamic Client Registration, as a public client with no secret. Consent is authorization code with PKCE S256 and the server's address as `resource`, and asks for a scope only when a client registered in advance names one. Where the authorization server takes neither a Client ID Metadata Document nor Dynamic Client Registration and the registration names no client, no consent can begin: the person is told that reason, and that the registration must name a client, where the consent link would stand. A rotated refresh token replaces the stored one. Calls that need the same grant refreshed take turns, whatever the number of instances: a call whose turn comes looks at the stored grant again and refreshes only if it still has to, and one whose turn does not come fails as row 5, sending nothing. quring puts nothing into the token — who the person is, their roles and their Universes the server reads at each call — and the token the person sent quring never goes on to a server.
- **See**: PID-I4 · PID-I37 · PID-I10
- **Why**: a server keeps authority over who may do what in it, as it does for any MCP client, so what the person holds now — not when they last signed in, nor what quring would claim for them — decides what the server opens. A refused refresh will not come back by retrying, and a grant kept after it would hide the consent link forever. An authorization server that rotates refresh tokens takes one sent twice for a stolen one and revokes the grant with the tokens it just gave, so two refreshes at once cost the person their consent (ADR xp2ggy).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/McpOAuthService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/OAuthDiscovery.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/OAuthTokenClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/RefreshTurns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### PID-I6 · A password sign-in passes its steps in a fixed order
- **When**: a person presents an id and a password
- **Evaluation**: first matching row, top to bottom

| # | Condition | Sign in | Refuse |
|---|---|---|---|
| 1 | password sign-in is turned off | no | yes, before the password is checked, with its own code |
| 2 | the id is paused | no | yes, before the password is checked, not counted |
| 3 | the password does not match, **or** the id is unknown | no | yes, the same answer for both, counted |
| 4 | the account is not usable | no | yes |
| 5 | the account has a second factor on, **or** one of its roles requires one | no — the next step is the second factor, or its enrolment | no |
| 6 | the account must change its password | no — the next step is the change | no |
| 7 | otherwise | yes | no |

- **See**: AR-I4b · AR-I23 · AR-I29 · PID-I7
- **Why**: the same order quvi-data keeps, so a correct password neither gets through a pause nor reveals whether an account exists or is closed.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginAttemptGuard.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java`
- **Tests**: none
<!-- /generated -->

#### PID-I7 · A second-factor code is accepted once, and its tries are counted apart
- **Applies to**: the second step of a password sign-in and enrolment
- **Rule**: a TOTP code is accepted only for a step later than the last accepted one, and a recovery code only once. Wrong codes are counted per id in a count of their own, which pauses the id as passwords do. The authenticator secret is stored sealed. Recovery codes are made when enrolment completes **or** when the person replaces them (PID-I19), shown that once, and stored only as a keyed hash; a replacement makes every earlier code unusable. Each step is reached only with the ticket of the step before, which lasts five minutes and no longer than the password it was earned with: once that is changed or reset, the ticket is refused as an expired one is.
- **See**: AR-I23 · PID-I10 · PID-I19
- **Why**: a six-digit code without a count of its own is guessable, and one accepted twice is a replay.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/SecondFactors.java`
- **Tests**: none
<!-- /generated -->

#### PID-I8 · Signing up needs a Signup Code, and the code decides roles and Groups
- **When**: someone submits the signup form
- **If all**:
  - the deployment turned signup on
  - password sign-in is on
  - the Signup Code is unrevoked, unexpired and under its use cap
  - the id is free, tombstones included, letter case ignored
  - the Signup Code's Universe exists and is not being dissolved (UNI-I12)
- **Then**: admit — the account gets the Signup Code's roles (never a deployment-wide one), becomes a direct member of its quring groups, and gets its account expiry and issue reason; the use is counted last, so of two people racing for the last use only one gets an account
- **Otherwise**: refuse
- **See**: AR-I9 · AR-I10
- **Why**: there is no public signup; the person who issued the code, not the applicant, decides what the account holds.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java`
- **Tests**: none
<!-- /generated -->

#### PID-I9 · A login session ends by idleness, by being pushed out, or with the password
- **Applies to**: login sessions and grants
- **Rule**: a session ends when it has gone unused for the deployment's idle limit; when the deployment sets a concurrent limit, opening one more ends the oldest live ones of the account — web_quvi's included, since both doors keep their sessions in one place (PID-A1). Use is recorded at most once a minute on either door, so a session counts as live until two minutes past its idle limit. A web_quvi session quring finds past that is removed without an end of quring's own, as quvi-data removes one: web_quvi records its end. A password change ends every session and revokes every grant of the account. Sign-out ends the session it is sent from. However a session ended, the access token its browser took is refused at the next request, and a conversation or list stream it opened ends within 30 seconds; an outside client's token hangs on its grant, not on a session. The idle and concurrent limits are the deployment's: a value the operator saved on the quvi-data beside quring (the deployment row of its Universe settings, read at every opening and never written) is quring's too, and a column left empty takes quring's own default (`QUVI_AGENT_LOGIN_IDLE_MINUTES`, `QUVI_AGENT_LOGIN_CONCURRENT_LIMIT`), so a deployment keeps the terms it had when it moves over. A saved value applies to the sessions opened after it (AR-I27, AR-I28); quring has no screen that saves them.
- **See**: MSF-IA6 · PID-C4 · PID-A1
- **Why**: whoever held the old password may have signed in or approved a client; changing it must cut both off. A token that outlived its session would let a person who was pushed out go on asking and reading. A limit counted per door would let one account hold the limit on each.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/Grants.java`
- **Tests**: none
<!-- /generated -->

#### PID-I10 · quring does not start without the at-rest key, and stores no secret in the clear
- **Applies to**: the second-factor secrets, the signing keys and the deployment's own random keys
- **Rule**: with no at-rest key quring refuses to start and names the missing setting, never a value. Every such secret quring stores is sealed first. When the quvi-data beside it (PID-A1) holds a key, it is the same key, so each side opens the second factors the other sealed; a quvi-data with none (DEP-D24) cannot open what quring sealed. A second-factor secret quvi-data stored in the clear, as a quvi-data without a key does, opens as written and stays so until its enrolment is confirmed on quring, which seals it as quvi-data does when it holds a key. Rotating the at-rest key is rolling: the new key seals, previous keys only open, and at startup every secret sealed under a previous key is sealed again under the new one.
- **See**: SEC-I6 · DEP-D24
- **Why**: a person's sign-in secrets and the key that signs everyone's tokens must not leak with a database dump, so the mode that stores them in the clear (SEC-I7) does not exist here. A secret in the clear is quvi-data's own choice and stays readable by the quvi-data that wrote it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/atrest/AtRestCipher.java` · `quvi-agent/src/main/java/com/daquv/quviagent/atrest/DeploymentSecrets.java`
- **Tests**: none
<!-- /generated -->

#### PID-I11 · The signing key rotates by age or on demand, and a retired key is published until its tokens expire
- **Applies to**: the issuer's signing key
- **Rule**: one key signs; it is replaced when it reaches the deployment's maximum age, or at once when a System Admin asks. A rotation asked for is recorded with the new key's id; one asked for by anyone else is refused and recorded. The replaced key stops signing but stays in the published keys until the longest-lived token it signed has expired, then it is deleted. The private key is stored sealed and never leaves quring; the published keys hold public parts only.
- **Why**: a key must be replaceable without signing everyone out, and a key that only ever grows older is a standing risk.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/SigningKeys.java`
- **Tests**: none
<!-- /generated -->

#### PID-I12 · An outside client gets a token only through a signed-in person's consent
- **Applies to**: the issuer's authorize, token and registration endpoints
- **Rule**: clients register by Dynamic Client Registration, or by Client ID Metadata Documents on the hosts the deployment trusts; PKCE with S256 is required. Consent is given on quring's screen by a signed-in person, whose account the screen names by its id before they answer; from there they may sign in as another account and come back to the same request. A wrong client or redirect address is written on that screen and never followed, and any later error goes back to the client's address with the issuer named. A code lives 60 seconds and is used once, and only while the sign-in that gave the consent is open; a refresh is rotated on every use, and one presented again revokes its grant. A token is issued only for an audience the deployment knows — quring itself, the data surface when one is attached, and the addresses it adds.
- **See**: MSF-IA2 · MSF-IA3 · MSF-IA6 · PID-I4
- **Why**: the same rules quvi-data's issuer keeps, so moving the issuer to quring changes no client's experience.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/ClientMetadataDocuments.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/Grants.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/OAuthServer.java`
- **Tests**: none
<!-- /generated -->

#### PID-I13 · No secret reaches a log line or a response
- **Applies to**: passwords, second-factor secrets and codes, recovery codes, tickets, session cookies, access and refresh tokens, codes, signing keys, the at-rest key
- **Rule**: none of them is written to a log at any level up to DEBUG. A response carries one only when it is the answer itself — a token from the token endpoints, recovery codes once when they are made, the authenticator secret once when enrolment starts — and those answers are not cached. The session cookie travels only as an HttpOnly cookie, never in a body. A refusal names its reason by code, never by the value refused.
- **Why**: logs are kept and read by people who must not be able to act as someone else.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/AuthApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/TokenResponse.java`
- **Tests**: none
<!-- /generated -->

#### PID-I14 · A Permission is declared by a component, never made by a customer
- **Applies to**: every Permission
- **Rule**: a Permission exists because a component of the product declares it, with its name and its description and nothing about who holds it; the declarations are gathered once when quring starts, and one name declared twice stops the start. The one declaration that changes while quring runs is a registered outside MCP Server's: the scopes it declared when it was registered are Permissions for as long as it is registered, and each is named under the server's registered name so none can be another component's (PID-I36). A customer only grants declared Permissions to Custom Roles. A granted name no component declares any more opens nothing.
- **See**: PID-I15 · PID-I16
- **Why**: the product owns what can be done and the customer owns who is trusted with it; a customer-made permission would be a name nothing enforces.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/permission/Permission.java` · `quvi-agent/src/main/java/com/daquv/quviagent/permission/PermissionCatalog.java` · `quvi-agent/src/main/java/com/daquv/quviagent/permission/PermissionSource.java`
- **Tests**: none
<!-- /generated -->

#### PID-I15 · Whether a person holds a Permission is judged at each action, from the account as it is then
- **When**: a person attempts an action a Permission gates
- **Evaluation**: first matching row, top to bottom

| # | Condition | Refuse | Record |
|---|---|---|---|
| 1 | the account is not usable | yes | yes |
| 2 | the person holds — directly **or** through the IdP — a Custom Role granted the Permission | no — the person holds it | no |
| 3 | otherwise | yes | yes |

- **See**: PID-I3 · PID-I4 · PID-I16
- **Why**: a role withdrawn or a group left must close the action at the next attempt, not when a remembered answer expires; a token's lifetime is the most a stale role can last.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/IdpIdentities.java` · `quvi-agent/src/main/java/com/daquv/quviagent/permission/Permissions.java`
- **Tests**: none
<!-- /generated -->

#### PID-I16 · quring's own Permissions and the actions they gate
- **Applies to**: the Permissions the product declares for quring
- **Rule**: each Permission gates the actions in its row. No built-in role holds one — an Access Admin gives each to the people it trusts with it through a Custom Role.

| # | Permission | Gates |
|---|---|---|
| 1 | `quring.group-restriction.write` | setting what a Group narrows (PID-I31) |
| 2 | `quring.shared-context.write` | writing the skills and memories shared with the whole deployment |
| 3 | `quring.mcp-server.register` | registering an outside MCP Server (PID-I18), reading an address before registering it, reading, editing and removing the registered ones (PID-I36), and reading and changing the Tool Screens of their tools (TSC-I6) |
| 4 | `quring.app.publish` | creating, changing and removing an app, since every app is seen by everyone |
| 5 | `quring.shared-context.approve` | approving and declining another person's Approval Request for the skills and memories shared with the whole deployment (ACC-I30) |
| 6 | `quring.shared-context.maintain` | applying one's own change to the skills and memories shared with the whole deployment without another person's approval (ACC-I26 row 3) |
| 7 | `quring.announcement.write` | listing, writing, scheduling and taking down the Announcements every console screen shows, and their groups (ANN-C1) |
| 8 | `quring.domain.manage` | registering, editing and deleting customer domains' kept accounts, who may use each, their host key pins and always-ask patterns (RD-I30) |
| 9 | `quring.box.manage` | an internal box's switch and its always-ask patterns (RD-I30) |
| 10 | `quring.notice-room.manage` | making a Notice Room, its name, the Group it follows, who writes in it and whether agents read it — never reading it (MSG-I20) |
| 11 | `quring.usage.read` | reading how much the Orchestrator's accounts have used, by account name, and the tokens each model used (AGH-I45) |
| 12 | `quring.ask-order.manage` | reading, making, changing and deleting Ask Orders: whom agents ask, in which order, and how long each is waited for (ASK-I3); and the holidays their working hours leave out (ASK-I15) |

- **Also**: System Admin and Access Admin hold none of them; a person gets one through a Custom Role. The Permissions that open a System Admin setting to more people are PID-I40's. A Custom Role bound to a Permission under a name it had before (`quring.org-preset.write` for row 1) holds it under its current name.
- **Not a Permission**: a conversation trigger is not gated by a Permission: a person sets up only their own, and a spoken input reaches a trigger only from its owner or a registered server.
- **See**: PID-I14 · PID-I15 · PID-I40
- **Why**: each of these changes what everyone in the deployment works with, so it is opened to the people the customer trusts with it, not to every person who signs in. Who those people are is the customer's to say, so the product holds none for them: the first account, an Access Admin, gives them (PID-I39), and a role the code opened for itself would be a grant no Access Admin made and none could take back.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/announcement/AnnouncementPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/GroupPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpServerPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/permission/Permissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/usage/report/UsagePermissions.java`
- **Tests**: none
<!-- /generated -->

#### PID-I17 · Only an Access Admin grants Permissions and gives Custom Roles, and every change is kept
- **Applies to**: reading and changing a Custom Role on quring — its name, description, Permissions, direct holders and IdP mappings
- **Evaluation**: first matching row, top to bottom

| # | Condition | Refuse |
|---|---|---|
| 1 | the caller is not an Access Admin | yes |
| 2 | the name is empty or already used by another Custom Role, case ignored | yes |
| 3 | a Permission named is not declared | yes |
| 4 | a direct holder named is not a usable account **and** is not a direct holder of that Custom Role already | yes, naming the account |
| 5 | the change binds a Permission of PID-I40 to a Custom Role the caller holds, **or** makes the caller a direct holder of a Custom Role bound to one it did not hold | yes |
| 6 | otherwise | no — keep the change as one revision holding the whole definition after it (the revision before it is its before), naming the Access Admin and the time, and record it |

- **See**: AP-I2 · AR-I14 · PID-I3 · PID-I21 · PID-I40
- **Why**: who could do what, and since when, must be answerable later; the audit line is what was done, the revision what it changed. A Permission of PID-I40 is a piece of System Admin, and an Access Admin cannot give itself System Admin (PID-I21 row 2), so it cannot give itself that piece either. A stopped account keeps its Custom Roles so that restoring it brings them back, and changing the other holders must not take them away. An IdP sign-in replacing what a person holds through the IdP is the mapping applied, not an edit, so it is only recorded (PID-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/CustomRoles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/CustomRolesController.java`
- **Tests**: none
<!-- /generated -->

#### PID-I18 · An MCP Server is registered only by a holder and never at a forbidden address
- **When**: a person registers an MCP Server on quring for everybody, or reads an address before registering it
- **If all**:
  - the person holds `quring.mcp-server.register` (PID-I15)
  - the address is an absolute `http` or `https` address with no user part
  - the address is not a forbidden address: neither its host nor any address its name resolves to is loopback (`127.0.0.0/8`, `::1`), unspecified or link-local (`169.254.0.0/16`, `fe80::/10`, and the cloud metadata addresses outside them, `fd00:ec2::254` and `100.100.100.200`). Another server behind quring's own host, told apart by path (quvi-data's `/mcp/data`), is allowed
- **Then**: register, or read it
- **Otherwise**: refuse, naming which failed, and record the refusal
- **Also**: no deployment setting adds an address to the allowed ones or takes one from the forbidden ones. A server a person registers for themselves needs no Permission; its address is held to the same forbidden ones and to more, at every connection (MSV-I19).
- **Why**: a registered server receives the people's requests and, through them, their data, and quring reaches it from quring's own network. Who may add one is the Permission (PID-I15), which the deployment already keeps; what it may never reach — the machine itself, the cloud's metadata service — is the same for every deployment, so it is fixed and no one sets it. A private network address is allowed because that is where an enterprise's MCP Servers live.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/permission/McpServerRegistrations.java`
- **Tests**: none
<!-- /generated -->

#### PID-I19 · A person changes only their own account, and only from their browser's sign-in session
- **When**: a person reads or changes their own account — the name, the password, the second factor and recovery codes, the grants they gave
- **Evaluation**: first matching row, top to bottom

| # | Condition | Change | Refuse | Record |
|---|---|---|---|---|
| 1 | the request carries no live login session of a usable account — an access token alone included | no | yes | no |
| 2 | a change whose body is not JSON | no | yes | no |
| 3 | changing the password, **and** the account has no password or the current password does not match | no | yes, a mismatch counted as a password failure | yes |
| 4 | turning the second factor off, **and** a role of the account requires one | no | yes, before any code is checked | yes |
| 5 | turning the second factor off **or** replacing recovery codes, **and** the code given is neither a TOTP code PID-I7 accepts nor an unused recovery code | no | yes, counted as PID-I7 counts | yes |
| 6 | revoking a grant that is not the person's own | no | yes, the same answer as a grant that does not exist | no |
| 7 | otherwise | yes — a new password ends every session and grant (PID-I9) and opens a new session for this browser; turning the second factor off deletes the recovery codes too; replaced recovery codes are shown once (PID-I13); a revoked grant's refresh is refused at its next use (PID-I12) | no | yes, except a read |

- **Also**: the person is the session's; no request names whose account it is. Reading the account says which admin actions the person may take now, for the screen to offer; the action itself is still judged when it is taken.
- **See**: AR-I23 · PID-C2 · PID-I6 · PID-I7 · PID-I9 · PID-I11
- **Why**: an outside client also holds an access token, and none must be able to turn a person's second factor off, change their password or drop their consents; a stolen browser session must still not change the password or the second factor without what the person knows or holds; a role that requires a second factor (AR-I23) is not something its holder opts out of.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/MyAccount.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/SecondFactors.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccountController.java`
- **Tests**: none
<!-- /generated -->

#### PID-I20 · Only an Access Admin changes people; who reads them follows the role
- **Applies to**: accounts, their built-in roles, the built-in roles' IdP mappings
- **Evaluation**: first matching row, top to bottom

| # | Condition | Read | Change |
|---|---|---|---|
| 1 | the caller's account is not usable | no | no |
| 2 | the caller is an Access Admin | every account and every mapping | yes |
| 3 | the caller is a System Admin | every account | no |
| 4 | the caller is a Universe Admin | the accounts one of whose Universes is one of the caller's Universes | no |
| 5 | otherwise | no | no |

- **Also**: the built-in roles, and how many people hold each, are read by any person with a role. An account's Universes are shown here and change only through its Groups (PID-I27).
- **See**: AR-I1 · PID-I17 · PID-I21
- **Why**: the same split quvi-data keeps — whoever gives roles does not work with them, whoever runs the deployment or a Universe sees whom they work beside, and one rule judges every door, screen or not.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/PeopleController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/RoleIdpMappings.java`
- **Tests**: none
<!-- /generated -->

#### PID-I21 · A built-in role is given and withdrawn only as quvi-data allows
- **When**: an Access Admin creates an account with roles, or replaces the built-in roles it gave an account
- **Evaluation**: first matching row, top to bottom

| # | Condition | Refuse a change |
|---|---|---|
| 1 | the roles name two or more Semantic Layer levels | yes |
| 2 | the account is the caller's own **and** the change adds a role | yes |
| 3 | the change adds System Admin **or** Access Admin **and** the account has an expiry **or** is revoked | yes |
| 4 | the change withdraws Access Admin from the last account holding it | yes |
| 5 | otherwise | no — the roles an Access Admin gave become exactly these; those an IdP gave stay until the next IdP sign-in (PID-I3) |

- **See**: AR-I6 · AR-I19 · AR-I24 · AR-I25
- **Why**: separation of roles is a formality when giver and receiver are one; a deployment with no Access Admin has nobody left to give roles; and the roles that restore others must not expire or be revoked with no one able to bring them back.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java`
- **Tests**: none
<!-- /generated -->

#### PID-I22 · An account is stopped and restored, or deleted for good
- **When**: an Access Admin sets or clears an expiry, revokes, restores or deletes an account
- **Evaluation**: first matching row, top to bottom

| # | Condition | Refuse a change | Stop | Delete |
|---|---|---|---|---|
| 1 | the change sets an expiry **or** revokes, **and** the account holds System Admin **or** Access Admin | yes | no | no |
| 2 | the change sets an expiry that is not ahead | yes | no | no |
| 3 | the change deletes the caller's own account **or** the last Access Admin | yes | no | no |
| 4 | the change deletes | no | no | yes; the id is never given to anyone again |
| 5 | otherwise | no | yes — restoring lifts only revocation, and clearing an expiry is always allowed | no |

- **See**: AR-I16 · AR-I19 · AR-I24 · PID-I4
- **Why**: a person away for a while comes back as they were, while a person deleted leaves nothing a new account on the same id could inherit; the account that restores others is never the one stopped.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/QuringUser.java`
- **Tests**: none
<!-- /generated -->

#### PID-I23 · A password an administrator sets is made by quring only when one is needed, shown once and changed at the next sign-in
- **When**: an Access Admin creates an account or resets its password
- **Evaluation**: first matching row, top to bottom

| # | Condition | Refuse a change | Issue |
|---|---|---|---|
| 1 | a password is asked for, a reset included, **and** password sign-in is off | yes | no |
| 2 | a password is asked for, a reset included | no | yes |
| 3 | the account is created **and** the write says that it gets no password | no | no |
| 4 | the account is created with nothing said of a password, password sign-in is on **and** no IdP is connected | no | yes |
| 5 | otherwise | no | no; the account is created with no password |

- **Also**:
  - the password is random, the answer carrying it is not cached, and the account must change it at its next password sign-in (PID-I6 row 6). A reset also ends every login session and revokes every grant of the account (PID-I9).
  - the card says before the press whether a password is made. Where one is made while an IdP is connected, it says that the IdP's allowed domains and allowed emails do not hold back a sign-in with it. Where none is made and the person could not come in through the IdP either, it warns with the reason: none is connected, the account's id is not an email, or the connection does not let that address in.
- **See**: AR-I11 · PID-I13 · PID-I44 · SEC-I9
- **Why**: a password the administrator also knows must not become the person's lasting credential, and whoever held the old one must be cut off at once; showing it once and keeping only a hash leaves no copy to leak. For a person who signs in through the IdP it is of no use, and it opens a door the IdP does not guard.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/PeopleController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/people/AccountsArea.java`
- **Tests**: none
<!-- /generated -->

#### PID-I44 · An account's password can be taken away, but not the last way in for Access Admins
- **When**: an Access Admin removes the password of an account
- **If any**:
  - the account has no password
  - password sign-in is on, the account is an Access Admin's that could not come in through the IdP, **and** no other Access Admin has a password or could come in through the IdP
- **Then**: refuse
- **Otherwise**: the account has no password and no forced change, every login session of it ends and every grant of it is revoked (PID-I9). Where the person could not come in through the IdP, the card warns as PID-I23 says, and the person who presses decides.
- **See**: PID-I9 · PID-I21 · PID-I23 · AR-I29
- **Why**: a password an IdP account does not need is a door the IdP's allowed list and off-boarding do not close. A person left without a way in is helped by a reset; with no Access Admin able to sign in, nobody is left to do it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/people/AccountsArea.java`
- **Tests**: none
<!-- /generated -->

#### PID-I24 · A Signup Code is issued and revoked by the people who decide what it carries
- **Applies to**: issuing and revoking a Signup Code
- **Evaluation**: first matching row, top to bottom

| # | Condition | Refuse a change | Issue |
|---|---|---|---|
| 1 | the caller is not an Access Admin, a System Admin **or** a Universe Admin | yes | no |
| 2 | the roles hold System Admin **or** Access Admin | yes | no |
| 3 | the code carries roles **and** the caller is not an Access Admin | yes | no |
| 4 | the caller is neither a System Admin nor an Access Admin, **and** a Universe linked to one of the code's Groups is not one of the caller's Universes | yes | no |
| 4a | a Group the code names is not a quring group | yes | no |
| 4b | the caller is neither a System Admin nor an Access Admin, none of the code's Groups is linked to a Universe **or** it names none, **and** the Universe recorded on the code is not one of the caller's Universes | yes | no |
| 5 | an expiry **or** an account expiry is given that is not ahead | yes | no |
| 6 | otherwise | no | yes, when issuing: an expiry not named is the deployment's default validity; revoking leaves the accounts the code admitted as they are |

- **Also**: whoever may revoke a code reads it, whoever issued it.
- **See**: AR-I10 · PID-I8
- **Why**: a code hands a role grant and a place over in advance, so the people who decide those decide the code; stopping a leaked code belongs to whoever answers for its Universe, not only to the colleague who issued it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/SignupCodes.java`
- **Tests**: none
<!-- /generated -->

#### PID-I25 · Every change to people is recorded and reaches the next token
- **Applies to**: every change of PID-I20 to PID-I24
- **Rule**: each change is one audit line naming who made it, the account, Signup Code or mappings changed, and the kind of change; a password or a code is never in it, only that it changed. Nothing about the change is kept anywhere else: the next token minted for the account — the browser's, or the one a turn or a run starts with — reads the account as it is then (PID-I4, PID-I5).
- **Why**: who changed whom must be answerable later without the line itself becoming a secret, and a remembered answer would let a withdrawn role or a revoked account act until it expired.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/RoleIdpMappings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/SignupCodes.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditEntry.java`
- **Tests**: none
<!-- /generated -->

#### PID-I26 · A UI check enters an account only as far as an Access Admin allowed, and a read-only check session writes nothing
- **Applies to**: the screen check door (`GET /ui-probe-entry`, `GET /ui-probe-accounts`), each account's UI check mode, and the session the door opens
- **Evaluation**: first matching row, top to bottom (the entry)

| # | Condition | sign in |
|---|---|---|
| 1 | the key setting is empty (the door does not exist) | no — 404 |
| 2 | the key is wrong or missing | no, and nothing says whether the account exists |
| 3 | the request carries a UI check session | no |
| 4 | the account is not usable (deleted, revoked, expired, unknown) | no |
| 5 | the account's mode is Off | no |
| 6 | the mode is Full **and** the account holds System Admin or Access Admin | no |
| 7 | the mode is Read only | yes, a read-only session |
| 8 | otherwise | yes, a session with the account's own roles |

- **Also**:
  - **The door**: it exists only in a process given `quvi.ui-probe.token` (`QUVI_UI_PROBE_TOKEN`, the same name quvi's door reads; CB-A9) and an issuer address; the key arrives only in the `X-UI-Probe-Token` header and is compared in constant time, and it is never in a log line, audit line or error text. A refusal of the entry is always the same answer — a redirect to `/login` with no cookie — so it says nothing of which row refused. An accepted entry sets the session cookie and redirects to `/`; the screen takes its token as after any sign-in (PID-C2). The accounts list answers 404 with no body for a wrong or missing key.
  - **The list** `GET /ui-probe-accounts` is `{count, accounts[]}`, each `{user, mode, universeId, universeName, roles}`: `universeId` is the account's default Universe, `mode` is `READ_ONLY` or `FULL` as the entry would give it, `roles` are the effective built-in role names (given by an Access Admin or by the IdP), `universeName` is always null (quring keeps no Universe names). It lists an account only if the entry would open it (rows 4 to 6 refuse nobody listed), ordered by Universe id (none last) then account id; it carries no name, password, token, expiry or reason; a lookup failure is 503, never an empty list.
  - **Setting the mode**: only an Access Admin sets it, one account at a time, never their own. Full is refused for an account holding System Admin or Access Admin. A new account is Off, and a deleted account's id does not inherit it. A change is an audit line `UI_PROBE_CHANGED` with the old and the new value. Granting System Admin or Access Admin to a Full account demotes it to Read only in the same transaction, as a line of its own.
  - **A check session carries its mark**: the cookie says it signed in through the door and how far, and the access token it yields says the same (`quvi_ui_probe`); neither can be edited, and neither is a ground to rise — **the standing is read again from the account on every request**: the lower of what the session was given and what the account is allowed now. Off, or an account that is no longer usable, ends the session at that request (401, the cookie cleared, an audit line `LOGIN_REFUSED`); a Full session whose account is no longer Full, or has gained an administrator role, is read-only for the rest of its life.
  - **Read only is held by the server in front of every handler** under `/api/`: anything but GET, HEAD and OPTIONS is refused with 403, except the few POSTs that only read or end the session itself (taking the access token, signing out, the idle clock's two calls). Every other POST is refused by default, so a write added later is refused without anyone listing it; a POST that is really a read stays refused until it is listed. There is no socket that could write after connecting (the live streams are GET). A refusal is an audit line `PERMISSION_REFUSED`.
  - **No door out of the mark**: a check session — read-only or full — opens none of the sign-in doors (password, second factor, sign-up, IdP) and cannot use the entry; the only way to a new session is a new entry. Of the own-account calls beside those doors it may only read the account itself (`GET /api/auth/account`), which tells the screens what to show; every change of it is refused, Full included.
  - The same ground as AR-I26 (quvi's door): the key proves only that the caller is the UI check, not which account it may enter, and hiding an action on the screen stops nobody.
- **See**: AR-I26 · CB-A9 · PID-C1 · PID-C2 · PID-I9 · PID-I20 · QLK-I36 · QLK-I38
- **Why**: a key alone that chose the account would be a way into any account, administrators included. A mode an operator sets deliberately keeps the door to accounts built for it, and Read only gives the check what it needs, seeing every screen, with no means to change anything — which only the server can hold. Where this differs from quvi's door: quring's screen reads through POSTs it would otherwise have to leave out, so the allowed list is explicit; a check session counts against the concurrent session limit like any other; and a check session may not open any sign-in door rather than opening a read-only one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/UiProbe.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/UiProbeMode.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccessTokens.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/UiProbeDoors.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/UiProbeGate.java`
- **Tests**: none
<!-- /generated -->

#### PID-I27 · A person reaches a Universe only through a Group, and Groups change only by these hands
- **Applies to**: making, renaming and deleting a quring group; its direct members and join condition; linking and unlinking a Group's Universes; reading Groups
- **Evaluation**: first matching row, top to bottom

| # | Condition | Read | Change |
|---|---|---|---|
| 1 | the caller's account is not usable | no | no |
| 2 | the change is to an IdP group's name **or** members | — | no — only the IdP changes them (PID-I28) |
| 3 | the caller is an Access Admin | every Group | yes; but adding itself as a member, **or** linking a Universe to a Group it is a member of, only where that adds no Universe to its own Universes |
| 4 | the caller is a System Admin | every Group | linking and unlinking only |
| 5 | the caller is a Universe Admin | the Groups linked to one of the caller's Universes | adding and removing direct members of a quring group whose linked Universes are all among the caller's Universes, never itself |
| 6 | otherwise | the names of the Groups the caller is a member of | no |

- **Also**: a Group gives no built-in role, Custom Role or Permission — those stay on the account, given by an Access Admin or through the IdP mappings (PID-I3, PID-I17, PID-I21), and a Universe Admin's role holds in whichever of the person's Universes they stand in. A person never chooses a Group, nor a Universe outside their Groups. Deleting a quring group deletes its shared items (ACC-I25). A join condition is set only on a quring group. Every change is recorded as PID-I25 records and reaches the next token.
- **See**: AR-I1 · PID-I20 · PID-I25 · UNI-I1
- **Why**: membership is what opens a Universe's data, so it is given by whoever gives roles, while the System Admin who assembles Universes links them. A Universe Admin keeps the people of its own Universes as UNI-I1 row 3 lets it, and reaches no further. An Access Admin who could open a Universe to itself would work on the customer data it gives others access to — the split UNI-I1 row 2 keeps.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/group/Groups.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/GroupsController.java`
- **Tests**: none
<!-- /generated -->

#### PID-I28 · A Group's members come from its source, and an IdP group follows the IdP
- **When**: a Group's members are read — a token is minted, a turn starts, a screen lists them
- **Evaluation**: first matching row, top to bottom

| # | Condition | count as a member |
|---|---|---|
| 1 | the account is not usable | no |
| 2 | an IdP group **and** SCIM last put the account in it | yes |
| 3 | an IdP group **and** the account's last IdP sign-in carried it in the deployment's group claim | yes |
| 4 | a quring group **and** the account is a direct member | yes |
| 5 | a quring group with a join condition **and** the account's kept Request Attributes satisfy it | yes |
| 6 | otherwise | no |

- **Also**:
  - an IdP group is known by the value the IdP names it with — a SCIM group's `externalId`, else its `displayName`; a claim's element — so the same group pushed and claimed is one Group. A claimed value no Group has yet makes an IdP group of that name.
  - an IdP sign-in replaces the claim-given memberships of that account with exactly those its ID token carries; with no group claim set, sign-in gives no membership.
  - a join condition uses the grammar and judge of an Assignment Condition (UNI-I15), reads only kept Request Attributes, and is judged at each read, never stored as membership.
- **See**: PID-I3 · PID-I29 · PID-C5
- **Why**: the customer's directory stays the authority over who is in its groups, as over the roles it grants (PID-I3). A membership judged when read, not remembered, closes a Universe at the next token after someone leaves (PID-I25). A join condition keeps the hand a quvi-data Assignment Condition gave the operator, without moving anyone by a stored step.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/group/IdpClaims.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/IdpGroups.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/JoinCondition.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/Memberships.java`
- **Tests**: none
<!-- /generated -->

#### PID-I29 · A person's Request Attributes are kept from the IdP or an Access Admin, and every token carries them
- **Applies to**: kept Request Attributes
- **Evaluation**: first matching row, top to bottom

| # | Condition | keep | refuse a change | record |
|---|---|---|---|---|
| 1 | the name is a protocol claim of a token **or** one PID-C1 names | no — one from the IdP is dropped | yes | yes |
| 2 | the value is neither a string nor a list of strings | no — one from the IdP is dropped | yes | yes |
| 3 | given by SCIM **or** an IdP sign-in | yes — it replaces what that source gave the account; for one name the IdP's value stands over an Access Admin's | no | no |
| 4 | an Access Admin changes a name the IdP gives the account | no | yes | no |
| 5 | an Access Admin changes it | yes | no | yes |
| 6 | otherwise | no | yes | no |

- **Also**: which SCIM attributes and which ID-token claims become kept Request Attributes, and under what names, the deployment sets; nothing is kept unless named. Every token minted for the account carries each kept Request Attribute as a top-level claim of its name (PID-C1). The data surface reads the attributes of its own tokens as they were at consent (MSF-IA4) and every claim but the protocol claims of a trusted external issuer's token as a Request Attribute (MSF-IA10).
- **See**: AS-C3 · AS-C4 · MSF-IA4 · MSF-IA10
- **Why**: "a sales team sees its own region, a director sees all" is solved by Access Rules inside one Universe, reading values the customer's directory owns, not by a Universe per team. A name that collided with a claim the data surface reads as identity would let an attribute pose as identity.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/group/IdpClaims.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/IdpMappings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/KeptAttributes.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccessTokens.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimUsers.java`
- **Tests**: none
<!-- /generated -->

#### PID-I30 · A conversation stands in one Universe, chosen when it opens, and takes turns only while its person reaches it
- **When**: a conversation opens, and at each turn after
- **Evaluation**: first matching row, top to bottom

| # | Condition | stand in | continue | refuse |
|---|---|---|---|---|
| 1 | opening **and** the Universe named is not one of the opener's Universes | — | — | yes; the conversation does not open |
| 2 | opening **and** a Universe is named | it | — | no |
| 3 | opening | the opener's default Universe, or none | — | no |
| 4 | a turn **and** the conversation stands in no Universe | — | yes | no |
| 5 | a turn **and** the session's Universe is one of the turn's person's Universes | — | yes | no |
| 6 | otherwise | — | no | yes, before the turn exists; the person asks again in a new conversation |

- **Also**: a conversation a trigger opens has the trigger's owner as its opener. A token quring mints — the browser's, an outside client's — carries the default Universe (PID-C1). A call to an MCP server carries no Universe from quring (PID-I5); the Universe the data surface answers a turn in is `decide: the person's default Universe / the session's Universe, passed in a form the data surface reads`. A person sets their default to one of their Universes; any other is refused, and so is one being dissolved or gone (UNI-I12).
- **See**: CV-I14 · PID-I5
- **Why**: one conversation reads the data with one meaning. A person who reaches two Universes must not have one conversation mix them, and one who stopped reaching a Universe must not keep reading it through an old conversation — CV-I14's rule, with the Universe chosen among the person's rather than assigned to them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/MyAccount.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/PersonRunChecks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### PID-I31 · The Groups that apply to a turn narrow it, and only a holder of the Group restriction Permission sets what they narrow
- **Applies to**: restrictions
- **Rule**: a turn's restrictions are those of the groups that apply, composed: tools turned off — every one any of them turns off; models — only those every Group that names a list allows; tools that ask first — every one any of them names, a tool of quring's own as much as an attached server's, and of a tool that declares a preview only the call that runs (AGH-I40); a tool that cannot ask, as an orchestrator's own shell, is off instead (AGH-I30). A registered MCP Server (PID-I36) one or more Groups keep to their members is met only by a member of one of them, whatever Universe the conversation stands in: for anyone else a turn, a screen's read and a trigger's source go on as if it were not registered, with no consent asked for and no notice. A server no Group names is met by everyone. An App calls it all the same, as it calls a tool a Group turned off, unless a Group of the person who has it open turns `CLOSED_SERVERS_IN_APPS` off (PID-I43). A tool turned off is not offered to the turn and not run when called anyway, wherever it comes from (AGH-I27). A model the restrictions do not allow is not offered, and a conversation whose model is not allowed does not open, saying so. Only a holder of `quring.group-restriction.write` (PID-I16) changes a Group's restrictions, recorded as PID-I25 records; each change, and the deletion of a Group that narrowed something, makes a Limit Version (BND-I3).
- **Also**: a restriction of a kind this version does not know (DL-I23) closes the tool and the MCP Server it names for everyone, members included, and the Group's restrictions are not changed until the deploy is over. A Group may also turn a feature off for its members (PID-I43).
- **See**: AGH-I27 · AGH-I29 · AGH-I40 · PID-I30 · PID-I36 · PID-I43
- **Why**: a Group narrows what its members use and never widens what the deployment or the person's permissions allow — a restriction that could turn a tool on would be a way around those permissions. Composing every applying Group's restriction, not the loosest, keeps a narrowing from being escaped by joining another Group. A server is kept to a Group so that a few people try it first: everyone else would otherwise be told in every turn to connect it. It is no lock on the server, which still opens only to a person's own grant; a deployment that lets in people from outside turns `CLOSED_SERVERS_IN_APPS` off for them, because what an IdP mapping gives them comes back at every sign-in.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/GroupModelNarrowing.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/Memberships.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java`
- **Tests**: none
<!-- /generated -->

#### PID-I32 · SCIM changes people only with the deployment's SCIM token, and never an account that restores others
- **When**: a SCIM request arrives
- **Evaluation**: first matching row, top to bottom

| # | Condition | provision | refuse | record |
|---|---|---|---|---|
| 1 | no SCIM token is issued | no | yes — 404, the door does not exist | no |
| 2 | the bearer is not the current SCIM token | no | yes — 401 | yes |
| 3 | it creates an account whose id a tombstone holds | no | yes | yes |
| 4 | it stops **or** deletes an account holding System Admin **or** Access Admin, **or** deletes the last Access Admin | no | yes | yes |
| 5 | it names a quring group | no | yes | yes |
| 6 | otherwise | yes — a created account has no password and the `userName` as its id; `active: false` stops it by revocation and `active: true` restores it; deleting deletes it as PID-I22 does | no | yes |

- **Also**: an Access Admin issues, replaces and revokes the SCIM token; it is shown once and only its hash is kept (PID-I13). SCIM gives no built-in role and no Custom Role: those come from mappings at sign-in (PID-I3) or from an Access Admin. An account SCIM made signs in through the IdP and is bound as PID-I2 row 4 binds.
- **See**: PID-I2 · PID-I22 · PID-C5
- **Why**: SCIM writes people as an administrator would, so it is held to what an Access Admin may not do: no account that restores others is stopped from outside. Its key is the deployment's, replaceable without touching the IdP's sign-in.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/ProvisionedPeople.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/IdpAdminController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimGroups.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimTokens.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimUsers.java`
- **Tests**: none
<!-- /generated -->

#### PID-I33 · The first start over a quvi deployment's people makes one quring group per Universe, once
- **When**: quring starts on the database where quvi-data keeps its people and Universes
- **Evaluation**: first matching row, top to bottom, for each Universe

| # | Condition | make |
|---|---|---|
| 1 | a Group made for this Universe exists, whatever its name is now **or** whether it was deleted | no |
| 2 | otherwise | yes — a quring group named as the Universe, linked to it; its direct members the accounts assigned to it now, each with it as their default Universe; its join condition that Universe's Assignment Condition, when it has one |

- **Also**: roles stay on the account. The Universe-owned Orchestrator memories and skills become that Group's shared items (ACC-C17). A Universe assembled later gets no Group by itself.
- **See**: ACC-C17 · UNI-I15
- **Why**: right after the switch everyone reaches exactly the Universe they stood in, so nothing changes until an administrator changes a Group. Remembering which Universe a Group was made for, not its name, keeps a renamed or deleted Group from coming back.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/group/GroupFirstStart.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/QuviUniverses.java`
- **Tests**: none
<!-- /generated -->

#### PID-I34 · A quring token names no acting party; its client says who calls
- **Applies to**: every access token quring mints for a person
- **Rule**: no token quring mints carries `act`. The browser's token names quring's own client, and an outside client's token (PID-I12) names that client in `client_id`. quring's own work — a turn (a Conversation Trigger's turn included), a screen's read, an App's call — calls an attached MCP server (quvi-data) only with the person's server grant (PID-I5), whose client is quring; the one token it mints for a server is a registered outside server's, which carries no claim of quring's about the person (PID-I36, PID-C1).
- **See**: PID-C1 · PID-I5 · PID-I12 · PID-I36
- **Why**: in standard OAuth the token's client is who calls for the person; a second marker the server must trust apart from its own records would let quring, not the server, decide what an agent may reach.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccessTokens.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/OAuthServer.java`
- **Tests**: none
<!-- /generated -->

#### PID-I35 · Work a trigger runs in a person's name runs only while that person could still set it up
- **Applies to**: every turn a Conversation Trigger starts in its owner's name — the Document Indexer writing Documents' entries as their Document Query's Operator among them
- **Rule**: the turn runs as the trigger's owner and only while that account is usable, checked again at every fire (PTG-I3); its calls to the data surface go with the owner's server grant (PID-I5) and it answers with the owner's model (LLM-I24). The data surface decides what is that person's to read or write — for the Document Indexer, which Documents are theirs as their Operator (DOC-I11) — so quring keeps no list of Operators and lends no one else's authority (PTG-A3).
- **See**: PID-I4 · PID-I5 · LLM-I24 · PTG-I3
- **Why**: no work keeps running in the name of someone who could no longer set it up, and work set up by one person never runs with another's authority.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/Accounts.java`
- **Tests**: none
<!-- /generated -->

#### PID-I36 · A registered MCP Server is a name, an address, what its registration says of it and the scopes it declared, read, kept and removed by a holder
- **When**: a person registers an MCP Server on quring, reads an address before registering it, reads the registered ones, changes whether one asks before its writes, or removes one
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | register | edit | remove | record |
|---|---|---|---|---|---|---|
| 1 | registering, and PID-I18 refuses | yes | no | no | no | yes, as PID-I18 records |
| 2 | registering, and the name is not 1 to 32 lowercase letters, digits or `-` starting and ending with a letter or digit, **or** it is the first word of a Permission a component declares when quring starts (`quring`) | yes | no | no | no | no |
| 3 | registering, and a server is already registered under the name **or** at the address | yes | no | no | no | no |
| 4 | registering, and the server cannot be reached — by quring, nor, when the registration is asked in a conversation, through that conversation's PC (SHL-C17) — **or** its protected resource metadata (RFC 9728, read from its `/.well-known/oauth-protected-resource`, with the address's path after it first and without it second) cannot be read, **or** its `resource` is not the address | yes | no | no | no | no |
| 5 | registering, and the metadata's `authorization_servers` names quring, and a scope in `scopes_supported` is not a word of up to 100 printable ASCII characters without a space, **or** it names no Permission of its own (two scopes of the server make one name, or the name made of it is not a Permission's), **or** there are more than 64 | yes | no | no | no | no |
| 6 | registering, and the metadata's `authorization_servers` does not name quring | no | yes, as a server that is called with the person's own grant at its authorization server, with no scope | no | no | yes — the person, the name and that it was registered |
| 7 | registering | no | yes, as a server that trusts quring and is called with a token quring mints, with its scopes | no | no | yes — the person, the name and that it was registered |
| 8 | reading an address, reading, editing **or** removing, and the person does not hold `quring.mcp-server.register` (PID-I15) | yes | no | no | no | yes |
| 9 | editing **or** removing, and no server is registered under the name | yes | no | no | no | no |
| 10 | editing | no | no | yes, only whether the server asks before its writes | no | yes — the person, the name and that it was edited |
| 11 | removing | no | no | no | yes, with its scopes and its Tool Screens (TSC-I6) | yes — the person, the name and that it was removed |
| 12 | otherwise | no — the holder reads every registered MCP Server, or an address | no | no | no | no |

- **Also**:
  - a registration holds the name, the address, whether the server asks the person before each write it makes (as the registering person says — MCP has no place where a server says it of itself, and a registration that does not say so is one that does not), which kind of token it is called with, who registered it and when, the scopes, and — only for a server called with the person's own grant whose authorization server takes no client of quring's making — the client registered there in advance (its id, its secret sealed and never shown again, and the scope to ask for) — no token, no consent. Only the answer about asking is edited in place (row 10); it moves no tool name and no Permission. A new name, a new address or new scopes is removed and registered again, because the name heads the tool names and the scopes are its Permissions. The scopes are read once, at registration; a server that changes what it declares later is registered again.
  - the address may list several servers in priority order (ET-I6). PID-I18 and row 3 judge each of them, and the first is what the registration is known by: the address people consent to and a token is made out to, and the `resource` every listed server must name (row 4). A listed server that cannot be reached does not stop the registration while another answers; the reading passes with a warning that names it.
  - a registration also says whether the server is reached through a PC: yes when quring could not reach it and the conversation the registration was asked in read it through its PC, no otherwise. Nobody chooses it, and it is not edited: a server quring comes to reach later is removed and registered again. Such a server is called only for a conversation and only that way (SHL-C17); an App's call to it and a trigger that names it as its source server are answered as for a server that is not registered, and quring's own reading of its servers skips it. The list and the confirmation card say so.
  - a holder reads an address before registering it, and quring never sends anything to a forbidden address (PID-I18). The reading ends step by step — the address (it is allowed and no server is registered at it), the server answering, its protected resource metadata, its `resource` equal to the address, and its authorization server's metadata — each as passed, failed, passed with a warning, or not read because an earlier step failed. A failed step stops the later ones and says what did not happen and what to do about it. The authorization server step only warns, and never blocks a registration: the server names none, its metadata cannot be read or lacks an endpoint or PKCE `S256`, or it takes neither dynamic client registration nor client metadata documents. The address, reach, metadata and resource steps are what rows 1 to 4 refuse, so a reading that passes them is one a registration passes too. A reading a holder is allowed keeps nothing and records nothing.
  - the reading also proposes a name in the registered form: what the server calls itself in its answer to `initialize` (asked without a token; a server that wants one gives no name), else the `resource_name` of its metadata, else the first meaningful label of its host, made unlike every registered name and every Permission component. The person registering may change it; the proposal is never registered without their confirmation.
  - a holder may also have an agent register a server in a conversation: the agent reads the address as above and, when it passes, puts up a confirmation card holding the name, the address, the kind of token and the warnings; the server is registered only when the person approves the card, with rows 1 to 7 and the same record. The person's Permission is judged again at the call. A turn no person opened registers nothing.
  - every registered server is attached to every conversation and open to every App (AGH-I29, QAP-I2), except one reached through a PC, which only conversations meet, one not called with the calling person's own credential, which no App calls (QAP-I2), and one Groups keep to their members, which only their conversations meet (PID-I31); a server registered, edited or removed is in, changed or out from the next call, with no restart. There is no other list of servers.
  - the first registration of a new deployment is made by a person the first account gave the Permission to, with nothing set on the deployment first.
  - the line names no address.
  - a removed name answers an App's call as not found from the next call on, and an approval asked about it runs nothing (QAP-I4, QAP-C1); its scopes stop being Permissions at once, and a Custom Role that held one opens nothing (PID-I14).
  - a signed-in person can also ask for one more token of the same kind for a result file link (AR-C15): no scope, a minute of life, and for the one registered server that trusts quring and sits at `/mcp/data`; with none such (or a data server that asks for the person's own grant) there is none and the link screen says the server cannot be reached. A read-only screen-check session is refused it, as it is refused every write.
  - a scope is the server's own word: quring asks nothing of its form, the server cannot know the name the person registering will give, and the token carries the word as the server wrote it. quring names the Permission under the registered name — a scope already written `<the registered name>.<subject>.<action>` is that Permission, any other is `<the registered name>.scope.<the scope in lowercase letters, digits and '-'>`.
  - a scope is a Permission like every other, held only through a Custom Role, so an Access Admin gives it to a Custom Role (PID-I17) and nobody has it before that.
  - the token quring sends a registered server that trusts it at a call carries the scopes that server declared and the calling person holds at that moment (PID-I15), and nothing else of what quring knows of the person (PID-C1). Nothing is stored: a scope taken away is gone from the next call. Any other registered server is called with the person's own grant (PID-I5).
  - the conversation's settings tool (AGH-I35) offers the list, reading an address, registering, changing the answer about asking and removing, only to a person who holds `quring.mcp-server.register`. Registering asks for the address first and, once it is read, only confirms the name; for a server that does not trust quring it also takes a client registered in advance, its secret typed into the confirmation card, or read encrypted from the output of the person's own command as RD-I31 reads accounts: that text names the address and the client the secret is for, one that names another is refused, the card says on which server and by which command it was read, and the Audit Log line names the server and the call; the address the person is sent back to, which that client must allow, is told with it. Offering the area is not the boundary: rows 1 to 11 judge each call.
- **See**: PID-I18 · PID-A4 · QAP-I2 · QAP-C1
- **Why**: quring calls a registered server only with a token that is the calling person's own — one it mints for that call, or the grant the person gave (QAP-I2) — so a registration needs nobody's consent, and nothing secret but the secret of a client registered in advance, which an authorization server that admits no client quring makes for itself requires. The server says itself, as an MCP client reads it, that it is a protected resource at this address and, when it trusts quring, which scopes it asks for, so a server that would refuse every call is refused when it is registered, not at the first call; a Permission named under its server's name cannot be another component's, a scope stays the server's word because an MCP server declares scopes for any client and not for quring alone, and the one who gives the Permission is the Access Admin, as for any other (PID-I17). The name heads the tool names of a server that shares a tool name with another, and an App's manifest may name a server by it, so it is one per deployment and holds no `_`, which marks the end of the head. One address is one server, or a conversation would meet its tools twice. quring cannot know that a server asks before it writes, so the admin who registers it says so; unsaid, quring asks. A new address is a different server people have not yet been asked about, so it is a new registration; whether a server asks before it writes changes no one's consent and moves no name, so it is edited in place. A registration that asks only for an address, tells which step failed and what to do, and proposes the name asks of the admin only what quring cannot know.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpServerProbes.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpServersController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/QuringMcpServer.java` · `quvi-agent/src/main/resources/db/changelog/v1.0.0/040-create-mcp-server.xml`
- **Tests**: none
<!-- /generated -->

#### PID-I37 · A server grant is stored only for the person its consent link named, and only from the browser that opened it
- **When**: an authorization server sends a person back to quring after consent
- **If all**:
  - the consent link's ticket opened — signed, unexpired, and not opened before — to a person and a server
  - the authorization request it started is unused and unexpired
  - the return arrives in the browser that opened that consent link
- **Then**: seal the server grant and store it under the person the ticket named, replacing their earlier one for that server
- **Otherwise**: refuse, store nothing, and use up the authorization request. ⛔ Never read the person from the browser's sign-in session instead.
- **Also**: tying the return to the browser is not identity — the person comes only from the ticket. The ticket of a link given in a conversation also names that conversation, only to say which way the consent's requests go (SHL-C17); it opens nothing of the conversation. A consent link is made only for a person quring already knows to be calling; an empty identity makes none. A person may ask for a consent link to a server they are connected to, to connect as another account: their grant stays until the new consent is stored over it. They may drop their own grant, which quring then no longer holds; the tokens the server gave stay good there until that server ends them. Both, and whether each server they meet is connected and which account its access token names (its `sub`, shown and never judged by), are in the area of their own MCP credentials (AGH-I35). The conversation screen stands a card in the place of a consent link of its own deployment, and reads for it only the viewer's own connections: the server's name, whether a grant that can be used is held, and when they last consented. The ticket carries a value that matches the connection of its person and server in that person's own read and in nobody else's; it names no one and opens nothing. The card says connected only when that read says so, and gives no button when the read holds no match for the link. The browser that opened a consent link may open it again while the authorization request it started is unused and unexpired: it is sent on with that same request, so whichever window finishes first stores the grant. Any other browser is refused. Deleting an account deletes its server grants. Storing one, dropping one, and discarding one the server no longer honours are each one Audit Log line naming the server and never the account there or the token; one an administrator drops for a person (BND-C3) also names that person.
- **See**: PID-I5 · AGH-I35 · BND-I4
- **Why**: a fallback to the browser's sign-in makes whoever is signed in there — a shared account — the owner of someone else's consent, and a consent link left in a conversation with several people, or an authorization server's address handed on without following it, would bind another person's account at the server to the link's person.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/McpOAuthController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/McpOAuthService.java`
- **Tests**: none
<!-- /generated -->

#### PID-I38 · The customer IdP connection is a setting a System Admin changes, and the environment only gives its first value
- **When**: a quring starts with the environment naming an issuer and a client id
- **If all**:
  - no connection is saved
  - none was ever taken from the environment or removed
- **Then**: keep the environment's connection as the saved one, once, with its secret sealed
- **Otherwise**: leave the saved connection as it is; the environment is not read again
- **Also**:
  - only a System Admin reads, changes, tries or removes the connection; another person's try is refused and recorded.
  - a read says whether a secret is kept and never gives it. A change is recorded as that it was made and whether the secret was; the secret is in no record. The secret is typed into a card's own input (AGH-I35).
  - a saved connection stands from the next sign-in on every instance; with none saved the IdP button does not show.
- **See**: PID-I2 · PID-I41 · PID-I42 · AGH-I35
- **Why**: a customer's sign-in provider is the customer's to set, and an environment variable keeps the one who must choose it from choosing it; read at every start it would also undo a removal the System Admin made.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PID-I39 · A deployment with no Access Admin starts only with its first account set, and that account gives the rest
- **When**: quring starts
- **If all**:
  - no account holds Access Admin
  - the environment names an id no account has used, a deleted one included, and a password unless password login is off
- **Then**: create that account with System Admin and Access Admin, born to change its password at the first sign-in (with password login off it has no password and signs in through the IdP by that id)
- **Otherwise**: when an Access Admin exists, do nothing — the environment may be empty, and is never read over an account that stands. When none exists and the environment does not name the account, quring does not start, and says which setting is missing. When the id it names is already used, quring does not start either and says so; the account that has the id is not promoted.
- **Also**: the first account creates the other accounts, gives roles and Custom Roles and binds Permissions to them (PID-I17); no Permission is given by the product itself (PID-I16).
- **See**: PID-I16 · PID-I17
- **Why**: with no account nobody signs in and nobody can give a role, and a deployment that stands in that state can only be mended by the means this repository forbids. Refusing to start says it at the first start, where an empty setting would otherwise show only as a screen nobody can open. Only while no Access Admin exists, so the environment never becomes the standing authority of a password changed on the console.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/BootstrapAdmin.java`
- **Tests**: none
<!-- /generated -->

#### PID-I40 · A System Admin setting opens to a holder of its Permission, except those that decide who a person is or what a conversation reaches
- **Applies to**: reading and changing a deployment setting a System Admin holds, through its area of the conversation's settings tool (AGH-I35) and, for those Agent settings holds (QRG-I8), that screen
- **Rule**: each setting below opens to a System Admin and to a person who holds its Permission (PID-I15), and that Permission opens no other setting. The screen and the conversation's area pass the same door, so a tab is shown (QRG-I8) and an area offered to exactly the people it admits. A refused try is recorded under the Permission that would have opened it.

| # | Setting | Permission |
|---|---|---|
| 1 | the LLM settings: providers, models, the default models, the call policy and the loop tuning | `quring.llm.configure` |
| 2 | what the deployment searches the web with | `quring.web-search.configure` |
| 3 | each Universe's floors of the chat screen's spots | `quring.chat-surface.configure` |
| 4 | how long conversations are kept | `quring.conversation-retention.configure` |
| 5 | the Orchestrator's account pools | `quring.orchestrator-account.manage` |
| 6 | what Claude Code and Codex run with | `quring.orchestrator-adapter.configure` |
| 7 | how long messages between people are kept, and whether agents read rooms (MSG-I18) | `quring.room-settings.configure` |
| 8 | what agents may do with files on people's PCs (PCF-C5) | `quring.pc-files.configure` |

- **Also**:
  - the sign-in provider connection (PID-I38), the signing key, the sandbox profiles, the product's name and look (QRG-I7), how long the usage history is kept (AGH-I43) and how long a conversation's files are kept (CFL-I6) open to a System Admin only; no Permission opens them.
  - a setting added later declares which of the two it is; none opens to a Permission by default.
  - a System Admin passes these doors by its role, not by holding the Permission; the Permissions of PID-I16 stay closed to it.
  - a Permission opens its setting whole, never one provider, one Universe or one account of it.
  - an Access Admin gives these Permissions to others, never to itself (PID-I17 row 5).
- **See**: PID-I14 · PID-I15 · PID-I16 · PID-I17 · PID-I21 · AGH-I35
- **Why**: a customer wants the people it trusts with one setting — registering LLM providers and models — to change it without becoming System Admin, whose role opens every setting at once. The sign-in connection and the signing key decide who a person is, and a sandbox profile decides what a conversation's container may reach and run; whoever holds one can make themselves anyone, so they stay with the role that already is everyone. A new setting stays the System Admin's until someone decides to open it, because a release that opened it to an existing Custom Role would be a grant no Access Admin made.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/SystemAdminArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccountController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/SettingPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/SystemAdmins.java`
- **Tests**: none
<!-- /generated -->

#### PID-I41 · With allowed domains set, only a verified account of one of them signs in through the IdP
- **When**: a person comes back from the IdP to a deployment whose IdP connection (PID-I38) names allowed domains
- **Evaluation**: first matching row, top to bottom

| # | Condition | Sign in |
|---|---|---|
| 1 | the ID token carries no email, **or** does not say it is verified | refuse |
| 2 | the email is an allowed email (PID-I42) | as PID-I42 |
| 3 | the IdP is Google **and** the token's `hd` is not an allowed domain | refuse |
| 4 | the email's domain is not an allowed domain | refuse |
| 5 | otherwise | as PID-I2 |

- **Also**:
  - it is asked before any account is looked for, so a refused identity makes no account and binds nothing, and one bound before the domains were set no longer enters. The refusal has its own code, which the sign-in screen puts into words, and is recorded with the bound account, if any.
  - a domain is compared whole, letter case ignored: a subdomain counts only when it is listed. With no domain listed nothing is asked, and everyone the IdP admits signs in.
  - every door a person passes with an IdP identity — the browser, the desktop and phone apps, an outside client's consent — starts from this one sign-in. Passwords and SCIM are not asked.
  - naming or changing the domains ends nothing already given: open sessions, outside clients' grants and Conversation Triggers of an account now outside go on until an Access Admin stops the account (PID-I22, PID-I4). The card that sets the domains says how many such accounts there are.
  - domains that leave out the account of the person saving them, where an IdP identity is bound to it, are not saved; nor are domains without the verified email being required.
- **See**: PID-I2 · PID-I4 · PID-I22 · PID-I38 · PID-I42
- **Why**: an IdP that serves the public signs in anyone, and a restriction kept at the IdP's console can be changed there unseen, so the product holds the line itself. Google says membership of an organization is told by `hd` and not by the email's domain, since a personal account can carry a company address. Which accounts to stop is a person's decision: some outside may be there on purpose.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PID-I42 · An allowed email lets one person outside the allowed domains sign in, and taking it off the list signs them out
- **When**: a person whose verified email is on the IdP connection's (PID-I38) list of allowed emails comes back from the IdP
- **Evaluation**: first matching row, top to bottom

| # | Condition | Sign in |
|---|---|---|
| 1 | the identity is bound to an account whose id is another address | as though the email were not listed (PID-I41 rows 3–5) |
| 2 | the account is not usable (PID-I4) — its expiry has passed, among others | refuse |
| 3 | otherwise | as PID-I2, whatever the email's domain is and whether or not the IdP counts the person in an organization |

- **Also**:
  - an address is compared whole, letter case ignored; there is no wildcard. The list is an exception to the allowed domains and is not saved without one, since with none everyone the IdP admits signs in.
  - an address taken off the list has the open sign-ins of its account ended and the outside clients it approved disconnected, in the same act as the save; a token already minted for an outside client lasts its own minutes, and the browser's ends with its session (PID-I9). Its Conversation Triggers go on until an Access Admin stops the account (PID-I22). The card names the accounts before the press. Removing the whole connection ends no sign-in.
  - nobody takes off the address their own IdP identity is bound by.
  - the list says who may come in and nothing more: until when is the account's expiry (PID-I22), and what they reach is their roles and Groups. An address with no account gets one at its first sign-in (PID-I2), with no expiry; the setting tells the one who lists it to make the account first.
- **See**: PID-I2 · PID-I4 · PID-I22 · PID-I38 · PID-I41
- **Why**: a partner's few people need a door that does not open for their whole company, nor give them an address of the deployer's, which would open every other place that trusts that domain. Row 1 keeps the list and the accounts one to one: an account entered by an address that is not its own could not be found when that address is taken off.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PID-I43 · A Group may turn features off for its members, and what is off is refused wherever it is reached
- **Applies to**: the restrictions of a Group (PID-I31) that turn a feature off
- **Rule**: every feature is on until a holder of `quring.group-restriction.write` turns it off for a Group, on the same card and with the same record and Limit Version as the Group's other restrictions. A feature is off for a person when any Group they are a member of turns it off, whatever Universe a conversation stands in, and from the next request on; a room's stream that is still open ends before it sends anything more. The server refuses it, so the screens, the agent's tools and a call made by hand are closed alike; the screens also leave out its entries, and its tools are not offered to a turn.

| Feature | What a member does not have | What others see |
|---|---|---|
| `MESSAGES` | finding people; every room — 1:1, group chat and Notice Room — with its words, files and what is to check; tagging a person; adding a person to a conversation | the person is not found, tagged, invited or added to a conversation, and is not waited for as a reader |
| `MARKET` | the market, and the apps and Skills they picked there | nothing changes |
| `ANNOUNCEMENTS` | the live Announcement and the update history | nothing changes |
| `PERSONAL_MCP_SERVERS` | registering MCP Servers for themselves, and the ones they registered in their turns (MSV-I20). They can still list and remove them | nothing changes |
| `ORGANIZATION_CONTEXT` | the organization's memories and skills: in the turns they open, in the lists of the screens and the tools, and read by name. The items of their Groups and their own are untouched | nothing changes: what loads into anyone else's turn is the same text |
| `CLOSED_SERVERS_IN_APPS` | an app's call to an MCP Server PID-I31 keeps from them: it is answered as a call to a server that is not registered, and the server is sent nothing, whatever role or grant they hold | nothing changes: their apps call what they called |

- **Also**:
  - nothing is deleted. A person's place in their rooms, their words and their picks are kept, and are theirs again once no Group of theirs turns the feature off. A Notice Room lists the person again when its people are next matched to its Group (MSG-I20).
  - what a person manages by a Permission is not a feature: a holder of `quring.announcement.write` still writes Announcements, and whoever writes or approves shared items still reads the organization's, though they do not load into that person's turns.
  - an older version that does not know this kind, running beside this one during a deploy, treats it as PID-I31 treats any unknown kind; a feature's name is never that of a tool or an MCP Server, so nothing else closes.
- **See**: PID-I31 · PID-I16 · MSG-I1 · MSG-I24 · MKT-I2 · ANN-C1 · ACC-I25 · ACC-C16
- **Why**: a deployment lets in people who are not of its organization, or whose work needs only an app, and each decides for itself what they do not meet. A Group already says who is narrowed and who may narrow them, so this is one more thing it narrows rather than another kind of account. Hiding an entry alone would leave the names of everyone in the deployment one request away.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/announcement/AnnouncementController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/GroupFeature.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/Memberships.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/PersonDirectory.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketAccess.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### PID-C1 · What a quring access token carries
- **Applies to**: every access token quring mints
- **Rule**: a JWT with header `typ: at+jwt` and the `kid` of the key that signed it, carrying `iss` (quring's public address), `sub` (the account's id), `aud`, `iat`, `exp`, `jti`, `client_id`, `name`, and the three claims `quvi_roles` (built-in role codes), `quvi_custom_roles` (Custom Role ids) and `quvi_universe_id` (the default Universe, or null when there is none — always present) (PID-I30), and each kept Request Attribute as a top-level claim of its name — a string, or a list of strings (PID-I29). It carries no `act` (PID-I34). Nothing in it is read from what a client sent. A token the browser takes for a UI check session (PID-I26) carries one more claim, `quvi_ui_probe` (`READ_ONLY` or `FULL`), which only quring's own gate reads. A token the browser takes for its login session carries that session's id as `sid`, by which quring refuses it once the session has ended (PID-I9); an outside client's token carries none. A token for a registered outside MCP Server (PID-I36) is not this one: it carries `iss`, `sub`, `aud`, `iat`, `exp`, `jti`, `client_id`, `name` and `scope` — the scopes that server declared and the person holds at that call — and none of the claims above (no role, Custom Role, Universe or Request Attribute).
- **Why**: a token says who is calling and what they held when it was signed. A server that keeps its own people, as quvi-data does, reads them at each call instead and trusts no such claim (MSF-IA10).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AccessTokens.java`
- **Tests**: none
<!-- /generated -->

#### PID-C2 · The browser signs in with a cookie and calls with a token
- **Applies to**: the console screen
- **Rule**: sign-in ends in an HttpOnly, SameSite=Lax session cookie scoped to quring's API. The screen trades it for a short access token, held only in the page's memory and sent as `Authorization: Bearer` on every API call but the sign-in steps and the person's own account (PID-I19), which go with the cookie alone; a call answered 401 is retried once with a fresh token, and with none the person goes to sign in and comes back to the screen they were on.
- **See**: DEP-D20
- **Why**: a script on the page cannot read the session, and an access token that leaks is good for minutes.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AuthCookies.java` · `quvi-web/frontend/src/auth/token.ts`
- **Tests**: none
<!-- /generated -->

#### PID-C4 · The screen keeps its own idle clock, and only the person's input moves it
- **Applies to**: the console screen while a person is signed in
- **Rule**: the screen counts only the person's own input as use, never its automatic requests or token renewals. While there is input it extends the login session at most once a minute, and the answer is the idle limit its clock counts down from. When its clock runs out the screen ends the login session itself: the end is recorded as logout with Target `timeout`, the same as an end the server finds (AR-I27), and the browser's session cookie is cleared; ending a session that is already gone is not an error. An extension sent from a login session a newer sign-in of the same account pushed out (PID-I9) is refused saying so, and the screen tells the person they signed in elsewhere; any other ended session is refused as not signed in.
- **See**: AR-I27 · AR-I28 · PID-I9
- **Why**: automatic requests and token renewals reach the server too, so by the server's clock alone a screen left open would never go idle. A person pushed out must learn that another sign-in took their place, not only that they were signed out — that is how a shared or stolen password shows.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/issuer/AuthController.java`
- **Tests**: none
<!-- /generated -->

#### PID-C5 · The SCIM door speaks SCIM 2.0 for Users and Groups
- **Applies to**: `/scim/v2/Users`, `/scim/v2/Groups`, and the discovery resources `/scim/v2/ServiceProviderConfig`, `/scim/v2/ResourceTypes` and `/scim/v2/Schemas`
- **Rule**: the core schemas and protocol of RFC 7643 and RFC 7644, as far as the IdPs' own SCIM validators test them: create, read by id, list with `filter` of `eq` on `userName`, `externalId` or `displayName` and with `startIndex`/`count` paging, replace, patch (`add`, `replace`, `remove`, members included) and delete, for both resources. A User's `id` and `userName` are the account's id, `displayName` and `name` its name, `active` whether it is revoked; the enterprise extension and any attribute the deployment maps become kept Request Attributes (PID-I29). A Group's `id` is quring's, `displayName` its name, `members[].value` account ids. A password sent is ignored and none is ever returned. A failure is a SCIM error with its `status` and, where one fits, its `scimType` (`uniqueness`, `invalidValue`, `invalidFilter`, `mutability`).
- **See**: PID-A3 · PID-I28 · PID-I32
- **Why**: Okta and Entra provision only through SCIM 2.0 as they test it, so speaking the standard is what lets a customer's directory push people without code for each IdP.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimFilter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimGroups.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimJson.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimPatch.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimPath.java` · `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimUsers.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### PID-A1 · quring signs in quvi-data's people, from quvi-data's own tables
- **Applies to**: the account (with its password and default Universe), its built-in roles, the built-in roles' IdP mappings, Custom Roles, their holders, Signup Codes, the second factor and recovery codes, login sessions and a person's display settings; and, read only, the key quvi-data hashes recovery codes with; and, read once at the first start (PID-I33), the Universes' ids, names and Assignment Conditions, and the earlier conversations (PID-A5), and the earlier settings (LLM-I27: the Universe settings' model, dictation, web search, chat screen word and chat surface floor columns the deployment row's key file place, context window and call policy, the active main versions' settings, the people's own model, the models a Universe let people choose, and the enabled HTTP MCP Server registrations without their secrets); and, read once for each at quring's start, quvi-data's Conversation Triggers with their last-run state (PTG-I12); and, read only at every login session opening (PID-I9), the deployment row's idle time and concurrent login limit; and, read only whenever a Universe is written onto an account, whether that Universe is being dissolved (UNI-I12)
- **Rule**: quring runs on the database of the quvi-data it is deployed beside and reads and writes these in quvi-data's tables, never in a copy. The accounts, roles, IdP mappings, Custom Roles, holders and Signup Codes among them only quring changes (AR-I30), and quvi-data reads the change next. Every time in a row the two share is written on quvi-data's wall clock. A new row takes its id the way quvi-data gives one. quvi-data's schema creates and changes these tables and quring's schema never does; on a database where they do not exist quring does not start. Whether the IdP gave a Custom Role to its holder (PID-I3) is marked in quring's own table, against that one holding; a holding without the mark — quvi-data's included — is a direct one. The second factor, recovery codes and login sessions are quvi-data's rows in quvi-data's form: the same TOTP, statuses and last accepted step, recovery codes hashed with quvi-data's key — old keys included when checking, and never made by quring — and the same session times and endings, so a person enrolled through either screen signs in through both and a session either opens counts on both (PID-I9). Display settings quvi-data keeps on the account (language, dark mode, the default effort) are written there in quvi-data's values; the others go into quvi-data's display settings under quvi-data's key names, and quring's own ones (time display, clock, time zone, the default model) sit beside them in the same form. Everything else that is a person's — bound identities, grants, code uses, Group memberships and kept Request Attributes — quring groups a Signup Code carries, and the Permissions, IdP mappings and revisions of a Custom Role stay in quring's own tables; quvi-data keeps no binding of an IdP's issuer and subject to an account. The list of Universes quring reads only at its first start over quvi-data's people, to make one quring group per Universe. Of that same Universe settings table it reads one more thing, only: the deployment row's two login terms (PID-I9). And whenever it writes a Universe onto an account (PID-I8, PID-I30) it reads that one Universe's dissolution state, under the lock the dissolution mark takes (UNI-C12). It never writes them and reads no other of quvi-data's tables, bar the reads of PID-A5 and LLM-I27 and of the Conversation Triggers (PTG-I12), which it never writes, and the report migration of PID-A6.
- **See**: ACC-A8 · PID-A5 · PID-A6 · PTG-I12 · LLM-I27
- **Why**: existing deployments already have their people, and quring arrives where quvi-data runs; keeping one set of accounts means nobody is moved, rehearsed or rolled back, and the Custom Role ids a token carries are the ones the data surface's rules name. Sign-in state is shared for the same reason: a second factor enrolled on one screen must hold on the other, and a limit on concurrent sign-ins counted apart lets one account hold it twice. Tokens stay apart: each side issues its own.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/QuringCustomRoleMember.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/QuringUser.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/QuviUniverse.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/SecondFactors.java` · `quvi-agent/src/main/java/com/daquv/quviagent/atrest/QuviRecoveryCodeKeys.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/QuviUniverses.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/UserSettingService.java` · `quvi-agent/src/main/resources/db/changelog/v1.0.0/001-require-quvi-tables.xml` · `quvi-agent/src/main/resources/db/changelog/v1.0.0/026-create-custom-role-idp-hold.xml` · `quvi-agent/src/main/resources/db/changelog/v1.0.0/036-create-signup-code-group.xml`
- **Tests**: none
<!-- /generated -->

#### PID-A2 · Sign-in failures are counted per instance
- **Applies to**: the pause of PID-I6 and PID-I7
- **Rule**: each instance counts in its own memory; several instances allow up to the limit each, and a restart clears the count.
- **Why**: the same accepted shadow as AR-I4b; a shared count would put a write on every failed attempt.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginAttemptGuard.java`
- **Tests**: none
<!-- /generated -->

#### PID-A3 · The SCIM door takes PUT, PATCH and DELETE
- **Applies to**: the SCIM door (PID-C5)
- **Rule**: replace is PUT, patch is PATCH and delete is DELETE, as RFC 7644 defines them, though every other seam takes only GET and POST (SS-I4). A deployment whose edge passes only GET and POST has no SCIM; its people and groups still come from the IdP at sign-in (PID-I3, PID-I28 row 3, PID-I29).
- **Why**: the IdP's SCIM client is not the product's and is written to the standard; a door that answered only GET and POST would be a door no IdP can use.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/scim/ScimController.java` · `quvi-agent/src/test/java/com/daquv/quviagent/HttpMethodPolicyTest.java`
- **Tests**: none
<!-- /generated -->

#### PID-A4 · quring's MCP Servers are the deployment's, while a conversation's are only their person's
- **Applies to**: the MCP Servers registered on quring (PID-I36), beside those a person registers for themselves (MSV-I17)
- **Rule**: a server registered on quring is one for the whole deployment, registered and removed by a holder of `quring.mcp-server.register`; every conversation of the deployment attaches to it (AGH-I29) and any App may call it, unless it is called with a credential that is not the calling person's own (QAP-I2). A server a person registers for themselves is met only in their turns in their own conversations (MSV-I6). The two are separate lists; neither is offered where the other is.
- **See**: PID-I36 · MSV-I6 · QAP-I2
- **Why**: a conversation's server is personal because what a call may do there is a credential kept for that person — a key or a consent. A server registered on quring keeps no credential: each call carries the token quring mints for the person who makes it (QAP-I2), so what it may do is still that person's own, and all that is shared is a name and an address that PID-I18 does not forbid.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppToolConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpServers.java`
- **Tests**: none
<!-- /generated -->

#### PID-A5 · The earlier conversations of quvi-data are read once from its own tables and copied
- **Applies to**: the conversations quvi-data kept for a person in their list, with their turns, the bubbles the screen showed, the result tables' coordinates and the attachments' names — not those a Conversation Trigger, an MCP client or an evaluation opened, and not the files of the attachments or the rows of the result tables
- **Rule**:
  - the first start over a deployment that has them copies each conversation once into quring's own Session, Workflow, Node and long-text tables, reading quvi-data's conversation tables and writing none of them. A conversation keeps its id, owner, Universe, start time and deletion (a deleted one stays hidden); each turn keeps its id, its time and the words that opened and answered it, with the people's added words and the retraction a question edit made; an answer keeps its text, its data cards and its result tables as coordinates — quvi-data's workflow id and the item's index, which are read again as the person who opens them (never copied rows) — and a question keeps its attachments' names and sizes
  - it runs in the background and the newest conversation first; a conversation already there is left as it is, so running again changes nothing and never overwrites what was continued on quring. It marks the deployment only when every conversation is in or was there, so a failure is tried again at the next start; with the mark set it never runs again, and a conversation quvi-data keeps after it is not carried
  - a follow-up on a copied conversation reaches the model with each finished turn's question and answer text, the turns a question edit took back left out. The tool records quvi-data kept with each turn are not copied: they are sealed there, and a tool call carried without its result would be read as lost
  - the attachments' files are left where they are: quring's session workspace is its own, so a follow-up on a copied conversation finds a question's attachment as a chip and no file behind it — the state of any conversation past the workspace's retention (DEP-D21)
  - times are quvi-data's wall clock in the zone it ran in (Asia/Seoul unless the deployment sets another) and are stored as UTC; a conversation's list place is its last movement, as for every quring conversation
  - the reading is the one place besides PID-A1's that names a quvi-data table, and only reads
- **See**: PID-A1 · CV-I10 · CVL-I1
- **Why**: quring arrives where quvi-data runs, on its database, and the people who used the earlier screen must find what they asked and were answered still there, in the same list, openable and carried on, with the originals left in place so the switch can be undone. Reading the tables once is cheap and needs no new door on quvi-data; the rows themselves stay in quvi-data, where each viewer's Access Rules and Masking apply when a table is opened.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/ConversationFirstStart.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/ConversationImport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuviConversations.java`
- **Tests**: none
<!-- /generated -->

#### PID-A6 · The report migration reads quvi-data's report tables and writes Data Endpoint rows, only while the operator runs it
- **Applies to**: the reports, the Saved SQL they run, which DB Sources their Universe has, their sharing, auto refresh and saved definitions, the dashboard setting and the folders of the owner's reports, whether the owner's snapshot of a report holds rows for a dataset, and the Data Endpoint rows of the owners
- **Rule**:
  - when the operator starts quring with the report migration set to a dry run or a run (QAP-C12), quring reads those tables and, on a run, writes for each dataset the Data Endpoint rows quvi-data writes for one made from a Saved SQL: a Saved SQL row marked as a Data Endpoint with the statement, parameter declarations and DB Source of the dataset's Saved SQL (the only DB Source of its Universe where the Saved SQL names none), the question, and, when the report was shared, the same sharing. For a dataset whose report stored rows it also writes, in that Data Endpoint's kept result (MSF-IR1), a mark naming the report and the dataset — not the rows. Of the stored rows it reads only whether there are some, how many and their column names: never a row, and never a viewer's or a value's slot. It writes no other quvi-data table, changes no report and runs no SQL
  - a row is written as quvi-data writes it — in its form, with the id its sequence gives and its wall clock — so quvi-data lists, calls, shares and deletes it as any other; a person never holds more than the number of Data Endpoints quvi-data allows, and a dataset beyond it fails its report
  - with the setting off, quring reads none of these tables
  - the reading and the writing are the only places that name these tables, and the reading only reads
- **See**: PID-A1 · PID-A5 · QAP-C11 · QAP-C12
- **Why**: the owner of a report may never sign in to quring, and without their consent quring cannot ask the data surface for their report, so moving every report means reading the tables it sits in; making a Data Endpoint through the data surface runs its SQL, which a move has no reason to do (ADR ptf232). The rows themselves are not copied: the kept result is judged against the sentence's current form and shown only after Masking, both of which are quvi-data's, so the mark leaves the reading of the rows to quvi-data's own first read (QAP-C11).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/QuviDataEndpoints.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/QuviReports.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/QuviSavedSqlRow.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- Users Version (AR-I14) for quring's people: a change is an audit line (PID-I25), and only a Custom Role keeps revisions (PID-I17).
- Checking that a Universe linked to a Group exists: the data surface owns the list of Universes, and a Universe it does not know opens nothing there.
- Releasing a deleted id (AR-I16), importing and exporting a roster sheet, and opening an account to link entry (AR-I15). quvi-data had these and no longer does (ADR q7v2wd); an IdP that pushes people does the roster's work (PID-I32).
- Deleting a Custom Role: an Approval Rule on the data surface may name it.
- What the data surface does with the claims (it trusting them, and keeping no people) — its own work.
- The skills and memories shared with the whole deployment are `agent_custom_context.md`'s (ACC-I25).
- The MCP Servers quvi-data's own agent connects to (`mcp_client.md`), and those a person registers for their conversations (`mcp_server.md`).
- Permissions declared by an App the product ships: none declares one yet.
- What the data surface does with the Universe a token names, and with the Request Attributes it carries — its own work (MSF-IA4, AS-C4).
- The front proxy's resource and its introspection (MSF-IA8, MSF-IA9), and the deployment-key gate (MSF-IA5).
- A Permission over one item of a setting (one provider, one Universe, one account): a Permission opens a setting whole (PID-I40).
- Giving built-in roles, Custom Roles or Permissions through a Group: Groups carry Universe links, restrictions, shared skills and memories and the people they gather, never permissions (PID-I27).
- Reading people and groups from LDAP or Active Directory: a directory reaches quring through SCIM or the ID token's claims (PID-I28, PID-I29).
- What a framework writes at TRACE.

## Appendix

### Open questions

- PID-I30: which Universe the data surface answers a turn in, now that quring's call carries none — `decide: the person's default Universe / the session's Universe, passed in a form the data surface reads`.
