# Secret at-rest handling — Business Intent

> ID prefix: SEC
> Related: ADR 0024 (the decision and its trade-offs), ADR 0013 (API Key model).

## 1. Purpose / Why

quvi-data stores secrets to reach outside systems: customer DB passwords, MCP
OAuth tokens and secrets, Webhook secret header values, BigQuery service account keys. Their protection used to follow when each
module was born, not a decision (only MCP was encrypted; DB passwords
were plaintext). A customer security audit (CISO, ISMS) asks less "do you encrypt?"
than "**do you handle secrets by one consistent criterion?**"; one encrypted corner reads as
security theater. This domain defines that criterion per secret (storage medium → threat → control),
and the code conforms to it. The criterion is uniform, not the mechanism. Encryption itself is a
feature a deployment turns on by injecting the key (SEC-I7): consistency means every DB-resident
secret shares one encryption path and one key switch, not that encryption is always on.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| encryption on | The master key is injected; DB-resident secrets are written encrypted. |
| encryption off | No master key; DB-resident secrets are written as plaintext (SEC-I7). |
| marked value | A stored value carrying an envelope marker, `QVS2:` (written today, with a key id) or `QVS1:` (read only, no key id): a ciphertext. |
| key id | The first 4 bytes of the SHA-256 of the key that sealed a `QVS2:` value, inside the envelope. It names the key without revealing it. |
| unmarked value | A stored value with no marker: plaintext. |

### Actions

| Action | Meaning |
|---|---|
| encrypt | Write a secret as a marked value under the master key, so the DB holds only ciphertext. |
| store plaintext | Write a secret as it is, unmarked (pass-through). |
| decrypt | Turn a marked value back into plaintext at the storage boundary. |
| tolerate | Read an unmarked value as legacy plaintext. |
| fail loud | Refuse the read with an error; never hand the value on as plaintext. |
| re-encrypt | Rewrite every DB-resident ciphertext under a new master key, once. |
| hash | Keep a one-way hash (SHA-256) instead of the value. |
| restrict read | Set a host file's owner and mode so only the named readers can read it. |
| start | The instance starts normally. |
| refuse startup | The instance does not start. |
| warn | Write a warning to the log. |
| open | Turn a sealed value into the password it holds, using the seal key. |
| refuse | Reject the call, change nothing, and give a reason that carries no value. |
| take by hand | The person types a secret themselves; it travels with their confirmation, together with the call it completes, never through an agent. |
| refuse as text | Refuse a call that carries a secret's value as an argument, without using the value. |

### Other terms

- **secret**: a credential whose leak lets a third party reach or impersonate another system. Only
  secrets quvi-data *stores* are covered.
- **app-level encryption**: the application, not the DBMS or disk, holds the key, so a live DBA
  SELECT, an SQLi read and a DB dump all see only ciphertext.
- **master key**: the key of quvi-data's app-level symmetric encryption (AES-256-GCM), injected as
  `QUVI_AT_REST_KEY` (property `quvi.security.at-rest-key`, base64, 32 bytes) (SEC-I4).
- **sealed value**: a password sealed by the deployment's sealing tool for one login of one database, as an armored age
  message (X25519, one recipient). It opens to `{"v":1,"slot":"<box>.<login>","password":"…"}`. It is not a secret: whoever
  holds it cannot read the password without the seal key. A Pipeline's source key is sealed in the same format, with the
  hosts it may be sent to beside it: `"hosts":["api.example.org", …]` (DP-I9).
- **seal key**: this QUVI's own X25519 private key for opening sealed values, injected as `QUVI_SEAL_KEY` (property
  `quvi.security.seal-key`; `quvi.security.seal-previous-keys` beside it while it changes). One pair per QUVI, separate from
  the master key. Its public half is what the sealing side seals to.
- **host = trust boundary**: quvi-data trusts whoever holds root on the host, not every host user. The
  line is drawn at root.
- **Threats**:
  - **T1** a DB dump leaks on its own (stolen backup, SQLi read, an over-privileged DBA sees a dump)
  - **T2** host compromise: **T2a** offline media theft (disk, snapshot, backup tape), **T2b** live root
  - **T3** an insider or DBA who sees the live DB with legitimate rights
  - **T4** theft of DB backup media

## 3. Invariants

#### SEC-I1 · DB-resident secrets share one app-level encryption path, switched on by the key
- **Applies to**: every DB-resident secret in SEC-C1 except the issued API Key and the Signup Code (SEC-A8)
- **If all**:
  - the master key is injected
- **Then**: encrypt
- **Otherwise**: store plaintext (SEC-I7)
- **Why**: with the key injected, an attacker who sees only the DB (T1, T3, T4) cannot reach the
  key, which sits in the host env. Disk encryption and TDE decrypt as values are read into memory,
  so they stop neither a live DBA SELECT nor an SQLi read: encryption, when on, must be app-level.
  Leaving the key off accepts T1, T3 and T4 in plaintext, and that choice is the deployment's.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSecretConverter` · `McpOAuthService#applyToken` · `RemoteMcpServerService` · `SecretCipher#encrypt`
- **Tests**: `DbSecretConverterIntegrationTest` · `McpUserGrantAccessTokenAtRestTest` · `SecretCipherKeyProvisioningTest`
<!-- /generated -->

#### SEC-I2 · Host-file secrets are not app-level encrypted
- **Applies to**: every host-file secret in SEC-C1 (BigQuery and Snowflake key files, and the secrets the host
  `.env` passes to the containers)
- **Rule**: disk encryption, file permissions (SEC-I5) and an explicitly accepted host = trust
  boundary. No app-level encryption.
- **Why**: the decryption key would live on the same host, so whoever breaks the host gets data and
  key together: theater. The air gap rules out keeping the key off-host.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService` · `JdbcDialectConfig#readSnowflakeKey`
- **Tests**: none
<!-- /generated -->

#### SEC-I3 · In scope: T1, T3, T4. Accepted residual: T2
- **Applies to**: every secret in SEC-C1
- **Rule**: controls are chosen to stop T1, T3 and T4. T2 (host compromise, live root included) is
  deliberately accepted.
- **Why**: the air gap makes an external KMS or Secret Manager unreachable at runtime, so key and
  data cannot be separated, and T2 defeats even the already-encrypted MCP secrets. A Secret Manager
  would still leave its bootstrap credential on the host, so T2b stays open.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSecretConverter` · `SecretCipher`
- **Tests**: none
<!-- /generated -->

#### SEC-I4 · There is one master key
- **Applies to**: every DB-resident secret
- **Rule**: all of them share the single master key, and `QUVI_AT_REST_KEY` is its only env name;
  there is no back-compat fallback to `QUVI_MCP_SECRET_KEY`.
- **Also**: the result file link and notification response link signing keys are derived from it,
  each with its own purpose label. A deployment with no key derives them from the MCP OAuth signing
  key kept in the DB instead, so a restart does not close the links it issued and every instance
  opens them.
- **Why**: one primitive and one key make the criterion consistent. Rotation has one key to change;
  while it runs, the old keys stay readable beside it (SEC-I6). `QUVI_MCP_SECRET_KEY` (the name ADR 0007 introduced for MCP) never held a value in any
  deployment. Both links stay open for 7 days, long enough that almost every deployment restarts in
  between, so a per-startup key would close them all.

<!-- generated: spec-links — do not edit -->
- **Code**: `DownloadLinkSigner#keyFrom` · `McpOAuthSigningKey` · `NotificationResponseLink#keyFrom` · `SecretCipher` · `quvi-data/src/main/resources/application.yml`
- **Tests**: `McpOAuthSigningKeyAcrossInstancesTest`
<!-- /generated -->

#### SEC-I5 · Host key files are read by a service and root only, never by named people
- **Applies to**: host files holding secrets: key files (the BigQuery SA file, the Snowflake key file, the
  Salesforce JWT private key) and the
  `.env` holding the master key and the seal key
- **If all**:
  - the file is read by the host's `docker compose` (the `.env`; the container receives the key only
    as an env var)
- **Then**: restrict read to {deployment account, root}: `chown <deployment account>`, `chmod 0600`
- **Otherwise**: restrict read to {service UID, root}: `chown <APP_UID>`, `chmod 0400` (the
  container appuser, UID 1000, reads key files)
- **Also**: no person gets standing direct read; people reach keys only through `sudo` (= root).
- **Why**: root can rewrite owner, group and sudoers, so per-person ACLs collapse before root, and
  a grant to one person widens the read surface, bypasses the sudo audit and must be revoked later.
  Who may become root is `/etc/sudoers`'s concern, not the key file's. Per-UID identification is
  already done by the file permission. The reader decides the owner.

<!-- generated: spec-links — do not edit -->
- **Code**: `.claude/skills/deploy-tuning/SKILL.md` · `quvi-data/Dockerfile`
- **Tests**: none
<!-- /generated -->

#### SEC-I6 · Rotating the master key is rolling: the new key seals, the old keys only open
- **Applies to**: changing the master key
- **Rule**: the new key goes to `QUVI_AT_REST_KEY` and the old ones to `QUVI_AT_REST_PREVIOUS_KEYS`
  (property `quvi.security.at-rest-previous-keys`, base64 32 bytes each, comma-separated).
  - Every value is sealed with the current key, as `QVS2:` carrying its key id.
  - A `QVS2:` value opens with the key its key id names, current or previous. A `QVS1:` value and an
    unmarked legacy ciphertext carry no key id, so they are tried with the current key, then each previous key.
  - A value written again without a new input (re-sealing) moves to the current key. A value that cannot be opened
    is left as it is, so saving another field never fails on it; reading it stays a fail loud.
  - A previous key leaves only when no value under its key id remains: every DB-resident secret of SEC-C1 under
    SEC-I1 (MCP, Webhook secret header values, DB Source passwords, the Notification mail password, MCP Event
    webhook subscription secrets, second factor secrets, the recovery code key) and the result values of Hide
    from everyone columns. Recovery codes are kept only as hashes and need nothing: their key is one of these
    stored secrets, never derived from the master key.
  - Previous keys without a current key refuse startup.
  Swapping the env alone, with no previous key, leaves every row under a key the deployment no longer holds, and
  reading it fails loudly: a marked value that fails to decrypt is a fail loud naming the key id it needs (the DB
  Source password path throws, with no plaintext fallback), never an old-key ciphertext passed on as a plaintext
  password.
- **Also**: a release that predates `QVS2:` reads it as a value it cannot open. Rolling back across this format
  fails loudly on every value written since.
- **See**: §6 (runbook)
- **Why**: a rotation that must rewrite every row at once is a flag day nobody schedules, so keys are never
  rotated. With the key id in the envelope, two keys coexist and the move happens as values are written again.
  Without the marker, old-key ciphertext and legacy plaintext are indistinguishable, which means silent damage
  or leaked ciphertext.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSecretConverter#convertToEntityAttribute` · `RecoveryCodeKey` · `SecretCipher#decrypt` · `SecretCipher#isCurrent` · `SecretCipher#reseal`
- **Tests**: `DbSecretConverterIntegrationTest` · `DbSourcePasswordResealTest` · `RecoveryCodeKeyTest` · `SecretCipherKeyRotationTest`
<!-- /generated -->

#### SEC-I7 · Without the master key, store plaintext and start, with a warning
- **When**: `QUVI_AT_REST_KEY` is not injected
- **Evaluation**: first matching row, top to bottom

| # | Condition | encrypt | start |
|---|---|---|---|
| 1 | `quvi.security.allow-insecure-fallback-key=true` (non-prod, test or demo) | yes, with the public fallback key | decide: yes even with a Hide from everyone column / no, row 2 applies too |
| 2 | a column's Masking is Hide from everyone | — | no: refuse startup (SEC-A4) |
| 3 | otherwise | no: store plaintext | yes, and warn |

- **Also**: once encryption was on, a marked value read without the key is a fail loud (a lost-key
  signal, SEC-I6).
- **Why**: at-rest encryption is a feature turned on by the key, not a requirement. Letting a
  deployment choose whether to take on key management and loss risk beats forcing encryption;
  earlier, a missing key refused prod startup. With no key the default is honest
  plaintext: encrypting under a key printed in public source is theater worse than plaintext, so it
  is never a silent default. The warning keeps a configuration mistake from being fully silent.

<!-- generated: spec-links — do not edit -->
- **Code**: `SecretCipher#decrypt` · `SecretCipher#resolveKey` · `SensitiveAtRestKeyGuard`
- **Tests**: `SecretCipherKeyProvisioningTest` · `SensitiveAtRestKeyGuardTest`
<!-- /generated -->

#### SEC-I8 · A secret typed for a confirmation card never passes through the agent
- **When**: a confirmation card changes a setting that holds a secret (UX-C3)
- **Rule**:
  - which fields hold secrets is the setting's own declaration, never the agent's: every field holding a SEC-C1 secret
    is declared one. Beyond the declaration, a value shaped like a secret — a long hexadecimal or random string, a
    known key prefix, a signed token, a private key, a URL or connection string carrying a password — is refused as
    text in any other field.
  - for a secret field the agent passes only that it is to be set. The person can see which secret fields the change sets
    and whether each is filled, never a value; the person takes it by hand, and nothing applies until every secret
    field is filled.
  - a secret field left out of a change keeps its stored value.
  - the value is in no conversation, card call, tool result, refusal (one that would echo it carries a marker in its
    place), Audit Log entry (AU-I7), log or stored browser state; it is stored as its screen stores it (SEC-I1). The
    agent learns that the card applied, nothing of the value.
  - a channel whose client would carry the value (the MCP forward surface) never carries it: the card opens for the
    person as a QUVI page the client only links to, and the person types the value there (MSF-C9). A client that
    cannot open one gets no card, and nothing is written.
  - a value the agent did pass for a secret field is refused as text, and the refusal tells the agent to tell the
    person to treat it as exposed.
  - a setting may take values nobody types only encrypted to this deployment's own key, from a source its own spec
    names (RD-I31, PID-I36, and any secret field of quring's settings, AGH-I35); the agent passes an id of the text,
    and the card says where it was read.
- **See**: SEC-C1 · SEC-I1 · AU-I7 · UX-C3 · MSF-C9 · RD-I31 · PID-I36 · AGH-I35
- **Why**: a value in a conversation stays in its history and the model's context and goes to the LLM provider, and the
  agent does not need to know a secret to set one. A client on MCP is a third party, so it is handed a link, never the
  value; refusing the secret there instead left every registration that needs one half done
  (ADR [qab9fz](../adr/qab9fz-on-mcp-a-secret-card-opens-as-a-quvi-page-the-client-links-to.md)). A declaration alone
  misses a field a later change adds, and the shape rule alone misses what it does not recognise; the declaration is
  the floor and the shape catches the rest.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConfirmCardApplyService#apply` · `SecretValues` · `SettingAreaEdit`
- **Tests**: `McpSecretCardDoorFiltersTest` · `McpSecretCardTest` · `McpSecretCardTokenDoorTest` · `SettingAreaCardTest`
<!-- /generated -->


#### SEC-I9 · A secret a confirmation card issues is shown to the person only
- **When**: confirming a card issues a secret, such as an API Key
- **Rule**:
  - the issued value is shown once, to the person who confirmed, on the card, as its screen shows it once.
  - a card of quring says, in the person's screen language, before the press and beside the value: what the value is, whom or where it goes to, that it is not stored and so not shown again, and how to get a new one when it is lost. Beside the value stands a button that copies it.
  - it is in no conversation, card call, tool result, refusal, Audit Log entry (AU-I7), log or stored browser state.
    The agent learns that the card applied and what identifies the secret afterwards (its prefix or row, SEC-A8), never the value.
  - a channel whose client would carry the value (the MCP forward surface) never carries it: the card opens for the
    person as a QUVI page the client only links to, and the issued value is shown on that page (MSF-C9). A client that
    cannot open one gets no card, and nothing is issued.
- **See**: SEC-I8 · SEC-A8 · UX-I20 · MSF-C9
- **Why**: the reverse of SEC-I8. The screen returns an issued value in the response that made it, and on a card that
  response is what the agent reads, so the value would stay in the conversation's history and go to the LLM provider.
  The person needs the value; the agent needs only to know the operation happened (ADR pcz014).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/IssuedWords.java` · `quvi-web/frontend/src/session/IssuedValues.tsx`
- **Tests**: `ApiKeysSettingAreaTest` · `IssuedSecretReachesOnlyTheCardTest` · `McpSecretCardTest` · `McpSecretCardTokenDoorTest`
<!-- /generated -->

#### SEC-I10 · A sealed value stands in for a typed password, so no person carries it
- **When**: a DB Source's password field receives a sealed value instead of a value a person types
- **If all**:
  - the deployment holds a seal key
  - the value opens with it (the previous seal keys count) and holds version 1 of the sealed format
  - the last segment of its slot is the DB Source's user name
- **Then**: open it; the password is then stored as a typed one is (SEC-I1), and the sealed value itself never is
- **Otherwise**: refuse
- **Also**:
  - a sealed value is not a secret, so it may be a tool argument and a card value; the card shows its size, never the
    password. The press and the System Admin of DB-C9 are still required.
  - only a field that declares it takes a sealed value; in any other field it is refused as text (SEC-I8).
  - a new sealed value in the same field changes the password, as typing one does (DB-C2).
  - the Audit Log line says the password came sealed, with the slot, and never a value (AU-I7).
  - without a seal key the field takes typed values only.
  - a DB Source's password is bound by its slot's login and does not read `hosts`. A Pipeline's source key takes a sealed
    value in the same format, opened with the same seal key and bound to the hosts it lists (DP-I9).
- **See**: SEC-I1 · SEC-I8 · DB-C9 · AU-I7 · DP-I9
- **Why**: the store that holds the fleet's database passwords seals each for one login. A person who read one and typed
  it in would carry the password, which the company's rule on who holds database passwords forbids. age has no
  associated data, so the slot rides inside the seal and is checked against the account it is pasted onto: a value sealed
  for another login cannot be applied by mistake.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgeMessage#decrypt` · `DbSourcesSettingArea#password` · `DbSourcesSettingArea#sealedChange` · `SealedPasswordOpener#open` · `SettingAreaEdit#checkFields`
- **Tests**: `DbSourcesSettingAreaTest` · `SealedPasswordOpenerTest`
<!-- /generated -->

## 4. Contracts — the per-secret decision table

#### SEC-C1 · Each secret's storage, control and threats
- **Applies to**: every secret quvi-data stores; this table is the deliverable for customer audits
- **Rule**:

| Secret | Stored in | Control | Stops | Accepted (residual) |
|---|---|---|---|---|
| MCP OAuth secret | DB (user grant, MCP Server) | app-level encryption with the key, else plaintext (SEC-I1) | T1·T3·T4 with the key | T2 (+T1·T3·T4 without it) |
| Webhook secret header value | DB (text store, beside the Webhook's MCP Server Version) | same, encrypted on write | same | same |
| **DB Source password** | DB (DB Source) | same, converted on write | same | same |
| Pipeline source key | DB (Pipeline) | same, converted on write (DP-I9) | same | same |
| Notification mail (SMTP relay) password | DB (the deployment-wide settings row, the saved SMTP settings); with nothing saved there, the host `.env` value, which follows the host `.env` regime below (SEC-I2) | same, encrypted on write | same | same |
| MCP Event webhook subscription signing secret | DB (text store, the subscription) | same, encrypted on write | same | same |
| second factor secret (time-based codes) | DB (the account's second factor) | same, encrypted on write (verifying a code needs the secret back, so it cannot be hashed) | same | same |
| recovery code key (the key second factor recovery codes are hashed under, and the keys codes issued before it existed were hashed under, taken once) | DB (deployment secret table, one per deployment) | same, encrypted on write; a key stored while encryption was off is encrypted once the key is injected | same | same |
| MCP OAuth signing key (signs MCP access and refresh tokens and second factor tickets; with no master key, the result file and notification response link keys are derived from it) | DB (deployment secret table, one per deployment) only while the master key is absent; with the key it is derived from the key and not stored (SEC-I4) | with the key, nothing to protect at rest; else plaintext (SEC-I1) | T1·T3·T4 with the key | T2 (+T1·T3·T4 without it) |
| BigQuery service account key | host file (the DB holds only its path) | same | same | T2b |
| Snowflake key file (`account`·`user`·`password`) | host file (the DB holds only its path) | same | same | T2b |
| Salesforce JWT bearer private key | host file (the DB holds only its path) | same | same | T2b |
| **Result values of Hide from everyone columns** (result rows, answer sentences, node state) | DB (text store) | app-level encryption; with no key, startup is refused (DM-I7) | T1·T3·T4 | T2 |
| master key | host `.env` → container env var at runtime | disk encryption + `chmod 0600`·`chown <deployment account>` + host = trust boundary | T2a + reads by non-root host principals | T2b + container env (`/proc`) |
| seal key (opens sealed DB Source passwords, SEC-I10) | host `.env` → container env var at runtime | same as the master key | same | same |
| quvi-data's own DB password | host `.env` → container env var at runtime | same as the master key | same | same |
| first System Admin password (made once at startup when there is no Access Admin) | host `.env` → container env var at runtime | same as the master key | same | same |
| issued API Key registered at startup | host `.env` → container env var at runtime; once registered, the DB holds it as the issued API Key row below | same as the master key | same | same |
| OIDC login (SSO) client secret (web_quvi) | host `.env` → container env var at runtime | same as the master key | same | same |
| deployment approval endpoint signing secret (signs what quvi-data forwards and verifies what comes back) | host `.env` → container env var at runtime | same as the master key | same | same |
| **issued API Key** (signed bearer token) | DB | one-way hash (SHA-256) + the first 12 characters to tell keys apart; the full key is not stored (SEC-A8) | T1·T3·T4 | T2 (a hash needs no key; live root can intercept the token at auth time = T2b) |
| **Signup Code** (issued and redeemed by quring, AR-I30; admits whoever signs up with it with its role set) | DB (Signup Code) | one-way hash (SHA-256); nothing of the code is stored, and a code is told apart by its row, not by any part of it (SEC-A8) | T1·T3·T4 | T2 (a hash needs no key; live root can intercept the code at signup = T2b) |
| Ed25519 *private* key for signing API Keys | Daquv internal asset, never on a customer host | not a quvi-data at-rest subject | — | — |
| Ed25519 *public* key for verifying API Keys | bundled in the quvi-data image | a public key is not a secret | — | — |

- **Why**: one criterion, stated once per secret.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSecretConverter` · `McpOAuthSigningKey` · `McpUserGrant` · `StoredValueCipher`
- **Tests**: `DbSecretConverterIntegrationTest`
<!-- /generated -->

#### SEC-C2 · Callers see plaintext
- **Applies to**: DB-resident secrets under SEC-I1
- **Rule**: callers and consumers pass and receive plaintext. Encryption and decryption happen
  transparently at the storage boundary. With encryption on, nothing written to the column is
  plaintext.
- **Why**: consumers never handle ciphertext.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSecretConverter` · `DbSourceService` · `McpOAuthService` · `NotificationMailSettings` · `SecretCipher#reseal` · `WebhookSecretStore`
- **Tests**: `DbSecretConverterIntegrationTest` · `McpUserGrantAccessTokenAtRestTest` · `PlaintextSecretSealedOnResaveTest`
<!-- /generated -->

#### SEC-C3 · Host-file controls are deployment controls
- **Applies to**: the host-file rows of SEC-C1
- **Rule**: they are deployment controls, not code output (`/deploy-tuning` skill §6). A container
  bind mount's `:ro` blocks only writes, so read protection (`0400`, `chown`) is set on the host.
- **Why**: only the deployment owns host files.

<!-- generated: spec-links — do not edit -->
- **Code**: `.claude/skills/deploy-tuning/SKILL.md`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries / exceptions (stopping false positives)

#### SEC-A1 · Encryption is a switch, and off is not theater
- **Applies to**: a deployment with encryption off
- **Rule**: §1's theater worry targets modules each doing their own thing, not a deployment that
  consistently chose off. One key turns every DB-resident secret on or off together
  (SEC-I1). Off is a stated deployment decision to accept T1, T3 and T4 in plaintext, and the
  warning keeps it from being silent (SEC-I7).
- **Why**: the criterion is uniform either way.

<!-- generated: spec-links — do not edit -->
- **Code**: `SecretCipher#isEnabled` · `SecretCipher#resolveKey` · `StoredValueCipher#keyPresent`
- **Tests**: `SecretCipherKeyProvisioningTest`
<!-- /generated -->

#### SEC-A2 · Only host-file secrets go unencrypted
- **Applies to**: host-file secrets next to encrypted DB-resident ones
- **Rule**: encrypting MCP secrets and DB Source passwords while the BigQuery SA key, the Snowflake key file and the host `.env` secrets stay plaintext is a decision,
  not an inconsistency (SEC-I2).
- **Why**: their medium is a host file, where encryption with a co-located key is theater.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService` · `JdbcDialectConfig#readSnowflakeKey`
- **Tests**: none
<!-- /generated -->

#### SEC-A3 · Plaintext and ciphertext values coexist in DB-resident secrets
- **Applies to**: reading any DB-resident secret of SEC-C1 under SEC-I1 other than the MCP OAuth secret
- **If all**:
  - the value is unmarked
- **Then**: tolerate it
- **Otherwise**: decrypt; a value that fails to decrypt is a fail loud (SEC-I6)
- **Also**: writes follow SEC-I1. Conversion is an operator re-saving the value (SEC-C2); the app
  never backfills, except the recovery code key (SEC-C1). This tolerance serves plaintext →
  ciphertext only; on master key rotation a marked value still fails loud, matching MCP in the
  dangerous case. The MCP OAuth secret was ciphertext from birth: decide: MCP has none / unmarked
  MCP values written with encryption off are tolerated too.
- **Why**: one key turns every DB-resident secret on together (SEC-A1), so each of them written
  while encryption was off has a plaintext past, and conversion is gradual. Refusing those values
  once the key is injected would stop the mail, the webhooks and second factor sign-in that worked
  the moment before.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSecretConverter#convertToDatabaseColumn` · `DbSecretConverter#convertToEntityAttribute` · `McpOAuthService#decryptSecret` · `SecretCipher#decrypt` · `SecretCipher#open`
- **Tests**: `DbSecretConverterIntegrationTest` · `SecretCipherKeyProvisioningTest`
<!-- /generated -->

#### SEC-A4 · A Hide from everyone column reverses SEC-I7: no key, no startup
- **Applies to**: a deployment where some column's Masking is Hide from everyone
- **Rule**: such a deployment refuses startup without the master key. The exception's source is
  DM-I7; key, path and rotation are this spec's, and no new key is made.
- **Why**: started that way, it would write result rows and answer sentences as plaintext while the
  operator believes they are hidden.

<!-- generated: spec-links — do not edit -->
- **Code**: `SecretCipher#resolveKey` · `SemanticColumnRepository#countSensitiveInLiveVersions` · `SensitiveAtRestKeyGuard#refuseToRunWithoutKey` · `StoredValueCipher#keyPresent`
- **Tests**: `SensitiveAtRestKeyGuardTest`
<!-- /generated -->

#### SEC-A5 · Host key files have no per-person read control
- **Applies to**: host key files
- **Rule**: deliberate (SEC-I5). People go only through sudo (= root), governed by `/etc/sudoers`.
- **Why**: per-person control collapses before root.

<!-- generated: spec-links — do not edit -->
- **Code**: `.claude/skills/deploy-tuning/SKILL.md` · `quvi-data/Dockerfile` · `quvi-data/entrypoint.sh`
- **Tests**: none
<!-- /generated -->

#### SEC-A6 · `.env` and key files share one regime but differ in owner
- **Applies to**: the `.env` holding the master key and the key files
- **Rule**: the reader decides the owner (SEC-I5). Disk encryption and file permissions stop T2a
  and non-root reads, not T2b, which is accepted (ADR 0024 §3).
- **Why**: `.env` is read by the host's `docker compose`, key files by the container appuser.

<!-- generated: spec-links — do not edit -->
- **Code**: `.claude/skills/deploy-tuning/SKILL.md` · `quvi-data/Dockerfile` · `quvi-data/entrypoint.sh`
- **Tests**: none
<!-- /generated -->

#### SEC-A7 · MCP encryption predates this criterion and already conforms
- **Applies to**: MCP secrets
- **Rule**: ADR 0007 fixed MCP encryption first, and this standard defined the criterion after it.
  MCP's control does not change.
- **Why**: it already matches SEC-C1.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthService#applyToken` · `McpOAuthService#resolveConsentTicket` · `McpOAuthSigningKey#derive` · `RemoteMcpServerService` · `SecretCipher`
- **Tests**: `McpOAuthConsentTicketForgeryTest` · `McpOAuthConsentTicketTest` · `SecretCipherTest`
<!-- /generated -->

#### SEC-A8 · The issued API Key and the Signup Code are hashed, not encrypted
- **Applies to**: the issued API Key and the Signup Code, both DB-resident secrets
- **Rule**: their control is hash, not SEC-I1. None is ever reversibly encrypted like a DB Source password.
  - issued API Key: only the hash and a 12-character prefix are stored. A row still holding plaintext from
    before is hashed, and its plaintext cleared, at startup or on that key's first call, whichever comes first.
  - Signup Code: only the hash is stored, nothing of the code beside it; the plaintext appears once, in the
    response that issued the code.
- **Also**: nothing stored of an issued API Key can be signature-checked again. The signature is checked
  when a key is registered and on every call that uses it, so a row written straight into the DB opens no door.
- **Why**: (1) each is looked up by equality, which GCM with a random IV cannot do. (2) Plaintext is
  never needed back (issuing an API Key is an offline signature and verification checks the incoming
  signature; a Signup Code is matched by hashing the incoming value; display shows the prefix, or for a Signup Code only its row), so a one-way hash works and is safer: keyless, a
  leaked DB cannot be replayed. (3) The API Key's Ed25519 signature stops forgery, not theft and replay; signing (provider trust boundary) and
  at-rest (confidentiality) are orthogonal.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKey#keyHash` · `ApiKeyHashMigration` · `ApiKeyLookup#findActive` · `ApiKeyResponse#preview`
- **Tests**: `ApiKeyHashStorageTest`
<!-- /generated -->

## 6. Out of scope

- **Choosing another cipher**: AES-256-GCM fits; algorithm and mode are not reopened.
- **In transit, TLS**: nginx's. This domain is at-rest only.
- **The API Key model** (issuing, signing, provider trust boundary): ADR 0013's. Here only how the
  value is stored (SEC-C1); building the hash changes the verification query and offline issuing,
  so it is an ADR 0013 follow-up.
- **Moving to an external KMS or Secret Manager**: impossible on the air-gap baseline (SEC-I3). A
  separate ADR if pursued.
- **The secret rotation runbook**: downstream once policy settles; it must keep SEC-I6
  (a previous key leaves only when no value under its key id remains) and the marker constraint (no env swap
  alone).

## Appendix

### Open questions

- **SEC-I7 row 1 — does the public fallback key count as a key for SEC-A4 (DM-I7)?** "yes": a
  fallback-key deployment with a Hide from everyone column starts; "no": it is refused. Today the
  code counts it as a key, so it starts.
- **SEC-A3 — does MCP tolerate unmarked values?** Every other DB-resident secret does, and MCP was
  ciphertext from birth, yet SEC-I1 and SEC-I7 write MCP secrets as plaintext with encryption off.
  "none": unmarked MCP values are not read as plaintext; "tolerated": they are. Today the code tolerates them while the key is absent.
