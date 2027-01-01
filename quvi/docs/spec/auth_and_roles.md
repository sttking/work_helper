# Auth & Roles — Business Intent

> ID prefix: AR
> Related: `sl_version.md` §4 (the asker/operator client pattern, Semantic Layer only, generalized here),
>   `tui.md` §4 (per-channel auth contract, the mirror of AR-I3), `mcp_server_forward.md` §4 (the MCP channel,
>   which takes only the access token; ADR 0062 retired the socket TUI), `secret_at_rest.md` (how secrets are
>   *stored*: DB-resident encryption, host-file permissions; ADR 0024), UNI-I11 (the default Universe, where
>   non-persistent actors stand; ADR 0109).

## 1. Purpose / Why

quvi-data hosts the data surface, operator administration and system integrations (web_quvi's chat part and
others) in one service. People log in on the web UI with a password or through the customer's IdP, or enter
from an MCP client with an access token; systems call quvi-data REST with an API Key and the
`X-Quvi-User-Id` header. So that auth and permissions stay consistent across all these channels, this spec
fixes each role's permission boundary as the single ground truth; separates the two trust boundaries of
authentication, API Key integrity in the *supplier's (Daquv's)* boundary (signature and status) and human
identity in the *customer's* boundary (password); and fixes the contract of system-to-system delegated auth.

Accounts, their roles, Custom Roles, IdP role mappings and Signup Codes live in quvi-data's tables and are
written by quring alone (AR-I30). A rule below about creating or changing one of them says what the product
allows; quring carries it out. What quvi-data does is read them, at every door.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| ACTIVE | An API Key that lookups find; valid unless its signed exp has passed. |
| REVOKED | An API Key a System Admin revoked. Lookups do not find it; never reactivated. |
| forced change | The account's password was set by someone other than the person; AR-I11 confines it until the person changes it. |
| blocked id | A deleted account's login id. No path creates or stands an account on it (AR-I16). |
| deleted account | An account an Access Admin deleted. Only its login id and deletion time remain; it gets in through no door, is in no list or count of accounts, and is never restored (AR-I16). |
| link-open | An Access Admin opened the link door for this account (AR-I15). |
| UI check Off | The account's UI check mode by default: the UI check entry refuses it (AR-I26). |
| UI check Read only | The UI check entry signs the account in as a session that can look and never write; any account qualifies, administrators included (AR-I26). |
| UI check Full | The UI check entry signs the account in with its own roles, writing included; never for an account holding System Admin or Access Admin (AR-I26). |
| expired / revoked / used up | A Signup Code that no longer admits anyone. |
| expired account | An account whose expiry time has passed. It gets in through no door until an Access Admin moves or clears the expiry (AR-I24). |
| revoked account | An account an Access Admin stopped without deleting it. It gets in through no door until restored; its roles, Universe and data stay (AR-I24). |
| password login off | The deployment closed every door where a person presents a password; people log in through the IdP (AR-I29). |

### Actions

| Action | Meaning |
|---|---|
| authenticate | Accept a caller as an identity for a request or session. |
| refuse | Answer with an explicit error and do nothing; never a silent no-op. |
| allow | Let the request or call proceed. |
| register | Put an already-signed API Key into the key store. Registration is not creation (AR-I2). |
| revoke | Set an API Key to REVOKED, end a Signup Code before it expires, or stop an account without deleting it (AR-I24). |
| restore | Take an account out of revoked. Only accounts are restored; a revoked API Key or Signup Code stays revoked. |
| grant | Give a person a role. |
| withdraw | Take a role from a person. |
| assign | Make a Universe the one a user stands in. Assigning oneself is switching. |
| issue | Create a Signup Code. |
| create | Create an account. |
| update | Change an existing account's name, issue reason or Universe. Its roles change only by grant and withdraw, its expiry and revocation only by their own operations (AR-I24). |
| delete | End an account for good: it becomes a deleted account. Stopping one reversibly is revoke (AR-A8). |
| demote | Lower a UI check mode, or the session it opened, from Full to Read only. Never the other way. |
| end | Close a login session; its browser must log in again. |
| mark | Put an account in forced change. |
| clear | Take an account out of forced change. |
| confine | Keep an account in forced change inside the password change (AR-I11). |
| record | Write one Audit Log line. |
| apply | Judge a tool call by a given Tool Policy. |
| warn | Write a warning log line without refusing. |

### Other terms

- **issue reason**: a line an operator writes on an account (or on a Signup Code, which copies it to the accounts
  it admits) saying who the account is for and why. A record for people; no decision reads it.

- **role**: attached to a person (AR-I1 lists them): System Admin, Access Admin, Universe Admin, Auditor (the
  **administrative roles**, held in any combination with no order), and one **Semantic Layer level** — Semantic
  Layer Editor, Approver or Maintainer, a ladder in that order. A person with no role asks questions and sees and
  edits their own things. Roles are the only permission attribute an account has: every path that creates an
  account or stands a person names roles one by one, and an account with no role rows has no role.
- **held roles**: the roles granted to a person, as shown and exported. **Expanded roles** are the held roles plus
  every Semantic Layer level below the highest held one; every permission decision reads the expanded roles.
- **curators**: System Admin, Universe Admin and any Semantic Layer level — the people who change a Universe's
  operating state (run tests, judge Suggestions, handle Issues, edit Column Labels). **Curation readers** are the
  curators plus Auditor.
- **floor**: the least a surface admits, named by roles. Two floors recur and have short names: the **everyone
  floor** (every signed-in person, with roles or none) and the **operator floor** (Universe Admin or System
  Admin). Any other floor is a role list. The Chat UI floor picks one of five nested levels: nobody, System
  Admin, the operator floor, anyone with a role, the everyone floor (CW-I13).
- **Universe**: one of the two permission axes (AR-I1): the boundary of the data a user sees, exactly one per
  user (user → setting → Universe), and a Universe Admin's isolation key.
- **Universe gate**: separate from the floor, the check that the caller stands in the target's Universe
  (AR-I17). Every surface that touches customer data carries it on top of its floor.
- **Signup Code**: a secret string an operator issues and hands out for signing up. It carries the role set
  (possibly empty) and the Universe of whoever signs up with it.
- **identity provider**: the single source of password checks and user metadata (roles) among quvi-data's doors. One
  password check serves the web UI (`/auth/login` → session); MCP asks no password (AR-C14).
  ⚠️ `IdP` is not its abbreviation: `IdP` is the customer's external provider (source of claims, SAML
  assertions, directory attributes).
- **API Key**: the key string for authentication, **one kind only**, never classified by use. On REST a
  calling system holds it and names the acting user in `X-Quvi-User-Id` on every call. MCP does not take it: the
  access token alone identifies the person there (AR-C14). **No user is bound to a key**, not even in storage: its identity is its **name**
  (free text: which system or channel it was issued to) and its **issue time**.
- **V2 key format**: self-contained `{uuid}.{exp}.{installationId}.{sig}`. The signed payload
  `v2:{uuid}:{exp}:{installationId}` includes exp, so editing storage cannot change expiry (AR-I4). The
  `installationId` segment stays for format and signature compatibility but **is never checked** (new keys
  leave it empty). Installation binding cannot be enforced: the on-prem customer controls both sides of the
  comparison (the plaintext value in the key and the runtime config). Limiting a key to its customer is a
  contract term, not a technical control; the signature stops *tampering* with a validly signed key, not
  *transplanting* it to another environment.
- **V3 key format**: self-contained `{uuid}.{exp}.v3.{alg}.{sig}`, signed with ML-DSA-65 (`alg` = `mldsa65`,
  the only value). The signed payload `v3:{alg}:{uuid}:{exp}` includes the algorithm, so a signature cannot be
  read under another algorithm, and exp, as in V2. **exp is never 0**: a V3 key always expires. New keys are
  issued in V3; V2 is issued only to a deployment whose quvi-data cannot verify V3. Verifying V3 needs ML-DSA in the
  Java runtime, which Java 17 has from 17.0.21.
- **Ed25519 acceptance**: a deployment setting deciding whether V2 keys are accepted; on by default. A deployment
  turns it off once every key it holds is re-issued in V3.
- **password login**: the password check quvi-data performs as identity provider. On the web UI, `/auth/login` →
  session cookie (the channel itself is the web domain's trust zone). A deployment can turn it off
  (AR-I29).
- **login session**: what one successful web UI login opens in one browser, until it ends. Tabs and windows of one
  browser share it.
- **REST channel**: HTTP(S) entry, with a session strategy (web) and an API Key strategy.
- **MCP channel**: the *direct* client channel (no upstream authenticator) into the forward MCP server
  (`/mcp/data` and its alias `/mcp`, one surface). The only identity is the OAuth access token a person
  consented to (AR-C14); neither an API Key nor a password is asked. The operator console (browser) is the web
  session axis, not this channel (TUI-I2).
- **delegated auth**: REST entry with an API Key and `X-Quvi-User-Id` (AR-C18).

## 3. Invariants

#### AR-I1 · Permission has two axes, role and Universe; each surface is split by exactly one
- **Applies to**: every surface's permission decision
- **Rule**: **Role axis**: a person holds any administrative roles and at most one Semantic Layer level; a level
  does everything the levels below it do (AR-I25). Each role may:

| Role | May |
|---|---|
| System Admin | API Key operation; the Universe operations spanning all Universes (assembly, dissolution and its summary, renaming, the list of all Universes, moving oneself to another Universe); DB Source; deployment settings; reading the log ring (Slow Log screen, `GetLog`), which holds every Universe's lines at once; reading every Universe's turns in the Trace (TR-I16, TR-I22). Also what a Universe Admin does inside a Universe. |
| Access Admin | On quring: User CRUD (create, update, delete, password reset); granting and withdrawing roles; making, changing and deleting Custom Roles and giving them (AP-I2); IdP role mapping; looking up and assigning Users across Universes, including writing Assignment Conditions (UNI-I15); issuing role-carrying Signup Codes. **Nothing else**: who gives a role is kept apart from who works with it. |
| Universe Admin | operation inside its own Universe: Agent, Document Query, label, test and report curation (which the Semantic Layer levels share, MSF-I15); Column Label; reading Code Mapping (its definition and hand values are Semantic Layer, so editing them is the Editor's Branch edit, CM-C7, and running a collection or its preview by hand is the Maintainer's, CM-A12); looking up its Universe's Users; **assigning to its own Universe and issuing role-less Signup Codes** (AR-I5, AR-I10); the Semantic Layer approval policy and Semantic Table Owner designation. |
| Semantic Layer Editor | edits the Semantic Layer on a Branch and opens Pull Requests (`sl_version.md`). Every path that writes definitions (screen, MCP, agent tool, import) requires it, even for a Universe Admin. Writing an Eval Case is a Branch edit and requires it too (TI-I14). |
| Semantic Layer Approver | what an Editor does, plus approving and merging others' Pull Requests and reverting main (SV-I13). Its own Pull Requests are taken in by another Approver or Maintainer. |
| Semantic Layer Maintainer | what an Approver does, plus taking its own Pull Request into main without approval and closing others' Pull Requests without merging them (`sl_version.md`, PR decline); running a Code Mapping collection or its preview by hand, which reach what active main reads or the customer DB without a Pull Request (CM-A12, CM-C3). Whether a second person reviews is decided by giving this role or Approver, not by a Universe setting (ADR k3mw7q). |
| Auditor | reads Semantic Layer history, diffs, approval records and the Audit Log, and everything curators read in its Universe (Semantic Layer, Documents, Code Mapping, Column Labels, Agent, Eval results, Trace, Suggestions, Issues); uses the Semantic Layer screen's reads that write nothing (Retrieval search test, access-rule and encryption previews, switching its own Branch pointer). It leaves words — comments and Questions on Issues, and Suggestions — and changes no other state. |
| no role | the data surface, own info (`/users/me/*`), the chat UI (`/chat/**`, chat side-domain APIs), **surfaces that read its own Universe** (`/scope/**`, AR-C8), and **its own VOCs**. Its own custom context is edited on quring (ACC-A9). These are open to people with roles too. |

  - For the last two, **ownership**, not role, decides: a person with no role is read-only on
    *Universe-owned things* (Semantic Layer, universe custom context) and edits *own things*.
    Lowering the read floor leaves what is visible to the Universe; opening one's own things leaves
    what is editable to ownership. No new axis appears.
  - Matcher authority names: one per expanded role (`ROLE_<role>`) and two derived: one every signed-in person
    holds (`SIGNED_IN` in quvi-data, `USER` in web_quvi) and `CONSOLE` (any role). So `ROLE_SL_EDITOR` admits every
    Semantic Layer level. No derived authority stands for a group of administrative roles: a surface that admits
    Universe Admin and System Admin lists both roles.
  - **Universe axis**: chosen by *whether the surface touches customer data*. If it does, the judgment is not
    role but only the Universe gate (AR-I17), and **there is no System Admin bypass** — except reading turns, which a
    System Admin reviews across every Universe (TR-I16, TR-I22). A System Admin edits
    another Universe not by jumping the gate but **by standing there**: it assigns itself to that Universe, then edits.
  - **The two axes**: editing a session table being split by sharing a Universe rather than by role is not an
    *exception* to this rule but its **first case**. A new endpoint states which axis it is on; permissions
    ambiguous on the role axis ("some Universe Admins, some System Admins") still violate this spec.
- **Why**: one axis makes one of the two wrong. Role alone lets a Universe Admin reach other Universes (the
  Semantic Layer catalog, test and introspection surfaces were in that state); Universe alone leaves what lives
  outside Universes (accounts, keys) without an owner. A System Admin bypass on the Universe axis becomes the
  precedent "this gate can be skipped", and early returns get copied into the next surface; without it the gate
  is one kind only. Administrative roles are bundles: who gives a role, who operates and who audits stay apart.
  Semantic Layer levels are a ladder because each level's work presupposes the one below — a Maintainer's own
  change needs the Editor's Branch, and a reviewer who never edits was never asked for. Proposer and approver stay
  split per Pull Request (SV-I13), not by unordered roles, and "may this person put it in alone" is still trust the
  organization gives per person, by Approver or Maintainer, not derived from headcount (ADR a9l6pt, k3mw7q, e1p3a1).

<!-- generated: spec-links — do not edit -->
- **Code**: `AuthContext#isDeploymentWide` · `QuviRole#authorityNamesOf` · `UniverseScopeGuard` · `quvi-data/src/main/java/com/daquv/quvi/config/security/SecurityConfig.java`
- **Tests**: `ReadOnlyPostMatcherTest` · `SemanticLayerRolesAreALadderTest` · `TraceReadServiceAccessTest` · `TurnRowsUniverseScopeTest` · `UniverseAssignerGateTest` · `UniverseScopeGuardCoverageTest`
<!-- /generated -->

#### AR-I17 · The Universe gate
- **Applies to**: a request on a Universe-axis surface (AR-I1), on top of its floor. Its target is the
  coordinates the request carries (`universeId`, `versionId`, `connectionId`, ids under the operator scope
  path) to read or edit customer data. The caller's Universe is derived **only from identity**.
- **Evaluation**: first matching row, top to bottom

| # | Condition | allow |
|---|---|---|
| 1 | the target is empty | no: 400, not 403 |
| 2 | the target does not exist, **or** has no Universe | no (fail-closed) |
| 3 | the caller's Universe differs from the target's, whatever the caller's role | no |
| 4 | otherwise | yes |

- **Why**: reading the caller's Universe from a value the request carries makes the gate take the value it
  checks from the one it checks. "Did not send one" and "sent someone else's" are different answers.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseScopeGuard#requireCallerUniverseId` · `UniverseScopeGuard#requireConnection` · `UniverseScopeGuard#requireOwnUniverseId` · `UniverseScopeGuard#requireUniverse` · `UniverseScopeGuard#requireVersion`
- **Tests**: `AgentCustomContextOtherUniverseTest` · `McpDataEndpointServiceTest` · `QueryGuardPoolUniverseScopeTest` · `QueryGuardScheduleUniverseScopeTest` · `QueryGuardSimilarityUniverseGateTest` · `StarterQuestionScopeTest` · `UniverseGateRefusesAnotherUniverseBeforeItsStateTest` · `UniverseScopeGuardCoverageTest`
<!-- /generated -->

#### AR-I2 · API Keys are created only by the supplier's offline signature; REST exposes only System Admin's list and revoke
- **Applies to**: an API Key the deployment settings carry, at startup
- **Evaluation**: first matching row, top to bottom

| # | Condition | register |
|---|---|---|
| 1 | the settings carry no key | no; nothing happens |
| 2 | the signature fails **or** the key has expired | no; startup continues |
| 3 | the same key is already in the store, in any status | no; a revoked key is never revived |
| 4 | otherwise | yes |

- **Also**:
  - Creating a key is signing, which needs the supplier's private key. The only creation path is the
    **offline signing tool**: the supplier (Daquv) signs a key (V3 key format) and produces its INSERT SQL.
  - A signed key enters the store two ways, both *registration*: **DBA INSERT** (the customer's DBA runs that
    SQL) and **deployment settings** (the table). Registering from settings touches no other key; revoking the
    old key after a replacement is the System Admin's.
  - REST exposes *operating ops only*, to System Admin, on two surfaces with the same two ops: quvi-data `/api-keys` and
    web_quvi's `/api/api-keys` (which calls the former). `GET` lists issued keys (preview only, never the full
    value); `POST /{keyId}/delete` revokes.
  - **No issue endpoint**: no self-service issuing over REST, no import. For a new key the System Admin asks Daquv,
    Daquv sends an offline-signed key with its INSERT SQL, and the DBA runs it on the customer DB, or the key
    goes into deployment settings and quvi-data restarts.
- **Why**: an API Key crosses the supplier–customer trust boundary, so the *right to create* belongs to the
  holder of the supplier's private key, which signing enforces by itself. An import endpoint has the same
  trust boundary but looks like "create" in the UX, a place for spec drift, so it is left out. Only operating
  ops go to the System Admin: knowing and recalling issued keys is its audit area. The settings path avoids that
  reason: there is no screen to look like "create", and a deployment server holds only image, compose and
  `.env`, so the key already lives there. It exists for deployments where nobody may type SQL on the operating
  DB (bank operating networks), where DBA INSERT alone would make the install procedure a forbidden means, the
  same reason as the first administrator (PID-I39).

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyController` · `ApiKeyService#revoke` · `BootstrapApiKeyInitializer#run`
- **Tests**: `ApiKeysSettingAreaTest` · `BootstrapApiKeyInitializerTest`
<!-- /generated -->

#### AR-I3 · The two trust boundaries are guaranteed by different resources and mechanisms
- **Applies to**: every authenticated entry
- **Rule**:
  - **Supplier boundary, license**: one per deployment, signed by the supplier (Daquv) with the V3 key format's
    ML-DSA-65 key; it names the deployment, the last day it covers and a note. Each component checks its signature at
    startup and serves nothing without one in force, the day after its last day included (`deployment.md` DEP-D23).
    What is measured per deployment rather than per request is measured by it.
  - **Supplier boundary, API Key**: the supplier (Daquv) issues it signed (V3 key format, ML-DSA-65; the older
    V2 key format, Ed25519) and the signature guarantees its integrity. Even the customer's DBA cannot *tamper* with its expiry or content: the signed
    payload lives in the key string itself. It stops forgery and tampering only, not transplanting, so there is
    no installationId check (V2 key format).
  - **Customer boundary, human identity**: the customer's Access Admin issues and manages Users, guaranteed by
    the password or the customer's IdP. On the web UI: session password login or IdP login. On MCP: the **OAuth access token** a
    person consented to on the web UI and gave the client (`mcp_server_forward.md` §8b).

| Channel | channel layer (supplier) | identity layer (customer) |
|---|---|---|
| web UI | itself the channel | session: password, or IdP login |
| MCP | the deployment's license is in force: per deployment, not per request | access token (a person's consent) |
| REST (system) | API Key check (signature) | `X-Quvi-User-Id` → acting user |

  - **MCP's supplier boundary is measured per deployment**: a standard MCP client carries one access token in
    `Authorization`, so a key cannot be checked per request. The license measures it: while it is in force the
    deployment issues and accepts tokens, and no API Key is counted (ADR q4l7nv, replacing ADR m8qx2c's
    per-deployment key gate). **No per-person API Key**: an API Key is a supplier-boundary credential, not a person's, and per-person
    authentication is the token's.
  - **Accepted shadow, the machine is the customer's**: the check runs in software on the customer's machine and reads
    its clock. A customer who turns the clock back and restarts (`deployment.md` DEP-A6), changes the build, or strips
    the commit from its build information so it reads as a development build (DEP-D23 row 4) gets past it; so does one
    who moves a license to another deployment. No signature stops these; they are contract matters, which is why the
    deployment name is shown at startup, on the status path and to System Admins.
- **See**: AR-A8 (API Keys have a lifecycle; Users do not)
- **Why**: the two boundaries sit in physically different places and cannot share a mechanism: an API Key must
  stay unchangeable inside the customer DB (the supplier's responsibility), while Users are the customer's own
  resource that it creates, deletes and re-passwords.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy#authenticate` · `ApiKeyGuard#verify` · `DeploymentLicense#refusal` · `McpOAuthAuthenticationStrategy#authenticate`
- **Tests**: `ApiKeyAuthenticationStrategyTest` · `McpOAuthExternalTokenAuthenticationTest` · `McpServerBoundaryTest`
<!-- /generated -->

#### AR-I4 · API Key expiry is the signed exp in the key string; status is the separate dimension of revocation
- **Applies to**: deciding whether an API Key has expired or been revoked
- **Rule**:
  - **Scheduled expiry** (`exp` in the key string) is fixed at issue, signed, so independent of storage, and
    decided by parsing the key string at check time. It is the only expiry gate.
  - **The stored expiry time** is display only, **not an expiry gate**. The check never reads it to refuse, so
    a DBA pushing it later does not *extend* a key's life and pulling it earlier does not *refuse early*.
  - **Revocation** (status) is the System Admin's explicit invalidation and **the only path to early kill (kill
    switch)**. ACTIVE → REVOKED is one-way (no reactivation), applied at lookup by finding ACTIVE rows only.
  - **Cleaning up old keys** (expired, or replaced by signing-key rotation) is the customer System Admin's
    operating task, done **right after the replacement key is confirmed working**. Their rows do not vanish by themselves;
    the signature gate already refuses them, so they are safe, but they are cleaned for list and audit hygiene.
    The only means is **revoke**: pulling the stored expiry earlier has no effect, and deleting the row is not
    used because it erases its Last Used history.
  - The two dimensions are orthogonal: an unexpired key can be revoked, and a revoked key keeps its stored
    expiry.
- **See**: AR-C17 (the check) · AR-A1
- **Why**: scheduled expiry is the supplier's decision at issue (supplier integrity), revocation the customer
  System Admin's decision in operation; different lifecycles conflict in one place. The stored expiry used to be an
  extra AND gate, making the effective expiry `min(signed exp, stored)`, and permanent keys issued without
  expiry (`exp=0`) were refused because of the stored value. Early kill is therefore status alone, and the
  stored value only displays. One shadow: a DBA reviving `REVOKED → ACTIVE` is outside signature protection and
  exposes a lack of separation of duties inside the customer; this spec leaves it out of scope (§6).

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKey#revoke` · `ApiKeyGuard#verify` · `SignedKeyVerifier#verify` · `VersionItemKind`
- **Tests**: `ApiKeyGuardTest` · `SignedKeyVerifierTest`
<!-- /generated -->

#### AR-I4a · Whatever reaches the door is recorded, success or failure
- **Applies to**: every login
- **Rule**: logins that pass and logins that are blocked are recorded in the same place (AU-I8), together
  with the means of entry (login screen, federated, front authentication).
- **Why**: an unrecorded failed login makes the attempt itself invisible. And this is the front of the "who"
  that change records answer: without this line, no later line can say how its person came in.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuthController#login` · `AuthController#recordLogin` · `McpServerController`
- **Tests**: `McpServerBoundaryTest`
<!-- /generated -->

#### AR-I4b · Repeated password failures on one login id pause that id, on every door that checks a password
- **Applies to**: the web UI password login and the own password change (`POST /users/me/password`), which
  checks the current password. While password login is off these doors refuse before any check (AR-I29), so
  nothing counts.
- **Rule**: after a deployment-set number of failures on one login id inside a window, the id is paused for a
  fixed time. While paused, every attempt on it is refused **before** the password is checked, so a correct
  password does not pass either, and a refused attempt neither counts nor extends the pause. A pass clears the
  count. All doors share one count per id.
- **Why**: the per-address limit in front of the web login does not bound guesses against one account from many
  addresses. The count is by id, not by whether the id exists,
  so the pause is not a way to tell which ids exist.
- **Otherwise**: the pause ends by itself. No operation locks an account until a person unlocks it, so a
  burst of bad attempts cannot take away the last Access Admin or System Admin (AR-I19); the price is that
  someone who knows an id can keep it paused, which a deployment trades against guessing by its thresholds.
- **Not covered**: the count lives in each instance's memory, so a multi-instance deployment allows up to the
  limit per instance, and a restart clears it.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuthService#login` · `LoginAttemptGuard`
- **Tests**: `AuthServiceTest` · `LoginAttemptGuardTest` · `PasswordLoginOffRefusesEveryPasswordDoorBeforeTheCheckTest`
<!-- /generated -->

#### AR-I23 · A password that passes is not yet a login when the account has a second factor; the second step is signed, short, and counted per id
- **Applies to**: the web UI password login. Not the IdP doors (OIDC, front authentication), whose provider owns
  that step, and not a link entry (AR-I15), which is only for accounts with no role. While password login is off no password passes, so
  no second step is reached, and a ticket issued before is refused (AR-I29).
- **Rule**:
  - **When the second step is due**: an account that has turned a second factor on is always asked. An account
    holding a role the deployment names as requiring it (`required-roles`) is asked too, and if it has none
    set up yet it must set one up before the login completes. Nobody else is asked; turning it on is the
    person's own act.
  - **A pass is not a login**: when the second step is due the password step ends in a short-lived signed
    ticket for that person and that step (verify or set up), not in a session and not in a success row of
    the login record. The login is complete, and recorded with means `password+totp` or
    `password+recovery-code`, only when the code (or a recovery code) is accepted. A refusal is recorded with
    means `second-factor`: a wrong code, or a ticket that is forged, expired or for another step. The password
    step that hands over the ticket leaves no line of its own, not even a blocked one: the record has only
    allowed and blocked, and a pass that waits for the second step is neither.
  - **Codes are counted per id, apart from passwords**: every place a code is tried (the second step, set-up
    confirmation, turning off, new recovery codes) counts failures by login id in a key space separate from
    the password count (AR-I4b), and a paused id is refused before the code is checked. A code accepted once
    is never accepted again, and a recovery code works once.
  - **Turning off and replacing**: turning it off, or asking for new recovery codes, needs a current code. A
    role-required account cannot turn it off. An Access Admin can reset another person's second factor,
    recorded in the Audit Log; a deployment can also reset named ids at start-up (the way back for the last
    Access Admin who lost the device, AR-I19), and must empty that setting afterwards.
- **Why**: a password alone is the only thing between the internet-facing login and the account, and the
  per-id pause (AR-I4b) bounds guessing but does not add a second thing the person has. Splitting the login in
  two with a signed ticket keeps the web edge stateless between the steps and makes "second step skipped"
  impossible to express: nothing but the verifier ever builds a session. The six-digit code has too small a
  space to be left uncounted, which is why it shares the pause machinery.
- **Otherwise**: the ticket is not a session, so it opens nothing by itself; it can be tried again until it
  expires, which is why the count is by id and not by ticket. The factor kinds are plugged in behind one
  interface (time-based codes first); a kind that needs a server-held challenge, such as a hardware key,
  needs that interface widened.
- **Not covered**: a password that passes and then goes no further leaves no line, so a leaked password that
  is never followed by a code is not visible in the record. An account the deployment requires a second factor
  of, before it has set one up, trusts the first login: someone who already holds its password can set up their own authenticator first, so a
  deployment should have such accounts set up right after creating them (or reset them, as above, after a
  suspected theft). The secret is encrypted at rest only when the deployment has an at-rest key; without one it
  is stored as is. The failure count lives in each instance's memory like AR-I4b's, and the ticket key is the
  deployment signing key, so every instance must share it.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuthService#login` · `LoginAttemptGuard` · `SecondFactorController` · `SecondFactorService` · `SecondFactorTicket`
- **Tests**: `ARecoveryCodeWorksOnceUnderConcurrentLoginsTest` · `AccessAdminCannotResetOwnSecondFactorTest` · `AuthServiceTest` · `PasswordStepBeforeTheSecondFactorLeavesNoLoginLineTest` · `SecondFactorServiceIntegrationTest` · `SecondFactorTicketTest`
<!-- /generated -->

#### AR-I24 · An expired or revoked account gets in through no door; revocation is reversible; deployment-wide roles carry neither
- **Applies to**: every door that stands a person (password login and its second step, the MCP
  access token, delegated auth) and every open connection's per-call
  re-read (AR-I21)
- **Evaluation**: first matching row, top to bottom, after the door's own checks (password, key, link) pass

| # | Condition | authenticate |
|---|---|---|
| 1 | the account is revoked | no; refuse |
| 2 | the account has an expiry and it is now or past | no; refuse |
| 3 | otherwise | yes |

- **Also**:
  - **The state is told only after the password passes.** A wrong password on a stopped account gets the answer
    any wrong password gets; a right one gets "expired or revoked, ask your administrator", distinct from bad
    credentials so the person stops retrying. It is not a password failure and does not count toward the pause
    (AR-I4b), and the refusal is recorded like any blocked login (AR-I4a).
  - **A stopped account is a known account, not an unknown one.** The doors that stand an unregistered id as the
    default Universe's role-less actor (AR-A7) do not stand a stopped account that way; otherwise revocation
    would hand back a role-less ticket.
  - **Open connections drop at their next call**, by the same per-call re-read as a withdrawn role (AR-I21). A
    connection whose next call never reaches quvi-data drops when it does.
  - **Revocation stops; it does not delete.** Roles, Universe, personal data, MCP client grants and history stay,
    and restoring brings the account back as it was. Deleting stays the terminal cleanup (AR-I16). An MCP
    refresh by a stopped account is refused without dropping the grant, so a restored person's client resumes.
  - **Expiry and revocation are two dimensions.** Restoring does not lift an expiry; an expired account is
    brought back by moving or clearing the expiry. A new expiry must lie ahead: stopping now is revocation, and
    a past expiry would record the same act under another name.
  - **System Admin and Access Admin never meet expiry or revocation on one account.** Setting an expiry on, or
    revoking, an account holding either is refused, and granting either to an account with an expiry or revoked
    is refused. Clearing an expiry is always allowed.
  - Only Access Admin sets, moves or clears an expiry, revokes and restores, on quring (PID-I22).
  - A Signup Code may carry an account expiry and an issue reason that the accounts it admits receive at birth
    (AR-I10); a code whose account expiry has passed admits no one.
  - quvi-data and quring judge the same row at the same instant (AR-I30), against the server clock; screens show the server's judgment, never their own comparison.
- **Why**: accounts handed to people outside the customer's own staff (a partner's trial, a contractor's term)
  need an end that does not depend on someone remembering to delete them, and an end that does not destroy what
  they left: deleting blocks the id and drops personal data, which is wrong for a person coming back next
  quarter. A per-door check would leave a place to forget in every new door, so the rule sits where every door
  already reads the account. Deployment-wide roles are kept out because their holders are the ones who restore
  others: an Access Admin that expires by itself is the zero-Access-Admin state AR-I19 exists to prevent, arrived
  at by the clock instead of by an act anyone could refuse.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy#authenticate` · `AuthService#login` · `McpOAuthServer` · `User#isUsableAt` · `UserRoleService#authenticationOf` · `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java`
- **Tests**: `AccountStandingTest` · `ApiKeyAuthenticationStrategyTest` · `McpServerBoundaryTest` · `SecondFactorStoppedAccountAuditTest`
<!-- /generated -->

#### AR-I5 · The Universe axis is the one Universe a user uses, assigned by that Universe's operator
- **Applies to**: assigning a user to a Universe
- **Evaluation**: first matching row, top to bottom

| # | Condition | assign |
|---|---|---|
| 1 | any source of the target Universe is inactive (`universe.md` §4) | no |
| 2 | the caller is System Admin **or** Access Admin | yes, to any Universe; an Access Admin assigning itself only where it already stands |
| 3 | the caller is Universe Admin **and** the target is the Universe the caller stands in | yes, unless the user stands in another Universe |
| 4 | otherwise | no: a person choosing their own Universe, a Universe Admin naming another Universe |

- **Also**:
  - "Whose data is this" is split by Universe alone; there is no second axis of affiliation. Each user has
    exactly one Universe (user → setting → Universe), and **the assigner is an operator, never the person**.
  - An operator creates and activates DB Sources but does not decide others' Universe: deciding a Universe is
    an operation on the Universe *itself*, and making a source is a different one.
  - Operators come in two tiers (UNI-I1). Assembly and dissolution in general stay with System Admin; **a
    Universe Admin gets a new Universe only by first assembly**.
  - **Assignment doubles as switching**: a System Admin assigning itself moves, its only way to reach
    another Universe's contents (AR-I1). A Universe Admin has no such use: its target is already narrowed to its own Universe.
    An Access Admin may not assign itself to another Universe (that would put the role-giver to work on that
    Universe's data), and a Universe Admin may not take a user who stands in another Universe (UNI-I1).
  - **The one exception is first assembly** (UNI-I13): a user who never had a place may set up their first
    Universe themself; that operation takes no target user (always oneself). From the second on, the table
    applies. A deployment with a default Universe (`quvi.default-universe-id`) has no placeless users, so the
    exception opens to nobody.
  - **The place can be decided before the person** (AR-I10): whoever signs up with a Signup Code carrying a
    Universe stands there on arrival. The operator still decides: the signer received a code, never chose a
    Universe and never saw a Universe list. A Signup Code carries only Universes its issuer may assign to.
  - **The operator's hand can be placed in advance** (UNI-I15): a Universe's Assignment Condition makes the
    assignment when a requester's organization attributes arrive. As with a Signup Code the operator decides;
    unlike it (once, at signup) it follows **moves after signup**. **It never moves roles.** Its values
    come with the request, so it is judged only on paths where **the same party set both identity and Request
    Attribute** (login, front authentication, which arrives as the API Key holder's call and is trusted as the
    front); on a session path, where the person writes the attribute header, "the caller's Universe is derived
    only from identity" would fall.
  - When anyone reads data (a SQL run, a Code Mapping lookup) the decision key is `userId`: that user's setting and the versionId of the
    active main decide behavior (`sl_version.md` §4).
- **Why**: two axes give two answers to one question: two people in one company who see different DBs would
  share labels, Saved SQL and history. Isolation bites at the data source, so the axis gathers there; a
  grouping of people, when needed, is built on top of it. **The assigner moved from the person to the
  operator** because self-selection gives the axis a degree of freedom: the person would decide which data they
  reach, and the Universe gate would check a value the checked party wrote. Choosing a Universe was in fact the
  job of whoever created accounts; query-only users never reached that surface (ADR 0118).

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseCrudService#assign` · `UniverseCrudService#assignInternal` · `UniverseScopeGuard#requireAssigner`
- **Tests**: `UniverseAssignerGateTest`
<!-- /generated -->

#### AR-I6 · Roles are granted by three paths only, and nobody adds a role to themself
- **Applies to**: granting a role, on quring (AR-I30, PID-I21)
- **Evaluation**: first matching row, top to bottom

| # | Condition | grant |
|---|---|---|
| 1 | the grantor is the grantee | no (withdrawing one's own role is allowed) |
| 2 | the path is IdP role mapping **and** the role is System Admin **or** Access Admin | no |
| 3 | the grantor is Access Admin: account creation, role granting, or a role-carrying Signup Code | yes |
| 4 | the path is IdP role mapping (AR-I8) | yes |
| 5 | otherwise | no, including signup (AR-I9) |

- **Also**: the third path is bootstrap injection (PID-I39). A role-carrying Signup Code hands a grant over in
  advance; Access Admin still decided the role of whoever stands with it. No input anywhere lets a person give
  themself a role. Violations are refused with an explicit error.
- **See**: AR-I19 (the last Access Admin) · AR-I20 (the upgrade from grades) · AR-I21 (open connections)
- **Why**: when giver and receiver are one person, separation of roles is a formality. IdP role mapping gives
  neither System Admin nor Access Admin, because whoever can edit IdP groups must not add administrators of
  this deployment.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviRole#isIdpGrantable` · `quvi-agent/src/main/java/com/daquv/quviagent/account/BootstrapAdmin.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/IdpIdentities.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java`
- **Tests**: none
<!-- /generated -->

#### AR-I30 · quring alone writes accounts, roles and Signup Codes; quvi-data reads them as quring wrote them
- **Applies to**: accounts (with password, expiry, revocation, deletion, issue reason, link mark and UI check mode),
  built-in roles whether an Access Admin or the IdP gave them, the built-in roles' IdP mappings, Custom Roles and
  their holders, and Signup Codes
- **Rule**:
  - quvi-data has no endpoint, setting area, sign-in path, startup step or restore that creates, changes or deletes
    one. A person the token names who has no account is refused, never created, and no call changes a role.
  - quvi-data writes on an account only what is its own: the Universe it stands in (AR-I5), the person's own display
    language, brightness and defaults, and settings its features keep for the person.
  - Both update only the columns they changed, so a write of quvi-data's own column never puts back an expiry or a
    revocation it had read before quring changed it.
  - Two writes on these rows remain, and neither decides who may do what: dissolving a Universe removes the Signup
    Codes that admit into it, and a one-time upgrade moves values an older version kept elsewhere into their columns.
  - Every time in these rows is on quvi-data's wall clock (PID-I9), so an expiry, a revocation and a deletion fall at the
    same instant on both sides.
- **Also**: where each rule is carried out — roles PID-I21, stopping and deleting PID-I22, issued passwords PID-I23,
  Signup Codes PID-I24 and PID-I8, IdP roles PID-I3, the first administrator PID-I39, Custom Roles PID-I17, UI check
  modes PID-I26. web_quvi stays in the repository as a reference of code: its screens for these call endpoints that no
  longer exist.
- **Why**: two writers of one row keep two rules for it and two clocks in it. quvi-data judged an account expired 18
  hours before the expiry quring had set, and its per-call IdP role sync replaced the roles quring's sign-in had given by
  the fewer attributes a token carries, so a call could withdraw a role nobody took away (ADR q7v2wd).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy` · `User` · `UsersSettingArea` · `quvi-agent/src/main/java/com/daquv/quviagent/account/CustomRoles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/ProvisionedPeople.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/SignupCodes.java`
- **Tests**: `AccountRowsAreWrittenByQuringOnlyTest`
<!-- /generated -->

#### AR-I25 · A grant carries at most one Semantic Layer level, and a person works at the highest level held
- **Applies to**: granting roles (AR-I6) and reading them for a decision
- **Evaluation**: first matching row, top to bottom

| # | Condition | grant |
|---|---|---|
| 1 | one operator grant (account creation, role granting, a Signup Code) names two or more levels | no: refuse with the reason |
| 2 | the IdP and an operator set different levels | yes; the person works at the higher level |
| 3 | otherwise | yes; the person works at the level held |

- **Also**: an operator grants administrative roles as a set and the Semantic Layer level as one choice; a level
  the IdP set cannot be taken back by an operator, so the operator is told that a lower choice still works
  at the IdP's level. Accounts holding several levels from before keep them until the next grant and work at the highest.
- **Why**: a higher level already does the lower levels' work, so a second level adds nothing and would read as
  something more. Refusing at the grant keeps what is shown equal to what is meant; a level from the IdP is not the
  operator's to refuse, so the higher one counts.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviRole#expand` · `UserRoleService#rolesOf` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/SignupCodes.java`
- **Tests**: `SemanticLayerRolesAreALadderTest`
<!-- /generated -->

#### AR-I19 · The last Access Admin can neither lose the role nor be deleted
- **When**: on quring (PID-I21, PID-I22), an Access Admin withdraws Access Admin from someone, or deletes an account
- **If all**:
  - the operation would leave zero Access Admins
- **Then**: refuse it
- **Otherwise**: allow it. Deleting oneself is refused whatever the role.
- **Why**: what blocks recovery at zero is *the person who can grant roles*: with zero System Admins an Access
  Admin can grant it again, so the protection is on Access Admin, not System Admin (ADR a9l6pt). The judgment is the
  one question "does this operation make Access Admins zero"; nothing else is caught.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java`
- **Tests**: none
<!-- /generated -->

#### AR-I20 · The upgrade that drops the account grade first gives each grade-only account that grade's role bundle, once
- **When**: a deployment whose accounts still carry a grade (`master`, `admin`, `customer`) upgrades, before the
  grade is removed from accounts
- **Evaluation**: first matching row, top to bottom, per account

| # | Condition | grant |
|---|---|---|
| 1 | the account already has any role | no (skipped) |
| 2 | its grade is `master` | System Admin + Access Admin |
| 3 | its grade is `admin` | Universe Admin + Semantic Layer Editor + Semantic Layer Maintainer |
| 4 | otherwise | no |

- **Also**:
  - The grants are operator-granted roles recorded as granted by `migration`.
  - It runs once per deployment, as part of the schema upgrade, and then the grade is gone: no code reads a grade
    afterwards, and **an account with no role rows has no role**. There is no fallback that judges a role-less
    account by a bundle.
  - The same upgrade turns Approver rows an earlier startup migration set (granted by `migration`) into
    Maintainer; Approver rows a person granted stay.
  - Re-running it gives the same result: accounts with any role are skipped.
- **Why**: after the grade is removed nothing can recover what it meant, so an account the upgrade misses stands
  as a person with no role. Doing it in the schema upgrade, not at every startup, is what lets the grade go: a
  startup migration has to keep the grade and its bundles readable forever. `master` gets no Semantic Layer role
  because a System Admin does not edit definitions; `admin` becomes Maintainer, not Approver, so that upgrading
  does not change that person's work (putting their own changes straight in) (ADR k3mw7q).

<!-- generated: spec-links — do not edit -->
- **Code**: `LegacyGradeRolesMigration#execute` · `UserRoleService#grantsOf` · `UserRoleService#rolesOf`
- **Tests**: `LegacyGradesBecomeRolesChangesetTest`
<!-- /generated -->

#### AR-I21 · A withdrawn role drops out at an open connection's next call
- **Applies to**: web requests and MCP sessions
- **Rule**: a connection holds only the identity; roles are read from the store again on every call (request,
  message). A person deleted meanwhile loses the identity at the next call. A login session also holds when
  the person's password last changed as it was at sign-in; once the store says otherwise — a reset or a change —
  the session ends at its next call. The session where the person changed their own password takes the new value
  and stays.
- **Why**: reusing roles read at connect time would postpone a withdrawal until the connection ends; a session
  opened with the old password would outlive the reset meant to cut off whoever held it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy#authenticate` · `SessionAuthenticationStrategy`
- **Tests**: `SessionAuthenticationStrategyTest` · `SessionEndsWhenThePasswordChangesTest`
<!-- /generated -->

#### AR-I8 · External SI context is trusted only where a deployment provides an entry filter, and the deployment owns the trust basis
- **Applies to**: web_quvi requests whose security context is empty
- **Rule**:
  - web_quvi reads the attributes `CONTEXT_USER_ID`, `CONTEXT_USER_ROLES` and `CONTEXT_USER_ATTRIBUTES` (the
    request's first, else the session's, all three from the same place) as a fallback and restores a
    non-persistent User into the security context. Roles are a collection of role codes: unknown codes are
    dropped, and any other shape, a joined string included, means no role. It passes even if the user store
    has no such user.
  - **The trusted front header carries roles the same way** (WI-I5): role codes joined by the deployment's list
    separator, unknown codes dropped. They are used **only when quvi-data has no account for that person**; an
    account quvi-data has keeps quvi-data's roles, so one header cannot rewrite a registered person's roles.
  - **Request Attributes come through the same channel**: values that fill permission conditions (department
    code, team, group membership), whose trust basis the deployment owns just as for identity (AS-I1, AS-I3a).
    They flow with the identity to access shaping and vanish with the request; they are never stored.
  - **No quvi-data code sets these attributes.** A deployment embedded in an external SI system (the customer's
    operating quring and the like) sets them with its own entry filter; without one nothing writes them and
    the channel is naturally inactive. The one exception is the inquiry purpose a person chose for the login, added under
    the name its Universe sets unless the channel already carries that name (IP-I4, IP-A1). **Whether the channel is active and its trust basis (token form,
    signature, session expiry) belong wholly to the deployment**; this spec fixes only *the shape of the trust*.
  - Hence **whoever can set the attributes can claim any role, System Admin included**. A deployment whose entry filter does not
    verify SI signals has a permission bypass, and **Request Attributes widen it**: one claims a department, not
    only a role. So the channel holds only together with the premise that web_quvi is reached only behind the
    proxy (or with signature verification).
  - **Roles come through this channel too, but only via a mapping an operator wrote.** Given an "IdP attribute
    with this value → this role" mapping, every login (OIDC, or the first connection where front authentication
    stands) replaces that person's IdP roles; a value that disappears takes its role away (removed in the bank's
    permission system, removed at the next login). With no mapping the IdP gives no role. System Admin and
    Access Admin cannot sit in a mapping (AR-I6). A role from the IdP cannot be withdrawn by an operator; the
    next login restores it.
  - **Standard protocols are a special form of this contract**: OIDC claims, SAML assertions and directory
    attributes are signed by the IdP or given by the directory, so their trust basis lies outside the
    deployment. Where they are read and how they flow are the same; only the adapter differs.
- **See**: PID-I3 (the sign-in that applies the mappings)
- **Why**: this fallback is a path in use (the Google connection entry rides it). Dropping it from the spec
  because "the concrete contract is the deployment's" would leave an *authentication surface missing from the
  document*; so the undecided part (what to trust) is split from the fixed part (how trust is injected), and
  only the latter is fixed here.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/IdpIdentities.java`
- **Tests**: none
<!-- /generated -->

#### AR-I9 · Self-signup opens only when the deployment turns it on, and passes only submissions carrying an operator-issued Signup Code
- **When**: someone submits the signup form
- **If all**:
  - the deployment turned `app.signup.enabled` on
  - password login is on (AR-I29)
  - the submission carries a valid Signup Code an operator issued (AR-C3)
- **Then**: create the account from the ID, name and password the request sets; it gets exactly the Signup
  Code's role set (none when the set is empty) and stands in the Signup Code's Universe, neither chosen by the
  applicant (AR-I5, AR-I10)
- **Otherwise**: refuse. **Public signup without a Signup Code does not exist**; a deployment with it off
  refuses even a Signup Code holder, and there an Access Admin issues accounts directly.
- **Also**:
  - Off by default: a deployment that does nothing keeps account issuing with Access Admin.
  - **Hiding the entry point is not closing.** The one setting closes the signup page and the form
    handling path **together**; closing one leaves a typed form URL working, or a form refused at the end.
  - quring takes the submission and creates the account (PID-I8); quvi-data has no creation path.
  - **The Signup Code is the invitation**: each account keeps the Signup Code that let it in.
  - ⚠️ **No Universe list is shown to applicants.** Applying means "I want to use it", not "I will stand there";
    a list would let users choose their own data boundary, exactly what AR-I5 blocks. An application carries
    ID, name, password and, if the deployment wants, a free-text reason.
- **Why**: with the setting alone, a deployment that turned it on was one *anyone joins*: exposed to the
  internet it becomes someone else's SaaS. Dropping the setting for the Signup Code alone would take from on-prem
  deployments, whose accounts come from HR procedures and for whom self-signup is a control hole, the means to
  turn it off. So the two multiply: the deployment decides whether to use this door, and the door is always
  locked by a Signup Code; trial and demo deployments hand out codes and lose nothing. Role and Universe are not
  inputs because they are a boundary apart from open/closed: a signup taking a role makes an open deployment
  one where anyone becomes System Admin, and taking a Universe lets the checked party write what the gate checks.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java`
- **Tests**: none
<!-- /generated -->

#### AR-I10 · The normal birth of an account is an operator-issued Signup Code, carrying the new account's role set and Universe
- **Applies to**: issuing or revoking a Signup Code, on quring (AR-I30, PID-I24)
- **Evaluation**: first matching row, top to bottom

| # | Condition | issue | revoke |
|---|---|---|---|
| 1 | the role set holds System Admin **or** Access Admin | no | — |
| 2 | the role set is not empty **and** the caller is not Access Admin | no | no |
| 3 | the code's Universe is not one the caller may assign to (AR-I5) | no | no |
| 4 | otherwise | yes | yes, whoever issued it |

- **Also**:
  - Whoever signs up with a code stands in its place **at once** and gets **exactly its role set**; no
    intermediate state waits for a place.
  - A code carries any set of the five roles other than System Admin and Access Admin, or none. A Universe
    Admin issues and revokes only role-less codes, and only in the Universe it stands in. Granting a role is
    still a person's act on a person (AR-I6); the code only moves its *time* earlier.
  - **Several people use one code, up to a use cap.** One code per team is the intended use; the cap stops the
    damage of a leaked code at that number.
  - **A code has a default expiry, and operators revoke it at any time.**
  - **Codes are handled like passwords: the store keeps a hash, not the original.** The original shows once,
    right after issue, never again.
  - **A code decides a place, not an identity.** *Where* is the code's; *who* is the signer's ID and password.
    Many people through one code are different accounts, and the code does not tell them apart.
  - Expiry and revocation are the code's lifecycle, not the accounts': they never touch accounts already
    standing with it (AR-A8).
  - **A code may also carry the terms of the accounts it admits**: an account expiry and an issue reason, copied
    onto each account at signup and not chosen by the applicant. The account expiry is a different value from
    the code's own expiry (how long the code admits vs how long its accounts stand) and must lie ahead when the
    code is issued; once it passes, the code admits no one, since it would only bear accounts already stopped
    (AR-I24). The terms are gated like the rest of the code: whoever may issue the code sets them.
  - While password login is off a code admits no one (AR-I9, AR-I29); issuing and revoking stay open.
- **Why**: the Universe gate is the assignment's, because two doors for one decision make the looser one the
  real rule. A forgotten code staying valid forever is this secret's only failure mode, since a leaked code
  leaves no trace to notice; hence the default expiry. Knowing a code is getting its role set and Universe, so
  whoever reads the store must not get them. Revocation is not narrowed to the issuer because a Universe
  may have several operators: if a colleague's leaked code could only be stopped by that absent colleague,
  nobody in the Universe could stop it; stopping a leak belongs to whoever answers for the Universe. The same
  rule blocks the other side: a Universe Admin cannot revoke a role-carrying code issued into its Universe,
  because that code is a role grant, Access Admin's decision. Deciding the place **after** signup leaves time
  between signup and assignment when the account stands in no Universe; keeping that safe means blocking it at
  every entry door, and the doors keep multiplying (web, MCP, delegated actors). Deciding **before**
  removes that time: the operator decides before the person comes, so this path creates no state axis on
  accounts. Naming people one by one makes the operator a bottleneck as teams grow; multi-use codes remove it,
  since the operator decides a *place*, not a *person*, once however many come. An external IdP's groups do not
  decide *deployment-wide roles*, or **whoever can edit IdP group membership could add administrators of this
  deployment**, possibly someone else inside the customer; Universe-internal roles come by IdP role mapping
  (AR-I8) because withdrawal must follow the bank's permission system. A Signup Code is made by this deployment's
  operator, so it may carry Universe-internal roles; it still carries no deployment-wide role, because it is a
  multi-use secret handed over by copy and one leaked code would add administrators of this deployment with no
  trace to notice. Those come only from Access Admin granting them to a named person (AR-I6) or from bootstrap
  (PID-I39). A role set rather than a named bundle, because a bundle is one more meaning to keep in step with the
  roles: the issuer picks the roles it means, as when granting roles.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/SignupCodes.java`
- **Tests**: none
<!-- /generated -->

#### AR-I11 · A password the person did not choose is single-use
- **When**: an account's password is set
- **If any**:
  - an operator set it (account issue, password reset)
  - deployment settings set it (the first administrator, PID-I39)
- **Then**: mark the account
- **Otherwise**: clear the mark (the person set it: signup, own password change)
- **Also**:
  - quring sets the password and the mark (PID-I23); quvi-data reads the mark and confines the account at its own doors.
  - Only *who* set it matters, never whether the value is the same or different: what is measured is *whether
    the person is the only one who knows it*.
  - While marked, confine the account from its first login until the person changes the password. Open stays
    only what changing it needs: the password change, logout, login, and the plumbing those need. Everything else
    is redirected to the password change and APIs are refused; a notice alone leaves accounts used that way.
  - Do not confine an identity that came in through an external IdP: its authentication authority is the IdP
    and the local password is not used at login, so holding it would trap a person who does not know the
    "current password" to replace.
  - Do not confine callers with no person: delegated auth (API Key + `X-Quvi-User-Id`) and the MCP proxy have
    nobody to see a screen; confining them would only kill automation, and nobody could fix anything.
  - While password login is off nothing sets a password, so nothing is marked, and the forced change is refused
    like any own change (AR-I29); an account marked before stays marked and is confined only if a password login
    opens again.
- **See**: PID-I23
- **Why**: a value an operator issued is **known to the issuer too**. Used as is, the account's permanent
  credential becomes "a password the administrator also knows", which shows no symptom and nobody notices. The
  check sits right after login because that is the one sure moment the person knows the value; the later, the
  more people cannot give the "current password".

<!-- generated: spec-links — do not edit -->
- **Code**: `SessionAuthenticationStrategy` · `quvi-agent/src/main/java/com/daquv/quviagent/account/BootstrapAdmin.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java`
- **Tests**: `SessionAuthenticationStrategyTest`
<!-- /generated -->

#### AR-I13 · Every tool call a conversation makes passes Tool Policy right before it runs
- **Applies to**: a tool call from a conversation, judged at the one tool dispatcher
- **Evaluation**: first matching row, top to bottom

| # | Condition | apply |
|---|---|---|
| 1 | the call came through an MCP surface **and** a surface policy `<surface name>:<tool>` exists (e.g. `quvi-data:ExecuteSql`) | that surface policy |
| 2 | a policy exists for the tool's name | that policy |
| 3 | otherwise | the deployment default, which is "allow all" |

- **Also**:
  - A policy sits on one tool name, case-insensitively (two policies differing only by case cannot exist). An
    MCP Server tool's name carries its alias in front, so when the alias changes those tools' policies move to
    the new names.
  - A policy passes a caller listed by name, **or** one who has one of the chosen roles (none chosen: anyone,
    people with no role included) **and** stands in a chosen Universe (none chosen: every Universe). Roles have
    no order, so there is no "this role or above"; callable roles are chosen one by one.
  - A deployment that decided nothing behaves as before Tool Policy existed. A surface policy lets the SQL an
    outside agent writes directly be decided apart from the SQL quvi-data's own agent writes.
  - An MCP surface leaves the tools the caller may not call out of `tools/list` as well. The data tool calls of
    an agent that calls the data surface (quring-agent, an outside agent) are judged by the data surface: one judgment, not two.
  - A call whose actor is unknown is blocked on a tool that has a policy.
  - A blocked call does not run: the agent receives the refusal text as the tool result and the conversation
    goes on. It is recorded in the Audit Log as refused, even for read tools.
  - Policy history is kept by Resources Version (`resources_version.md`).
- **Why**: putting a tool on a node says "what this step can do", not "who may call it"; alone, it lets everyone
  using the node call the same tools. Per-user OAuth on an external MCP Server is filtered by that server and
  never reaches servers without authentication. The judgment sits at the one dispatcher for the reason the Audit
  Log does: per-tool checks leave a place to forget in every new tool. A blocked read is recorded because the
  conversation does not hold what it tried and failed to do. The policy is one set per deployment: tools belong
  to no Universe.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#callTool` · `ToolDispatcher` · `ToolPolicyService#check` · `ToolPolicyService#forSurface`
- **Tests**: `EvalToolNameMigrationTest` · `McpRegisterVocDecisionTest` · `ToolPolicyGateTest` · `ToolPolicyNameDriftIncidentTest`
<!-- /generated -->

#### AR-I14 · Users Version records an account's Universe; it keeps, unchanged, what was recorded before accounts moved to quring
- **Applies to**: assigning an account's Universe, and reading Users Version
- **Rule**:
  - Each assignment is one Users Version entry of the account, kept like Resources Version: one chain per deployment
    (RV-I2 to RV-I5).
  - Entries of accounts, roles, IdP role mappings, Custom Roles, Signup Codes and roster-sheet imports recorded while
    quvi-data still wrote them stay readable. No new one is added: quring records its own changes (PID-I25, PID-I17).
  - **Nothing in it is undone.** Undoing would write an account or a role (AR-I30); it is set again on quring.
- **Why**: the audit question "who had which role at that time" cannot be answered from request records, so what was
  kept stays; two places that each record only part of a person's changes from now on would answer it wrongly, so the
  side that writes is the side that records (ADR dk71fl, q7v2wd).

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService` · `UsersVersionItems` · `UsersVersionSettingArea`
- **Tests**: `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### AR-I15 · A link enters without a login only when both doors are open, and only for an account with no role
- **When**: a request arrives through the link door carrying an account name
- **If all**:
  - the deployment turned the link door on
  - an Access Admin opened it for that account
  - the account has no role
- **Then**: authenticate as that account by its name alone, without confining it (AR-I11): this person did not
  come in with a local password
- **Otherwise**: refuse. Roles are never stripped to let it stand.
- **Also**:
  - The door proves nothing: its trust basis is the deployment's property of reaching only the customer's
    internal network. It serves deployments whose internal business systems link here.
  - An account that has a role cannot be opened. quring has no way to open or close one (`quring_identity.md` §6), so
    the accounts opened before stay as they are. Deleting the account closes it, so an account recreated with the same id does not inherit it.
  - Entries and refusals are both recorded as logins (AR-I4a), with means `link`.
  - Only a top-level navigation enters. A request the browser says is something else (an image, a frame, a
    script's fetch) is sent to the login screen without asking quvi-data, recording a login or counting: an
    image in rendered markdown would otherwise seat a name the text picked in the viewer's browser, or
    fill the viewer's address with failures. A browser that says nothing is treated as navigating.
  - The per-account mark is a column of the account, living exactly as long as the account (DL-I20).
- **Why**: anyone can type an account name, so what can stand through this door is limited to accounts that ask
  questions and see their own things; beyond that (Semantic Layer, operating screens) only a password opens.
  Two doors for AR-I9's reason: one deployment setting alone would, once copied to another deployment, open
  every role-less account there by name. The link carries no password or secret because URLs stay in browser
  history and front access logs: a password there would leak the account's other doors too, and harder links
  mean more work on the customer's screens. Each person's own account and password (AR-I10) and following the
  customer's IdP (AR-I8) come before this door; it takes "nobody uses it if a login screen appears" in
  short-term deployments that can have neither. A silently stripped account surfaces only as "why can't I see
  the Semantic Layer", while the operator believes it has roles.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AR-I26 · A UI check enters an account only as far as an Access Admin allowed, and no administrator account gets a session that writes
- **Applies to**: the automatic UI check entry (CB-A9), each account's UI check mode, and the session the entry opens
- **Evaluation**: first matching row, top to bottom (the entry)

| # | Condition | authenticate |
|---|---|---|
| 1 | the key is wrong or missing | no, and nothing says whether the account exists |
| 2 | the current session is a read-only UI check session | no |
| 3 | the account's mode is Off | no |
| 4 | the mode is Full **and** the account holds System Admin **or** Access Admin, from any source | no |
| 5 | the mode is Read only | yes, as a read-only session |
| 6 | otherwise | yes, with the account's own roles |

- **Also**:
  - **Setting the mode** is quring's (PID-I26): only an Access Admin sets it, one account at a time, and never their own account. Full is
    refused for an account that holds System Admin or Access Admin, whether an operator or the IdP gave the role. A new
    account is Off. Each change is an Audit Log line carrying the old and the new value.
  - **Granting System Admin or Access Admin to a Full account demotes it to Read only in the same transaction** and
    records that as a line of its own (AU-I3).
  - **Read only is enforced by the server on every request of the session**: anything but a read (GET, HEAD, OPTIONS)
    is refused with 403 before it does anything. So a Read only session can look at every screen and
    cannot use chat, the operator tools or any action.
  - **A session the entry opened never sheds its mark**: the entry is refused from a Read only session, and a login
    through any other door made from a marked session opens a Read only session.
  - **The mode is read again on every request.** When it becomes Off the session ends and the refusal is recorded as a
    login. A Full session whose account is no longer Full, or has gained System Admin or Access Admin, is demoted for
    the rest of the session; a session never rises.
  - Deleting the account closes the mode, so an account recreated with the same id does not inherit it (as AR-I15).
  - **The key holder may list exactly the accounts the entry would open, and nothing about anyone else.**
    `GET /ui-probe-accounts`, key in the `X-UI-Probe-Token` header only: a missing, wrong or address-borne key is a 404
    with no body, and where the key is not configured the path does not exist. It needs no session and writes nothing.
    The answer is `{count, accounts[]}`, each account `{user, mode, universeId, universeName, roles}`: `mode` is
    `READ_ONLY` or `FULL` as the entry would give it, `universeId` and `universeName` are null for an account with no
    Universe, and `roles` are the effective role names, operator-granted and IdP-given together, each once. An account is
    listed only if its mode is not Off, it is not revoked, expired or deleted, and the entry's own judgement (rows 3 and 4
    above) does not refuse it — so a Full account holding System Admin or Access Admin is absent, and a Read only one
    holding it is present as Read only. The order is Universe id (no Universe last), then account id. No name, email,
    password, token, expiry or issue reason is ever in the answer. If quvi-data does not answer, the status is 503, never an
    empty list.
- **See**: CB-A9 · AR-I14 · AR-I15 · AU-I3
- **Why**: the key proves only that the caller is the UI check, not which account it may enter. Letting the key alone
  choose the account made it a way into any account, administrators included, with their roles. A mode an operator sets
  deliberately keeps the entry to the accounts built for it, and Read only gives the review what it needs, seeing every
  screen, without any means to change something. Only the server can hold that: hiding an action on the screen stops
  nobody, and a window that opens a new session would be a way around a rule kept anywhere else.

<!-- generated: spec-links — do not edit -->
- **Code**: `UiProbeMode` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/UiProbe.java`
- **Tests**: `UiProbeAccountsEndpointTest` · `UiProbeAccountsListTest`
<!-- /generated -->

#### AR-I16 · A deleted login id cannot be used again
- **When**: a path would create an account, or stand a person, on a login id
- **If all**:
  - the id is a blocked id (deleting an account leaves it a deleted account on the same id)
- **Then**: refuse it on every creation path, all of which are quring's (PID-I22, PID-I8, PID-I3); trusted-header delegation (API Key + `X-Quvi-User-Id`) does not stand a
  virtual role-less User on it
- **Otherwise**: create as usual. The bootstrap administrator's id is decided by deployment settings and is not judged.
- **Also**:
  - quring deletes the account (PID-I22).
  - **Nothing releases it today**, on request or after a period: a new account needs another id. The release a System
    Admin had was quvi-data's, and quring leaves it out (`quring_identity.md` §6).
  - **A deleted account is a terminal state, apart from revoked and expired (AR-I24).** Its password, name,
    Universe and issue reason are cleared with the deletion. It gets in through no door: a
    door answers it as it answers an unknown id, yet never stands it as AR-A7's role-less actor. It is in no list,
    count or candidate list of accounts, and is not updated, deleted again or restored.
  - **Personal data is deleted with the account**: personal (unshared) reports (with their Report Versions and
    data cells), personal Saved SQL the person saved, the home report choice, and console conversations (the
    lists in every Universe they stood in, session bodies, Branch pointers). quring's
    deletion does not reach these yet (#12673).
  - **What stays is kept, and the block stops a new account inheriting it.** Reports shared to a scope (whole
    scope or named) and Saved SQL opened to a scope stay with no owner; ownership is neither handed over nor
    deleted, because recipients use them. Conversations and records (Session, Workflow with its stored result
    row bodies, feedback events, VOC, Query Guard verdicts, Audit Log) are not deleted, with no separate path to stop
    inheriting them: while the id is blocked no new account opens them by user id.
- **Why**: whatever remains, inheritance happens the moment an id is reused, so blocking the id is the root
  means; deleting personal data is cleanup of what has no reason to stay. The block is not on account creation
  alone because in trusted-header deployments a person stands with no row in quvi-data. The block is the deleted
  account itself, not a separate mark: the login id is the account's key, so no other account can be stored on it
  while the deleted account remains, and every read of live accounts has one condition to apply. Revocation
  cannot serve as the block because it keeps roles and personal data and is undone by restore.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy` · `DeletedUserIdConversion` · `DeletedUserIdService` · `User#markDeleted` · `UserDeletionParticipant` · `UserRepository#findLive` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/QuringUser.java`
- **Tests**: `ADeletedAccountStandsNowhereTest` · `ApiKeyAuthenticationStrategyTest` · `DeletedAccountsStayOutOfLiveReadsTest` · `DeletedUserIdConversionTest` · `UserDeletionPersonalDataTest`
<!-- /generated -->

#### AR-I27 · A web UI login session ends after a deployment-set time without use
- **Applies to**: every login session on the web UI, whichever door opened it (password and its second step, IdP
  login, signup, the link door, the UI check entry)
- **Rule**: a login session ends once no request from its browser has reached the server for the idle time. The
  screen counts the person's input and, before the end, asks whether to stay logged in; staying is a request. A reply
  arriving on an open chat connection is not use.
- **Also**:
  - **The idle time is a deployment-wide setting**, 5 to 1440 minutes. Empty means the deployment's default, two
    hours unless the deployment's environment sets another. Only System Admin changes it: on the Settings screen,
    read-only to everyone else, and as a confirmation card a System Admin confirms (UX-I20). The change
    line carries the value before (AU-C2).
  - **A saved value applies to login sessions opened after the save.** An open login session keeps the time it
    opened with.
  - **The login screen states the idle time in force** before the person logs in.
  - **An ended login session is refused at its next request and its next chat message** (AR-I21), so an open chat
    connection does not outlive it. The end is recorded as logout with Target `timeout` (AU-I8).
  - **A deployment whose front authenticates (AR-I8) is outside this rule**: its next request stands a new login
    session from the front's headers, so the front owns ending it for lack of use.
- **Why**: customers' security audits require that a login nobody uses is cut off, recommending ten minutes or less
  while letting each customer choose by its work and justify the choice to the inspector; so the time is the
  deployment's, not the product's. Five minutes is the floor because below it the warning interrupts a person still
  writing a question or reading an answer. A saved value waits for the next login because an open screen received
  its time when it was drawn: changing it underneath would end the login session without the warning that screen
  promised.

<!-- generated: spec-links — do not edit -->
- **Code**: `LoginSessionService#idleMinutes` · `SettingService#loginChangeNote` · `SettingService#requireLoginLimits` · `WebLoginSettingArea`
- **Tests**: `LoginSettingRangeTest`
<!-- /generated -->

#### AR-I28 · One account holds at most a deployment-set number of web UI login sessions; the newest pushes out the oldest
- **When**: a login session opens on the web UI
- **If all**:
  - the deployment set a concurrent login limit
  - the account already holds that many login sessions **or** more
- **Then**: end the account's oldest login sessions until, with the new one, it holds the limit. An ended browser is
  refused at its next request or chat message, and its screen says it was logged out because the account logged in
  elsewhere. Record each end as logout with Target `pushed_out` (AU-I8).
- **Otherwise**: end nothing.
- **Also**:
  - **What counts**: one login session per browser (tabs share one). Not counted: MCP, API Key and delegated auth,
    the UI check entry, and a deployment whose front authenticates (AR-I8).
  - **The count is the account's across every instance**, not each instance's memory (unlike AR-I4b).
  - **The limit is a deployment-wide setting**, 1 or more; empty means no limit. It is changed by the same people,
    in the same places and recorded the same way as the idle time (AR-I27). A lowered limit takes effect at the
    account's next login; it does not end login sessions already open.
  - A login session that has ended (logout, idle end, password change) stops counting. One whose browser closed
    without logout counts until its idle time passes.
- **Why**: customers' security audits require limiting how many sessions one user holds at once, so a shared or
  stolen password shows up as a push-out. The newest wins instead of the new login being refused because a browser
  closed without logout still counts until its idle end: refusing would lock the person out behind their own dead
  login session, with nothing to clear it. The UI check entry is excluded because agents testing a shared server
  enter under one account at once.

<!-- generated: spec-links — do not edit -->
- **Code**: `LoginSessionService#close` · `LoginSessionService#open` · `LoginSessionService#touch` · `UserController#me`
- **Tests**: `LoginSessionLimitTest` · `LoginSettingRangeTest`
<!-- /generated -->

#### AR-I29 · A deployment can turn password login off; then no person enters with a password, and the IdP is the door for people
- **Applies to**: every place a person presents a password to quvi-data: the web UI password login, signup with a
  Signup Code (AR-I9), the own password change and the forced change (AR-I11), an operator's password reset
  (PID-I23), and the second step of a password login (AR-I23)
- **If all**:
  - the deployment turned password login off (one deployment setting, on by default, read by quvi-data and web_quvi alike)
- **Then**: refuse every attempt **before** the password is checked, with its own answer (password login is turned
  off), distinct from bad credentials. quvi-data refuses even where web_quvi already hid or refused the entry, because
  every channel ends there. A refused login is recorded as a blocked login (AR-I4a) with that door's means
  (`password`, `second-factor`) and that reason; it neither counts toward the per-id pause nor waits on it
  (AR-I4b).
- **Otherwise**: each door works by its own rule.
- **Also**:
  - **What stays open**: IdP login (OIDC, front authentication AR-I8), the MCP access token (AR-C14), API Key calls
    with `X-Quvi-User-Id` (AR-C18), link entry (AR-I15, its own switches) and the UI check entry (AR-I26); none checks
    a person's password. A deployment that wants every person to come only through the IdP turns link entry off too.
  - **Accounts are born with no usable password** and no mark (PID-I23, PID-I39), and signup is closed.
  - **Existing accounts are untouched**: one whose ID matches no IdP email simply cannot log in, and an Access Admin
    deletes or tidies it. Nothing is converted, so turning the setting back on brings every password back as it was.
  - **web_quvi refuses to start** while password login is off and no IdP door for people is configured (today: OIDC,
    which needs its issuer, client id and client secret all set). The error names the settings that are missing,
    never a secret's value.
  - **The way back is the setting.** Whether the issuer answers is learnt only when someone logs in, so start-up
    cannot check it; a deployment whose IdP cannot be reached turns the setting back on and restarts. There is no
    emergency password account.
  - Screens follow it: the login screen has no form and no signup link, and its SSO buttons are its primary buttons;
    the console offers no password field, reset or change.
- **Why**: gathering people's login in one IdP leaves leaving and permissions to the IdP alone. Every password door
  left open is a second door the IdP's off-boarding does not close, so the setting closes
  them all at once rather than one switch per door. Refusing before the check keeps a closed door from telling
  whether a password is right, and not counting keeps it from pausing an id that the IdP would let in. Starting
  with no IdP door would leave a deployment nobody can enter, found only when someone tries. The setting is named
  for what it closes, not "IdP only", because people already enter by more doors than password and IdP (link entry,
  front authentication, the UI check entry) and more IdP doors may come.
- **Not covered**: the setting is read at start-up; a change takes effect when both services restart. A
  deployment that sets it differently for the two services gets screens that offer what quvi-data refuses.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuthService#login` · `PasswordLogin#requireEnabled` · `SecondFactorController` · `UsersSettingArea` · `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginTerms.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java`
- **Tests**: `PasswordLoginOffRefusesEveryPasswordDoorBeforeTheCheckTest`
<!-- /generated -->

## 4. Contracts

#### AR-C1 · Every endpoint belongs explicitly to one class of AR-I1
- **Applies to**: every endpoint. In AR-C1 to AR-C15, "everyone" is every signed-in person and "operator" is
  Universe Admin or System Admin (the floors of §2).
- **Rule**: a new endpoint is marked into exactly one class below by a matcher or a service branch. A matcher
  names every role it admits, or one of the two derived authorities (AR-I1); roles do not nest. Users, roles and the like:

| Surface | Who |
|---|---|
| `GET /users/list` | operator or Access Admin; a Universe Admin gets only its Universe |
| `GET /roles` (roles and headcounts) | anyone with a role |
| `GET /api/auth/ui-probe-accounts` (the accounts the UI check entry would open, listed for web_quvi's `/ui-probe-accounts`, AR-I26) | API Key auth only, no actor; the key holder is the whole boundary, as for account state |
| `GET /api/auth/login-idle-time` (the idle time the next web UI login takes, AR-I27), `POST /api/auth/login-session` and `POST /api/auth/login-session/end` (the login sessions AR-I28 counts) | API Key auth only, no actor: the front opens and ends login sessions before and after anyone stands; the key holder is the whole boundary, as for account state |
| `/users/me/*` | everyone, oneself only |
| chat UI (browser channel on): `/chat/**`, `/api/settings`, `/api/uploads/**` | everyone, so operators use chat too |
| Audit Log read (`GET /audit-log`) | operator, Auditor, Access Admin |
| inquiry purpose: reading the own Universe's list and choosing (`GET /inquiry-purpose`, `POST /inquiry-purpose/choices`) | everyone |
| inquiry purpose: listing and declaring one's own undeclared inquiries (`GET /inquiry-purpose/undeclared`, `POST /inquiry-purpose/declarations`) | everyone, their own only |
| inquiry purpose: settings write (`POST /inquiry-purpose/settings`) | operator |
| inquiry purpose: settings and record read (`GET /inquiry-purpose/settings`, `/choices`, `/questions`, `/inquiries`, `/undeclared-record`, `/export`) | operator or Auditor, the Universe they stand in |

  - Creating or changing an account, a role, an IdP role mapping, a Custom Role or a Signup Code has no endpoint here
    (AR-I30).
  - A user response carries roles only as the grants themselves (role and
    source) and the login response carries none: no field derived from roles travels, so no screen judges by a
    second copy that can drift from them.
- **Why**: a new endpoint states its axis (AR-I1); naming the roles it admits keeps each matcher one line and
  leaves no derived name to drift from the roles.

<!-- generated: spec-links — do not edit -->
- **Code**: `RoleController` · `UserController` · `quvi-data/src/main/java/com/daquv/quvi/config/security/SecurityConfig.java`
- **Tests**: none
<!-- /generated -->

#### AR-C3 · The signup wire takes ID, name, password and a Signup Code, nothing more
- **When**: a signup is submitted to quring (PID-I8), with no authentication: the person does not exist yet
- **If all**:
  - the Signup Code is valid (not expired, revoked or used up)
- **Then**: create the account; the Signup Code decides its role set and Universe (AR-I9, AR-I10)
- **Otherwise**: refuse, without telling which state the code is in
- **Also**: the request carries neither role nor Universe. **A Signup Code is always on this wire**: signups
  without one, and signups on deployments with signup off, are refused at the web edge and never get here. While
  password login is off this wire refuses too, before the code is looked at (AR-I29).
- **Why**: reasons split by code state would make this a surface asking whether a code string is valid.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/SignupCodes.java`
- **Tests**: none
<!-- /generated -->

#### AR-C4 · First-user setup (`/setup/**`) has the everyone floor and acts only on the caller
- **Applies to**: `/setup/**` (UNI-I13)
- **Rule**: everyone, no role floor. Every operation acts on the caller alone (no target-user
  argument), and a caller who already has a place, including one standing in the deployment's default Universe,
  is refused as "already standing". The table step writes main only while it is empty
  there (SV-I13), so a role-less person assigned to a running Universe cannot change main through this surface.
  **Re-coordinating needs a role**: changing the DB Source of an assigned Universe whose source already has
  coordinates (saving or testing) is Universe Admin or System Admin only. A role-less person does only the
  first assembly, which includes filling in a source left without coordinates.
  **The steps are the same for every role and hold only what a first question needs**: Universe and its DB
  Source → tables, with standard context missing from main restored on the way (SV-I13).
  Bringing people in (granting Universe Admin, issuing a Signup Code) is not a step; it stays with user
  administration (AR-I6, AR-I10). Progress is never stored: computed each time, order enforced, revisitable
  after the end.
  **There is no role-less lane**: a role-less person's place is received, not built (AR-I5), through a Signup
  Code or an operator's assignment, both on other people's surfaces. The everyone floor means this surface
  splits by *having a place*, not by role.
- **Why**: the operator floor would shut out exactly the users who need this surface. Setup is a gate in
  front of the user screen, so a step a question does not need would only keep a ready Universe waiting.

<!-- generated: spec-links — do not edit -->
- **Code**: `SetupController` · `SetupService#connectDataSource` · `SetupService#stateOf` · `SetupService#testDataSource` · `UniverseCrudService#createForFirstUser`
- **Tests**: `SetupDeploymentDefaultUniverseTest` · `SetupOnlyBeforeFirstWriteTest` · `SetupRecoordinateNeedsRoleTest`
<!-- /generated -->

#### AR-C5 · Admin UI screens, Issues and the Semantic Layer open by role lists
- **Applies to**: web_quvi admin part screens, `/issues/**`, `/semantic-layer/**`
- **Rule**:
  - **Each operating screen has the roles that open it, and the screen URL's door, the API it calls and whether it
    is offered come from that one list**, so visible, enterable and loadable never differ. The console conversation screen opens to
    curation readers and Access Admin (MSF-I15). The curation screens — Semantic Layer (its Documents included),
    Version, Agent (Decision Training included: it calls the same door), Code Mapping, Trace (and its
    Statistics), Eval, Suggestions, Column Label, Inbox (Issues) — open to curation readers. Others: Audit Log (operators, Auditor, Access Admin), the inquiry purpose record (operators,
    Auditor), Resources Version (operators, Access Admin, Auditor), Prospector (operators and Auditor, who sees only
    its Detections and Scope: its reads and settings call the operator floor), Users (operators, Access Admin). API
    Key is System Admin only (the same door as its API). Every other admin screen and `/api/**` are the operator floor.
  - **An API several screens call opens to the union of their lists**, never to a separate floor such as "any
    role": the Universe list, list folders and the Semantic Layer API join the lists of every screen that loads them,
    and Starter Question authoring joins Universes and Starter Question review.
  - **Actions inside a screen**: a state-changing action (running a test, judging a Suggestion, handling an Issue,
    editing a Column Label) is shown to curators; a Version write (Document Query and entry, Eval Case, Semantic
    Layer definitions) to Semantic Layer levels. quvi-data judges again by role what one may do.
  - **Issue** (`issue.md`): quvi-data `/issues/**` reads and comments for curation readers and handles for curators; the
    Universe comes only from the caller's identity (requests carry none; another Universe's Issue answers as if
    absent), except that System Admin reads and handles every Universe's Issues (ISS-I1). A VOC is handled there
    too, as its VOC Issue. Access Admin does not see Issues.
  - **Semantic Layer**: `GET /semantic-layer/**` is for curation readers; other methods for curators. Writing
    definitions (Branch edits, Semantic Context included (ACC-C6), opening and closing Branches and Pull
    Requests, import) needs **Semantic Layer Editor**; judging a Pull Request, **Approver, or the Semantic Table
    Owner of a changed semantic table**; merge and revert, **Approver**, with the approval requirement (SV-I13);
    merging one's own Pull Request, and declining another's without merging it, Maintainer only. A Branch merge (`/{id}/merge`,
    `/{id}/partial-merge`) is a Maintainer opening a Pull Request and merging it in one step; anyone else is refused.
- **Why**: left to the operator floor of `/api/**`, a person with only a Semantic Layer level would open a screen
  whose data then answers 403; one list per screen keeps door, data and visibility from parting.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController` · `SlReviewService#recordDecline` · `SlReviewService#requireMergeable` · `SlVersionController`
- **Tests**: `AgentReadsAnswerCurationReadersTest`
<!-- /generated -->

#### AR-C6 · Operations on Universes themselves
- **Applies to**: `/universes/**`
- **Rule**:

| Surface | Who |
|---|---|
| `POST /universes` (assembly), `POST /universes/{id}/delete` (dissolution), `GET /universes/{id}/delete-preview` (its summary) | System Admin only |
| `POST /universes/{id}/assign` | operator or Access Admin; a Universe Admin also meets the Universe gate ("is target {id} the Universe I stand in", AR-I5). System Admin and Access Admin do not: assignment is an operation on the Universe itself (AR-I1); what has no bypass is a Universe's contents, so a System Admin still assigns itself there (switching) to edit them |
| `GET /universes`, `GET /universes/names`, `GET /universes/{id}/sources` | operator, Access Admin, Semantic Layer roles; the visible Universes are narrowed by role: System Admin and Access Admin all, others the one they stand in |
| `GET /universes/{id}/sl-governance`, `POST /universes/{id}/table-owners` (Semantic Table Owner) | read as the GETs above, write operator; both meet the Universe gate |

  - ⛔ Matcher order: the System Admin line comes **before** the operator line of `/universes/**`. First match
    wins; reversed, assembly and dissolution open to Universe Admins, and the regression answers 200 and is
    invisible on screen. It stays needed now that assignment has the operator floor: what blocks assignment is the Universe
    gate, not the matcher, and assembly and dissolution have no such gate.
- **Why**: unfiltered, the list and governance responses would themselves tell which customer Universes exist
  in this deployment.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlGovernanceController` · `UniverseController` · `UniverseCrudService#assign` · `quvi-data/src/main/java/com/daquv/quvi/config/security/SecurityConfig.java`
- **Tests**: `SecurityMatcherOrderTest` · `StarterQuestionAuthoringReadIsForCuratorsTest` · `UniverseSourcesControllerTest`
<!-- /generated -->

#### AR-C7 · Universe-axis surfaces carry the floor and the Universe gate, and both must pass
- **Applies to**: `/semantic-layer/**` (catalog, version, Semantic Context, retrieval tuning), `/api/eval/**`
  (case, run, result, history), `/introspection/**` (whether the target connection is bound to the caller's
  Universe), `/universes/{id}/sources`, `/document/**` (Documents; the Universe comes from identity, not the request)
- **Rule**: the floor asks "is this an operator", the gate (AR-I17) "is this its own Universe". Marked by a
  service branch, not a matcher: `/saved-sql/{id}/share`, `/unshare` and `/report/{id}/share`,
  `/unshare`. Both prefixes are personal surfaces with the everyone floor and only opening a share has the
  operator floor. The roles are read from the stored identity, not the request, and the Universe from the
  caller's identity, so both axes behave as in a matcher. `/unshare` is open to the owner too: taking down
  one's own asks no role; only taking down someone else's needs the operator floor.
- **Why**: splitting the matchers would pile exception lines on one prefix, the shape AR-C8 avoids.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportCrudService#unshare` · `SavedSqlService#unshare` · `UniverseScopeGuard` · `UniverseShareGate`
- **Tests**: `ReportSharingIntegrationTest` · `SavedSqlSharingIntegrationTest` · `UniverseScopeGuardCoverageTest`
<!-- /generated -->

#### AR-C8 · The own-Universe read surface (`/scope/**`) is the pure case of the Universe axis
- **Applies to**: quvi-data `/scope/**`, web_quvi `/api/scope/**`
- **Rule**: everyone, with a prefix and entry bundle apart from the write surfaces. The floor admits everyone
  and the Universe alone judges; the request has no place to carry a `universeId` (it comes from the
  caller's identity). Visible: the Semantic Layer catalog, Access Rule settings, version history, Branches, test
  results. **Not visible: real data rows**: that is
  data access, not catalog reading, and rows are governed by Access Rules. In a test result the text that quotes
  row values counts as rows too: the answer, the Result axis failure reason and the error, of each turn as well;
  the verdict, the SQL and the Time and Trajectory axis reasons stay visible. ⛔ No write goes under this prefix;
  writes stay on the original surfaces at the operator floor.
- **Why**: adding read exceptions line by line to one prefix would give **every future read endpoint the low
  floor automatically** (ADR 0119 D2).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#getResultDetail` · `ScopeEvalController` · `ScopeSemanticLayerController`
- **Tests**: `ScopeEvalResultsCarryNoRowsTest` · `ScopeSurfaceIsReadOnlyTest` · `SecurityMatcherOrderTest`
<!-- /generated -->

#### AR-C9 · Own-things surfaces have the everyone floor and no owner argument
- **Applies to**: web_quvi `/api/my/custom-context/**` and `/api/voc/mine/**`
- **Rule**: everyone. The target is always the caller, so **the path has no owner argument**;
  ownership is judged by core. ⛔ Never add an owner argument here.
- **Why**: there is no role to split by, and blocking would block people only from their own things. The
  moment an owner argument exists, the path reaches others' things.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AR-C10 · Announcement and Starter Question are read by all; Announcement is written by operators
- **Applies to**: Announcement and Starter Question endpoints
- **Rule**: reads are everyone. Announcement writes are the operator floor. Starter Question writes (adding, editing,
  ordering, taking down, deleting, the draw settings, harvesting, reviewing candidates) need Semantic Layer Editor,
  checked by quvi-data (SQ-I4). The read lines stand **before** the catch-all line folding `/api/**` to the operator floor;
  Announcement writes fall under that catch-all. Starter Question writes have their own line before it, and before
  quvi-data's operator line for `/universes/**`, that admits the Semantic Layer roles as well as operators.
- **Why**: ⛔ reversed, people who came to ask get 403 on both, which shows only as an empty screen. ⛔ Starter Question
  writes under the operator floor make the gate "operator and Semantic Layer Editor": a Semantic Layer Editor alone
  opens the review screen and every load and decision is refused.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/java/com/daquv/quvi/controller/AnnouncementController.java`
- **Tests**: none
<!-- /generated -->

#### AR-C12 · The Semantic Layer screen narrowed to a Universe has the operator floor
- **Applies to**: `/semantic-layer` (the screen)
- **Rule**: the operator floor. It once had the everyone floor. The read surface `/api/scope/**` stays at the
  everyone floor: a different place, used by the chat screen.
- **Why**: for a person who came to ask, the concept is abstracted away and its existence does not show, so the
  screen is closed, not hidden from a list (UX-I10).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AR-C14 · The MCP surface takes only a person's access token, at the everyone floor
- **Applies to**: `/mcp/data`, `/mcp`
- **Rule**: the matcher is permitAll and the controller guards itself. Identity is the OAuth access token a
  person consented to give the client, and `initialize` pins the token's person to the session. Delegation
  headers (API Key + `X-Quvi-User-Id`) are not accepted. **Everyone floor**, as for `/users/me/*`.
- **Why**: only registered users consent, so unregistered ids have no way in (MSF-ID1, MSF-ID3).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy` · `McpServerController`
- **Tests**: `McpServerDataPlaneBoundaryTest`
<!-- /generated -->

#### AR-C15 · Result files: the link points, the sign-in identifies
- **Applies to**: `/files/rows/{token}`, `/files/workspace/{token}`, `/files/notified/{token}`,
  `/custom-report/{id}/report.html`
- **Rule**:
  - The three links are **USER floor**: web_quvi sends a person without a session to the login screen and back,
    and relays the signed-in person to quvi-data. quvi-data checks the signature and expiry, and opens only the one target
    signed, as that person: a row file for a person of the answer's Universe with their own access (NR-C18), a
    workspace file for its owner only, a file sent with a Notification for a person of that Notification's Universe
    and only as it was sent (`notification.md`).
  - The report HTML path is delegated auth (`mcp_server_forward.md` §8.2); web_quvi leaves it open and quvi-data checks
    the key.
- **Also**: where quring-web answers these addresses, quring's sign-in cookie does not reach them (it stays under
  `/api`), so the address answers the link screen, which trades the person's access token for a ticket that lives a
  minute and returns to the same address with it. The ticket is a token quring-agent mints for that person for quvi-data's
  data surface (a registered server that trusts quring as its issuer, MSF-IA10); quring-web carries it to quvi-data as the
  person's own bearer and holds no key that can call as anyone. quvi-data takes it on these three addresses as it takes it
  on the data surface, and judges the link as that person. A person with no session signs in and returns to the link. What
  quvi-data refuses (a ticket it does not accept included) lands on `/link-unavailable` with the same four reasons. Where a
  deployment has web_quvi, web_quvi relays with the API key and the person's id as before.
- **Why**: a link that is its own permission opens the file to anyone it leaks to. With a sign-in in front, a link
  only names the target, and nobody gets more through it than they could query themselves (ADR cqq0mc).

<!-- generated: spec-links — do not edit -->
- **Code**: `DownloadLinkController` · `DownloadLinkSigner#verify` · `McpOAuthAuthenticationStrategy#authenticate` · `SecurityConfig`
- **Tests**: `DownloadLinkSignerTest` · `DownloadLinkWorkspaceFileTest` · `McpOAuthExternalTokenAuthenticationTest`
<!-- /generated -->

#### AR-C16 · One password check and one role lookup serve every door of quvi-data
- **Applies to**: every password check and every user metadata (role) lookup
- **Rule**: quvi-data's doors share them, over the accounts and roles quring wrote (AR-I30). Its one password check serves the web UI; the other entries name a
  person without a password and look them up here:
  1. **web UI**: user login is relayed to quvi-data `/auth/login`; an external system in between (web_quvi and
     others) keeps no password check or user table of its own. The operator console rides this entry (web
     session), not a branch of its own.
  2. **MCP**: no password; the client carries an access token (AR-C14).
  3. **system calls (REST)**: delegated auth (AR-C18).
- **Why**: without one source of user truth, password policy, role changes and account invalidation drift per
  channel; every channel and external system takes quvi-data's user decisions.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuthController#login` · `AuthService#login`
- **Tests**: `McpServerBoundaryTest`
<!-- /generated -->

#### AR-C17 · API Key channel check
- **Applies to**: an API Key presented on REST
- **Evaluation**: first matching row, top to bottom

| # | Condition | authenticate | warn |
|---|---|---|---|
| 1 | no ACTIVE row matches (a REVOKED row is not found) | no | — |
| 2 | the key is in V2 key format **and** Ed25519 acceptance is off | no | — |
| 3 | the key is in V3 key format **and** its exp is 0 | no | — |
| 4 | the signature recomputed over the key's payload (V2: Ed25519 over `v2:{uuid}:{exp}:{installationId}`; V3: ML-DSA-65 over `v3:{alg}:{uuid}:{exp}`) does not match the key's sig **or** cannot be checked on this deployment, **or** the signed exp has passed | no | — |
| 5 | otherwise | yes | yes, if the stored expiry is past (a display mismatch), never refusing |

- **Also**: the signature step doubles as the expiry gate, since the signature locks exp. **The stored expiry is
  never a reason to refuse**: tampering in either direction leaves the effective expiry unchanged (AR-I4).
  installationId is in the recomputed payload but never compared on its own (V2 key format).
  A V3 key cannot be checked when the Java runtime lacks ML-DSA or the build carries no ML-DSA-65 public key.
  With Ed25519 acceptance off on such a deployment no key can pass, so **startup is refused** instead of a
  deployment that rejects every key.
- **Why**: the signature is the only mechanism against store tampering (AR-I3), so the stored expiry, which a DBA
  can edit, is never a gate (AR-I4); the warning only catches operating mistakes. Ed25519 is a 256-bit curve a
  quantum attacker breaks, so new keys are ML-DSA-65. V2 stays accepted by default because a forged signature
  alone admits nobody (row 1 still needs a stored ACTIVE row), while refusing V2 at upgrade would cut every
  deployment's keys at once, the key web_quvi uses toward quvi-data included.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy#authenticate` · `ApiKeyGuard#verify` · `SignedKeyVerifier#verify`
- **Tests**: `ApiKeyGuardTest` · `SignedKeyVerifierTest`
<!-- /generated -->

#### AR-C18 · API Key + `X-Quvi-User-Id` delegation (REST only)
- **Applies to**: REST calls authenticated by API Key
- **Rule**: `X-Quvi-User-Id` names the acting user, and the call's permission context is that user's roles and
  the Universe they use. No user is bound to the key, not even in storage; the same key may act as a different
  user on each call, and a key's identity is traced only by its name. MCP does not use this header: it takes only the access
  token (AR-C14).
- **Why**: system-to-system delegation names on every call whose permissions it acts with. The key alone never
  gives a role: only a header naming a System Admin reaches System Admin endpoints, so this one header blocks escalation
  without classifying keys.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKey` · `ApiKeyAuthenticationStrategy#authenticate` · `UserRoleService#detailsOf`
- **Tests**: `ApiKeyAuthenticationStrategyTest`
<!-- /generated -->

#### AR-C19 · An operator never switches into another user's context
- **Applies to**: every Universe Admin or System Admin action
- **Rule**: an operator always acts in its own permission context. No surface picks another user to touch their
  settings, prompts or Semantic Layer, and no header or screen carries such a choice. Moving between Universes
  goes through assignment (AR-I5).
- **Why**: such a surface needs both a guard against cross-Universe leaks and a precedence between the same
  value coming from request and session; it is rarely used, so it costs more than it gives.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### AR-A1 · API Key expiry and integrity use the signature; revocation uses status
- **Applies to**: the two dimensions of AR-I4
- **Rule**: scheduled expiry (`exp` plus signature) is the supplier boundary's guarantee, out of even a DBA's
  reach; revocation (status) is the customer System Admin's operating decision, made by changing a stored value. The
  shadow: a DBA reviving `REVOKED → ACTIVE` is outside signature protection (§6).
- **Why**: the two decisions differ in who and when: expiry is fixed at issue (offline signature), revocation
  decided by the System Admin in operation (DB change). One mechanism would need the System Admin to hold the
  private key
  (breaking supplier control) or every revocation to go through the supplier (unworkable).

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKey#revoke` · `ApiKeyRepository#findByKeyHashAndStatus` · `ApiKeyService#revoke` · `SignedKeyVerifier#verify`
- **Tests**: `ApiKeyGuardTest` · `McpServerBoundaryTest` · `SignedKeyVerifierTest`
<!-- /generated -->

#### AR-A3 · quvi-data uses no CSRF token; session-cookie writes are judged by their origin
- **When**: a write request authenticated by session cookie
- **If all**:
  - it carries an origin header
- **Then**: allow it only if the origin is on the CORS allow list or is quvi-data itself
- **Otherwise**: no judgment (server-to-server, CLI). API Key calls are not judged either.
- **Why**: most callers are API clients that cannot keep a token, so a token would break them; CORS allows
  credentials, so a browser screen on an allowed origin can hold a quvi-data session. A browser's writes always carry
  an origin header (ADR k8c3rt).

<!-- generated: spec-links — do not edit -->
- **Code**: `SecurityConfig#filterChain` · `SessionWriteOriginFilter`
- **Tests**: `SessionWriteOriginFilterTest`
<!-- /generated -->

#### AR-A4 · On REST, people enter by session and systems by API Key
- **Applies to**: REST entry
- **Rule**: people (web UI login → session cookie) and systems (API Key + `X-Quvi-User-Id`) use different
  mechanisms, which coexist under one endpoint matcher.
- **Why**: the mechanism fits the caller: people have passwords and systems cannot. A password cannot be forced
  on system calls, and forcing people to hold keys (there is no SaaS model) is operating friction.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy` · `QuviAuthenticationFilter` · `SessionAuthenticationStrategy`
- **Tests**: `ApiKeyAuthenticationStrategyTest`
<!-- /generated -->

#### AR-A5 · No per-resource "may reach" check: the Universe is derived, not checked
- **Applies to**: which Universe a user reaches
- **Rule**: it is set by the user's one setting, a degree of freedom of zero, so nothing remains to check: no
  access check before running a query, no person↔Universe grant table.
- **Why**: a check on a zero-freedom axis is code that always passes and gives the illusion of safety just by
  existing. The day one person must reach several Universes, the relation and the check come in together.

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService#universeIdOf` · `quvi-data/src/main/resources/db/changelog/v2.9.6/005-drop-tenant-and-access.xml`
- **Tests**: none
<!-- /generated -->

#### AR-A6 · A curation reader is isolated by Universe, a person without one by `userId`
- **Applies to**: lookups of User lists, history and VOC
- **Rule**: a Universe Admin's User lists, and every curation reader's history (others' turns in Trace, their results)
  and VOC, are isolated to its own Universe; a person holding no curation role is isolated by `userId` (AR-I5).
  System Admin reads every Universe only for User lists and for a VOC read as its VOC Issue (ISS-I1); Trace history and
  results follow the Universe a System Admin stands in, with no bypass (AR-I1, TR-I16). A reporter reads their own VOCs
  by `userId` (VOC-C9).
- **Why**: a Universe Admin is an operator, so Universe isolation matches its permission boundary. Such a person's stored
  results are isolated by Semantic Layer Version (Universe); applying Universe isolation twice would miss the
  intent.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService` · `TraceReadService` · `UserService#listUsers`
- **Tests**: `ChatVocWithdrawOwnershipTest` · `TraceReadServiceAccessTest` · `UserServiceTest`
<!-- /generated -->

#### AR-A7 · A delegated actor with no User becomes a non-persistent User with no role
- **When**: delegated auth names an `X-Quvi-User-Id` with no User in the store
- **If all**:
  - an operator set a default Universe for the deployment (UNI-I11)
- **Then**: authenticate as a non-persistent User (no role, memory only) in the security context
- **Otherwise**: refuse; authentication fails
- **See**: AR-I16 (a blocked id is never stood)
- **Also**: it serves system delegation where registering users in advance is a burden, such as web_quvi's chat
  part delegating a chat session ID as the acting user. Which mode applies is an operating config choice. **The
  key holder answers for the namespace**: the system holding the API Key (web_quvi's chat part and others) uses
  ids that do not collide with registered userIds (a chat session UUID); quvi-data does not enforce it. The key,
  issued by the System Admin or the supplier, is inside the trust boundary, so the holder's id hygiene is trusted.
- **Why**: it avoids creating a User record in advance for every chat session or anonymous chatter on a B2B
  single site. An unregistered actor can query with no setup because settings attach to the Universe, not the
  person (UNI-I9). No escalation: the virtual User is always forced to the least permission (no role), which
  reaches only the data surface and `/users/me/*` (404 anyway, with no user record).

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy#authenticate` · `SettingService#effectiveUniverseId` · `VirtualCustomer`
- **Tests**: `ApiKeyAuthenticationStrategyTest`
<!-- /generated -->

#### AR-A8 · API Keys and Users both have expiry and revocation, owned and undone differently
- **Applies to**: the lifecycle of API Keys, Users and Signup Codes
- **Rule**: an API Key is *issued across* the supplier–customer boundary, so its expiry is the supplier's signed
  exp and its revocation a terminal status the customer's System Admin sets (AR-I4); neither is undone in the app.
  A User is the customer's own resource, so its expiry and revocation are **the Access Admin's, and both are
  undone in the app**: the expiry moves or clears, and revocation restores (AR-I24). Deletion stays the terminal
  end of a User (AR-I16). Forced change (AR-I11) is a separate, *before-entry* mark that clears itself when the
  password changes; it is not a way to switch accounts off. A Signup Code's own expiry and revocation (AR-I10)
  remain its lifecycle and never touch accounts already standing with it; the account expiry a code carries is
  copied onto each account at birth and from then on is that account's.
- **Why**: who may undo an end follows who owns the thing. A key's end protects the supplier boundary, so nobody
  inside the customer's app may lift it; an account's end is the customer's own decision about its own people,
  so the same person who set it may lift it. Accounts were once deletion-only because quvi served only the
  customer's own operators; accounts for people outside the customer's staff need an end that keeps their data,
  and deletion cannot be that end.

<!-- generated: spec-links — do not edit -->
- **Code**: `User#isUsableAt` · `quvi-agent/src/main/java/com/daquv/quviagent/account/People.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Signing key rotation procedure**: generating a new keypair, shipping the public key in the quvi-data
  image, the schedule for reissuing every key, and when each deployment turns Ed25519 acceptance off. This spec
  covers only the single ownership (the supplier, Daquv) and where key format and signature checks apply
  (AR-I3, AR-C17).
- **Separation of duties inside the customer when status is revived**: a DBA's UPDATE restoring a key the
  System Admin revoked to ACTIVE belongs to the customer's internal permission policy (DB access separation, its own
  audit), outside the supplier boundary's integrity guarantee (the signature). See AR-I4, AR-A1.
- **Auth events beyond login**: login success and failure are in the change records (AR-I4a, AU-I8); how far
  other auth events go (API Key use beyond updating Last Used) is not decided here.
- **MCP session end and cleanup**: server-side state cleanup on disconnect is infra; this spec covers
  entry auth only.
- **The detailed auth flow of web_quvi's admin part calling quvi-data**: the concrete flow of the channel it uses
  (session delegation or API Key) is verified separately.
- **web_quvi chat part's own session lifecycle**: its auth filter and session management. Only the delegation
  contract with quvi-data is here (AR-C16), and how long a web UI login session lasts and how many one account holds
  (AR-I27, AR-I28).
- **Multi-step approval of permission changes**: an operating policy. The record of who changed what when is
  Users Version's (AR-I14); the paths by which accounts are born (AR-I9, AR-I10) are this spec's.

## Appendix

### Open questions

- **Deployments that set the Tool Policy default to "refuse"**: an operator can change it, but then every tool of
  a new MCP Server is blocked the moment it appears, and nothing tells such a deployment that a new tool has
  appeared.
- **Session end and cleanup**: what the server cleans up when an MCP connection ends.
- **Responding to failed logins**: failures are recorded (AR-I4a) and one id is paused after repeated failures
  (AR-I4b). Whether the pause should be shared across instances, and whether API Key use is kept beyond Last
  Used, are decided in the same place.
- **The concurrent login limit beyond the web UI**: MCP connections do not count toward AR-I28. Whether a customer's
  audit expects them to is decided on seeing a case that asks.
- **How Signup Codes are delivered**: the product sends no mail, so an operator copies a code when it is issued
  and hands it over by its own means. That fits air-gap deployments; whether others will want sending is
  decided on seeing real cases.
