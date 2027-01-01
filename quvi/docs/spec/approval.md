# Approval — Business Intent

> ID prefix: AP
> Related: `auth_and_roles.md` · `display_masking.md` · `audit_log.md` · `egress_transport.md` · `secret_at_rest.md`

## 1. Purpose / Why

Some actions are not a role's to do outright: a person asks, someone with the standing to say yes decides, and
what is granted is bounded in scope and time. An enterprise already runs such approval, often in a system quvi
does not own. This spec fixes one request → decision → Permit frame, who may decide, and how the decision may come
from outside quvi. The first action that uses it is Masking release (`display_masking.md` DM-O14); a later action
joins by being listed, not by a new frame.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| PENDING | An Approval Request nobody has decided. |
| APPROVED | Decided yes. Its Permit runs from the decision until the Permit's end. |
| REJECTED | Decided no. |
| CANCELED | Withdrawn by its requester while PENDING. |
| REVOKED | An APPROVED request whose Permit a decider ended early. |
| expired | Derived, never stored: a PENDING request past its wait limit, or an APPROVED request past its Permit's end. |
| built-in | The approval source where a person inside quvi decides. |
| external | The approval source where a system outside quvi decides. |

### Actions

| Action | Meaning |
|---|---|
| request | A person asks for one gated action over one scope for a number of days, with a reason. |
| approve | Decide yes; set the Permit's end, never past what was asked or the Approval Rule's cap. |
| reject | Decide no. |
| cancel | The requester withdraws a PENDING request. |
| revoke | A decider ends an APPROVED request's Permit early. |
| forward | Send a request to the external source. |
| receive | Take an external decision in. |
| poll | Ask the external source for a request's decision. |
| refuse | Decline with an explicit error and change nothing. |
| record | Write one Audit Log line. |

### Other terms

- **Custom Role**: a role an Access Admin names and gives to people, directly or through an IdP mapping. On the data
  surface it carries no surface and no power of its own; on quring it holds the Permissions granted to it (PID-I15).
- **Gated action**: an action the product lists as needing approval. Only the product adds one.
- **Approval Rule**: a Universe's setting for one gated action: the approval source, who may decide, the longest Permit.
- **Approval Request**: one request and what became of it.
- **Permit**: what approval gives: the requester may do the gated action over the scope, from the decision until its end.
- **Deployment approval endpoint**: the one external source a deployment configures; its address and signing secret
  belong to the deployment, not to a Universe.
- **decider**: a person the Approval Rule names (a holder of its Custom Role, or a Universe Admin) who is not the requester.

## 3. Invariants

#### AP-I1 · A Custom Role opens only what a component declared and an Access Admin granted it
- **Applies to**: every Custom Role
- **Rule**: a Custom Role is a name, a description, its holders and the Permissions granted to it. On the data
  surface no screen, endpoint or tool is opened or closed by holding one; there it has an effect only where an
  Approval Rule names it as the decider. On quring it opens exactly the actions its Permissions gate, and a
  Permission is only ever one a component of the product declared (PID-I14 · PID-I15).
- **Why**: a role that quietly opens surfaces would split the role axis (AR-I1) between the product and the
  customer. The product owns what can be done, by declaring it; the customer owns who is trusted with it, and with
  the yes.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalCapabilityService#standsAsDecider` · `CustomRoleService`
- **Tests**: `CustomRolesAreReadByOperatorsAndOpenNoRoleTest`
<!-- /generated -->

#### AP-I2 · Only an Access Admin makes, changes and gives Custom Roles
- **Applies to**: Custom Role create, update, and the set of its holders, all of them on quring (AR-I30, PID-I17)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | the caller is not an Access Admin | yes |
| 2 | the name is empty or already used by another Custom Role | yes |
| 3 | otherwise | no |

- **Also**: a Custom Role is not deleted (`quring_identity.md` §6); taking its holders away ends what it gives.

- **See**: AR-I1 (who gives a role is kept apart from who works with it)
- **Why**: the person who gives the standing to decide is not the person who decides.

<!-- generated: spec-links — do not edit -->
- **Code**: `CustomRoleController` · `SecurityConfig` · `quvi-agent/src/main/java/com/daquv/quviagent/account/CustomRoles.java`
- **Tests**: `ApprovalSettingAreasLeaveTheRulesToTheServicesTest`
<!-- /generated -->

#### AP-I3 · A gated action can be requested only where its Universe has an Approval Rule
- **When**: a person requests a gated action
- **If all**:
  - the requester stands in a Universe
  - that Universe has an Approval Rule for the action
  - the Approval Rule's source is usable (built-in, or external while the deployment configures its endpoint)
- **Then**: request
- **Otherwise**: refuse
- **Why**: with no rule nobody was ever trusted to say yes, so asking only creates a request nobody can answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalRequestService#request` · `ApprovalRuleController` · `ApprovalRuleService#upsert` · `DisabledExternalApprovalGateway`
- **Tests**: `ApprovalRequestNeedsARuleTest` · `ApprovalRulesAreSetByUniverseOperatorsTest` · `ExternalApprovalAvailabilityTest`
<!-- /generated -->

#### AP-I4 · Who may decide
- **Applies to**: approve, reject, revoke of a built-in request
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | the person is the requester | yes |
| 2 | the request's Universe is not the person's Universe | yes |
| 3 | the Approval Rule names a Custom Role and the person holds it | no: the person decides |
| 4 | the Approval Rule names Universe Admin and the person holds that role | no: the person decides |
| 5 | otherwise | yes |

- **Why**: no one approves their own request, whatever else they hold. Standing is read from the store at each
  decision (AR-I21), so a withdrawn Custom Role stops deciding at once.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalCapabilityService#refusalToDecide` · `ApprovalCapabilityService#standsAsDecider` · `ApprovalRequestService#approve` · `ApprovalRequestService#reject` · `ApprovalRequestService#revoke`
- **Tests**: `WhoMayDecideTest`
<!-- /generated -->

#### AP-I5 · An approval never gives more than was asked or the rule allows
- **Applies to**: approve and receive
- **Rule**: the Permit's scope is the request's scope. Its length is the shorter of the days asked, the days the
  decision names (when it names any), and the Approval Rule's cap. A decision cannot widen the scope.
- **Why**: the requester and the decider agreed to one thing. A larger yes would be granted without being asked.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalRequestService#approve` · `ApprovalRequestService#clampDays` · `ApprovalRequestService#receiveExternal`
- **Tests**: `ApprovalNeverGivesMoreThanAskedTest`
<!-- /generated -->

#### AP-I6 · No decision approves nothing
- **Applies to**: a PENDING request
- **Rule**: a PENDING request that no decision reaches within the wait limit is expired. An external source's
  silence, error or malformed answer never approves.
- **Why**: approval that fails open turns an outage of the approval system into a release of data.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalRequest#displayState` · `ApprovalRequest#pendingExpired` · `ApprovalRequestService#receiveExternal` · `DisabledExternalApprovalGateway`
- **Tests**: `ExternalApprovalClientTest` · `ExternalApprovalForwardingTest` · `ExternalApprovalPollerTest` · `UndecidedRequestExpiresTest`
<!-- /generated -->

#### AP-I7 · A Permit is judged where it is used
- **Applies to**: every use of a Permit
- **Rule**: whether a Permit holds is read from the store when the gated action is done, against the person, the
  scope and the clock. Its end and a revoke take effect at the next use. A Permit is never copied into a file, a
  link or a session.
- **Why**: a Permit that travels outlives its end. A link opened by someone else must give that person only their own
  standing.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalRequest#permitLive` · `ApprovalRequestRepository#findLivePermits` · `PermitService#holdsMaskingRelease`
- **Tests**: `PermitIsJudgedWhereItIsUsedTest`
<!-- /generated -->

#### AP-I8 · A Permit serves its person, at that person's own reading
- **Applies to**: every use of a Permit
- **Rule**: a Permit is used only for the person it was given to, on a path where that person reads. It is not used
  for an agent, a scheduled or triggered run, an outside agent over MCP, a notification, or a read made on someone
  else's behalf.
- **Why**: what an agent or a queue reads reaches other people; a Permit is one person's standing.

<!-- generated: spec-links — do not edit -->
- **Code**: `PermitService`
- **Tests**: `PermitServesItsPersonAtTheirOwnReadingTest`
<!-- /generated -->

#### AP-I9 · Every request, decision and use leaves a record
- **Applies to**: request, approve, reject, cancel, revoke, receive, forward, and each use of a Permit
- **Rule**: each leaves one Audit Log line naming the actor (the external source's decider as it named itself), the
  request and the outcome; a refusal leaves one too.
- **See**: AU-I2
- **Why**: a release of data that people were barred from seeing is the thing an audit asks about first.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalAuditTrail` · `ApprovalRequestService#cancel` · `ApprovalRequestService#receiveExternal` · `ApprovalRequestService#request` · `PermitService#recordUse`
- **Tests**: `ApprovalLeavesARecordTest` · `ExternalApprovalCallbackRowsTest` · `PermitLiftsMaskingOverOwnRowsTest`
<!-- /generated -->

## 4. Contracts

#### AP-C1 · What quvi-data sends to the external source
- **Applies to**: forward
- **Rule**: quvi-data POSTs one JSON body to the deployment approval endpoint: the request id, the Universe, the gated
  action, the requester's account id and name, the scope, the reason and the days asked. The body is signed with the
  deployment's secret (Standard Webhooks headers `webhook-id`, `webhook-timestamp`, `webhook-signature`). A 2xx answer
  may carry a reference the external source keeps for the request. The call leaves through the customer boundary
  transport, so an address inside the customer's network is reachable.
- **Why**: the external system is the customer's own, usually on its network. Only a System Admin, through the
  deployment, may name where requests go; a Universe's setting never does.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExternalApprovalGateway#forward`
- **Tests**: `ExternalApprovalClientTest` · `ExternalApprovalForwardingTest`
<!-- /generated -->

#### AP-C2 · Which external decisions are taken in
- **Applies to**: receive
- **Evaluation**: first matching row, top to bottom

| # | Condition | receive |
|---|---|---|
| 1 | the deployment configures no external endpoint | refuse |
| 2 | the signature does not verify, or the timestamp is more than five minutes off | refuse |
| 3 | the request does not exist, is not external, or is no longer PENDING | refuse |
| 4 | the decider the decision names is the requester's account id | refuse |
| 5 | the decision is approved | approve |
| 6 | the decision is rejected | reject |
| 7 | otherwise | refuse |

- **See**: AP-I5 · AP-I6
- **Why**: a decision is accepted once, from the holder of the secret, for a request that still waits. The decider is
  recorded as the external source named it; it need not be a quvi account.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalRequestService#receiveExternal` · `ExternalApprovalGateway`
- **Tests**: `ExternalApprovalCallbackDoorTest` · `ExternalApprovalCallbackRowsTest` · `ExternalDecisionRowsTest`
<!-- /generated -->

#### AP-C3 · Polling stands in where the external source cannot call back
- **Applies to**: poll
- **Rule**: when the deployment configures a status address instead of a callback, quvi-data asks it for each external
  PENDING request and takes the answer in under AP-C2's rows 3–7.
- **Why**: some approval systems can be asked but cannot call out.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalRequestService#externalPending` · `ExternalApprovalGateway#poll`
- **Tests**: `ExternalApprovalClientTest` · `ExternalApprovalPollerTest`
<!-- /generated -->

## 5. Intended asymmetries

#### AP-A1 · The external decider is not a quvi account
- **Applies to**: an external decision
- **Rule**: AP-I4 does not apply to an external decision: who may decide is the external system's to rule. quvi-data still
  refuses a decider equal to the requester's account id (AP-C2 row 4).
- **Why**: the customer's approval line knows its people; quvi-data would only guess.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalRequestService#receiveExternal`
- **Tests**: `ExternalApprovalCallbackRowsTest` · `ExternalDecisionRowsTest`
<!-- /generated -->

#### AP-A2 · On quring, a change to organization custom context is approved once and grants no Permit
- **Applies to**: quring's Approval Requests for organization-owned custom context (ACC-I26)
- **Rule**: such a request carries one change, and approving it stores the change; it grants no Permit, asks no days,
  has no wait limit and no Approval Rule. Its decider is a person on quring, any holder of
  `quring.shared-context.approve` other than the requester, read at each decision (ACC-I30). A holder of
  `quring.shared-context.maintain` applies their own change at once, kept as a request its requester approved
  (ACC-I26).
- **See**: AP-I4 · AP-I9 · ACC-I30
- **Why**: the frame is the same request → decision, with the same refusal of one's own request and the same record;
  what is asked is a change to the deployment's behaviour, not standing over a scope for a time. quring has no
  Universe to hang an Approval Rule on, so the product declares who may decide as a Permission (PID-I14) and the
  customer gives it through Custom Roles.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextChanges.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextPermissions.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- What a gated action lets a person do once permitted: the action's own spec (Masking release: `display_masking.md`).
- Custom Roles from an IdP mapping: quring gives them (PID-I3); the data surface reads them from the token.
- The approval line inside an external system, its forms and its notices.
- Approval of an action by a person who is not signed in.
