# Resources Version — Business Intent

> ID prefix: RV

## 1. Purpose / Why

Resources definitions (who stands in which Universe, whose approval changes a semantic table, whose rights a
query runs under in the customer DB, who may call which outside server and tool) bite operations the
moment they change. Audit asks less "who tried what" (Audit Log: a request line and its body's head)
than **"what was in force then"**, and a wrong change must be revertible; Resources Version keeps that
resulting state. It is not the Version axis: shared resources cannot be split by one Universe's
Version, and DB Sources or MCP Servers are not trialled per Branch. It needs records and reverts.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| live | The item's resource exists. |
| deleted | The resource was deleted; its history remains (RV-I5). |

### Actions

| Action | Meaning |
|---|---|
| record | Append one Resources Version: who, when, which item, before and after. |
| revert | Set one item to its shape in a past Resources Version. |
| show | Return Resources Versions: the list, one record, or the shape at a time. |

### Other terms

- **Resources Version**: one item's before and after shape, left by one change to a Resources definition.
- **Item**: the unit of revert, one resource (a DB Source, a Universe's Assignment Condition, …).

## 3. Invariants

#### RV-I1 · What is on this axis
- **Applies to**: definitions people edit that decide who reaches which data, tool or approval
- **Rule**: Universe (Assignment Condition, Semantic Table Owner, bound sources); DB Source (connection
  coordinates, dialect, transport, Execute as subject); MCP Server (server.json and connection fields,
  i.e. MCP Server Version, a Webhook's definition in its place; on/off); MCP Gateway (Tool Policy and its default; each Guardrail rule and each layer's Guardrail mode, GR-I6);
  API Key (issue, revoke);
  Pipeline (its definition and on/off, recorded and never reverted: a past definition is saved again, DP-C1);
  Request Attribute name mapping (each received name is one item).
- **Why**: they change answer scope or rights at once, yet cannot sit on a Version. Universe
  settings the Semantic Layer reads belong to SV-I1 only.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#versionState` · `McpServerVersionService#versionState` · `ToolPolicyService#recordChanges` · `VersionItemKind`
- **Tests**: `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### RV-I2 · One chain per deployment
- **Applies to**: every Resources Version
- **Rule**: one chain per deployment, one record per change.
- **Why**: changes made together (add a DB Source, assemble a Universe, change a Tool Policy) must sit
  together to answer "what was in force at T" once, not per resource.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService#record` · `TextStoreEntityType` · `VersionChain`
- **Tests**: `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### RV-I3 · Revert is per item
- **Applies to**: revert
- **Rule**: a revert sets one item and is recorded as a new Resources Version. Nothing reverts the
  whole deployment to a time.
- **Why**: on one chain, it would undo unrelated changes too.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointRestoreService#restore` · `CheckpointVersionService#restoring` · `ResourcesRestorer`
- **Tests**: `McpServerApprovalTest` · `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### RV-I4 · Secrets are recorded only as changed
- **Applies to**: DB passwords, OAuth client secrets, Webhook secret header values, API key values, Pipeline source keys
- **Rule**: a Resources Version holds only that the value changed. A revert never sets a secret back.
- **Why**: copies in history would be a second place guarding secrets (`secret_at_rest.md`), and a
  replaced credential is usually revoked, so the old value kills the connection.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyService#versionState` · `DbSourceService#updateConnection` · `McpServerVersionService#setOauthClientSecret` · `ResourcesRestorer#restoreDbSource`
- **Tests**: `ResourcesAndUsersVersionTest` · `SettingAreaResourcesVersionTest`
<!-- /generated -->

#### RV-I5 · Deleted resources are not revived; their history stays
- **Applies to**: deleting a resource
- **Rule**: the deletion and the prior shape are recorded. A revert changes only live resources and
  never re-creates a deleted one.
- **Why**: deleting removes what hangs on it (a dissolved Universe loses its Versions), so a revived
  definition is a half resource. "What was in force" outlives deletion, so history outlives the resource.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService#notRestorable` · `ToolPolicyService#remove` · `UniverseDeletionService#delete`
- **Tests**: `GuardrailVersionTest` · `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### RV-I6 · No new approval step
- **Applies to**: changes on this axis
- **Rule**: no approval is added. With approval on, an MCP Server's server.json and connection fields
  are used only once approved (MC-I9); on/off applies at once and is only recorded.
- **Why**: the axis records and reverts; it does not gate.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService#approve` · `McpServerVersionService#requestRestore` · `McpServerVersionService#setEnabled`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### RV-C1 · Recording a change
- **When**: an item's definition changes
- **If all**:
  - the shape after differs from the shape before
- **Then**: record it; secret fields carry only whether they changed (RV-I4)
- **Otherwise**: record nothing
- **Why**: an unchanged write tells nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService#record` · `SlTableOwnerService#replaceOwners`
- **Tests**: `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### RV-C2 · A revert is an ordinary edit with an origin
- **When**: a revert (item, target Resources Version) that RV-C3 allows
- **Rule**: the target shape is written through the item's normal edit path, with that edit's
  permission, and recorded with the target as its origin.
- **Why**: a revert is no back door around an edit's rights.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionController` · `McpServerVersionService#approve` · `ResourcesRestorer#restore` · `UniverseAssignmentService#save`
- **Tests**: `EditUniversesHandlerTest` · `GuardrailVersionTest` · `ResourcesAndUsersVersionTest` · `SettingAreaResourcesVersionTest` · `SlTableOwnerSchemaTest`
<!-- /generated -->

#### RV-C3 · Which reverts are allowed
- **Applies to**: a revert request
- **Evaluation**: first matching row, top to bottom

| # | Condition | revert |
|---|---|---|
| 1 | Universe assembly, name or dissolution (lifecycle), or an API Key (credential) | no; recorded only |
| 2 | the item is deleted now (RV-I5) | no |
| 3 | the target records a deletion | no |
| 4 | the item's last Resources Version cannot be read, so its current shape is unknown | no; edit it on its screen |
| 5 | the target is the current shape | no |
| 6 | the target changed only a secret (RV-I4) | no |
| 7 | a DB Source target whose password destination (dialect, transport, host, port, database or SID) differs from now, and whose coordinate is not a file path | no; re-enter the password on the DB Source screen |
| 8 | otherwise | yes |

- **Why**: lifecycle and credentials are not definitions to roll back. A revert sends no password
  (RV-I4), and the stored one must not follow a changed destination. Without the current shape, rows 2,
  5 and 7 cannot be judged, and an older record must not stand in for it.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService#notRestorable` · `DbSourceService#revertNeedsPassword` · `ResourcesRestorer#restoreDbSource` · `VersionItemKind`
- **Tests**: `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### RV-C4 · Reverting an MCP Server
- **When**: an MCP Server item is reverted
- **Rule**: the revert requests that MCP Server Version again. With approval on, it is used only once
  approved, and the new Resources Version is recorded then. On/off: decide: set back at once too /
  not part of the revert. Without approval, a revert that changes both the MCP Server Version and
  on/off is still one new Resources Version.
- **Why**: a revert must not bypass MC-I9.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService#requestRestore` · `ResourcesRestorer#restoreMcpServer`
- **Tests**: `McpServerApprovalTest`
<!-- /generated -->

#### RV-C5 · First record of an item
- **When**: an item with no Resources Version changes for the first time
- **If all**:
  - its current shape is not empty (a condition, an owner, …)
- **Then**: first record the current shape, of unknown origin, then record the change
- **Otherwise**: record only the change
- **Why**: resources older than this axis have no history; an empty shape has no unknown origin.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService#blank` · `CheckpointVersionService#record` · `SlTableOwnerService#replaceOwners`
- **Tests**: `FirstRecordOfAnItemUnderConcurrentSavesTest` · `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### RV-C6 · Shape at a time
- **When**: show at time T
- **Then**: show each item's shape in its last Resources Version up to T (deleted, if so)
- **Otherwise**: —
- **Why**: this answers "what was in force at T".

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionController` · `CheckpointVersionService#stateAt`
- **Tests**: `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### RV-C7 · Dissolving a Universe
- **When**: a Universe is dissolved
- **Then**: record its Assignment Condition and Semantic Table Owner items as deleted too
- **Otherwise**: —
- **Why**: they hang on the Universe (RV-I5).

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService#closeUniverse` · `UniverseConfigTeardown#deletions` · `UniverseDeletionService#delete`
- **Tests**: `UniverseTeardownTest`
<!-- /generated -->

#### RV-C8 · Who is shown which items
- **Applies to**: show
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | an API Key item | to System Admin and Auditor only |
| 2 | an item of one Universe | to System Admin and Access Admin; to others, their own Universe only |
| 3 | otherwise | to everyone who reads Resources |

- **Also**: the operator tools show the same items by the same rows, on the setting area that changes each item, on the
  Resources Version area for every item together (RV-C9) and, for a Universe's Assignment Condition, on the Universe
  tools (UX-C3, MSF-I15).
- **Why**: Universe Admins edit row 3 (MCP Server, Tool Policy) too, and read the Request Attribute name mapping
  their Access Rules use; DB Source, the Request Attribute name mapping and API Keys are deployment-wide, so
  System Admin alone runs them.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuthContext#isDeploymentWide` · `CheckpointVersionController` · `CheckpointVersionService#visible` · `VersionItemKind#systemAdminOnly`
- **Tests**: `ApiKeyVersionReadersTest` · `SettingAreaResourcesVersionTest` · `UniverseItemVersionReadersTest`
<!-- /generated -->

#### RV-C9 · The operator tools read the whole log as the Resources Version screen lists it
- **Applies to**: reading Resources Version with the operator tools for every item together (`ReadResources` area `resourcesVersions`)
- **Rule**:
  - The Resources Version screen is a setting area of its own, read only (UX-C3). Read, it gives the screen's first
    page. Its view `history` gives one of the screen's two reads: the log, with its group, text, actor and date
    filters, its sort and its pages; or the shapes in force at a time (RV-C6), optionally of one group. Each answers
    what the screen's own request answers for the same person, with the screen's defaults, including its refusals:
    the two are one computation. A group the log does not have is refused, not answered with an empty page.
  - It is open to the roles the screen is open to: System Admin, Universe Admin, Access Admin and Auditor. What the
    screen hides from a person (RV-C8) the same request hides; no filter names a Universe.
  - Restoring is not done here: an item goes back through the restore of the area that changes it, the entry read
    from this log, or, for an Assignment Condition, through the Universe tools.
- **See**: RV-C6 · RV-C8 · UX-C3
- **Why**: an area's view reads that area's items only, and a Universe's lifecycle entries belong to no area, so
  without this area no tool reads the log as the screen lists it. The admin app's Resources Version screen reads it
  through the same area, so the agent and the screen see one log.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionController` · `ResourcesVersionsSettingArea` · `ResourcesVersionsView`
- **Tests**: `ResourcesVersionsAreaTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### RV-A1 · Audit Log and Resources Version both keep a change
- **Applies to**: a change on this axis
- **Rule**: both keep it; not duplication.
- **Why**: Audit Log records requests, refusals too (AU-I2); Resources Version, the state passed
  changes left.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter` · `CheckpointVersionService#record`
- **Tests**: none
<!-- /generated -->

#### RV-A2 · Document Queries are not on this axis
- **Applies to**: Document Queries
- **Rule**: not recorded here.
- **Why**: a Document Query stands off every version axis and has no history and no revert (DOC-A9).

<!-- generated: spec-links — do not edit -->
- **Code**: `VersionItemKind`
- **Tests**: none
<!-- /generated -->

#### RV-A3 · Query Guard's Safe Pool is not on this axis
- **Applies to**: Safe Pool
- **Rule**: not recorded here.
- **Why**: measurement builds it, not people.

<!-- generated: spec-links — do not edit -->
- **Code**: `VersionItemKind`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Deployment Settings, a Universe's operating values (test batch size, result retention, selectable
  models), Chat UI floors, Starter Question, deployment notices, table remarks**: no change to answer
  scope or rights; Audit Log keeps the requests.
- **Accounts and roles**: quring's (AR-I30); Users Version keeps the account's Universe and the earlier records (AR-I14).
- **Values the Semantic Layer reads**: SV-I1.

## Appendix

### Open questions

- **RV-C4 — does reverting an MCP Server set on/off back?** "Set back": on/off is in the item (RV-I1).
  "Not part": the revert re-requests the MCP Server Version, which lacks on/off. The code sets it back.
