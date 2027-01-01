# MCP Event (event conditions served to MCP clients as MCP Events) — Business Intent

> ID prefix: MEV
> Related: `mcp_server_forward.md` (the forward MCP server and its stateless revision, MSF-T7, MSF-I13),
>   `mcp_client.md` MC-I9 (the approval shape event conditions reuse), `notification.md` (the gate an operator's subscription to a recipient goes through),
>   SEP-3415 (the MCP Events extension, draft), Standard Webhooks.

## 1. Purpose / Why

An operator defines an **event condition** — one approved SELECT whose rows mean "this needs attention" — and MCP clients
subscribe to it as an MCP Event. QUVI checks the condition on a schedule **as each subscriber** and tells that subscriber
when it changes: the client polls (`events/poll`) or holds a stream open (`events/stream`). No LLM runs anywhere in this
path; the check is the SQL alone.

An operator can also subscribe an event condition to a **Notification recipient** of the Universe (MEV-I11). The operator
is the subscriber, and every notification goes out through Notification's gate — the recipient's SQL conditions, duplicate
window and daily cap — and the recipient's channel (mail or a Webhook). MCP Event itself sends nowhere but to the client's
own address (MEV-I7). A client that cannot subscribe is served that way, or reads the data through the data surface like
any other.

It is an experiment, brought in the form that is cheap to remove: definitions and state are text_store JSON (beside one
row per subscription for its expiry and times, MEV-C1), the feature
is off by default, and the screen and the operator tools' reads and cards for it exist only where it is on
(`quvi.mcp-event.enabled`, one value shared by quvi-data and web_quvi).

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| request | Propose a registration, an edit or a deletion of an event condition; nothing changes until approved. |
| approve | An operator other than the requester accepts a pending request; it takes effect at once. |
| reject | Refuse a pending request; the requester may do it to withdraw. |
| check | Run a subscription's condition SQL once, as its subscriber, and judge whether to notify. |
| skip | Do not run a check, and record why. |
| notify | Append one occurrence to the subscription and hand it to its delivery. |
| deliver | Send an occurrence out: a poll returns it, a stream writes it, a webhook POSTs it, Notification's gate judges it. |
| retry | Send the same occurrence again later. |
| drop | Give up on one occurrence and move to the next. |
| end | Delete the subscription and tell the receiver, where it can be told. |

### Other terms

- **MCP Event**: the product name of this feature and of its operator page; one event condition is one event
  type in `events/list` (`ui_glossary.md`).
- **Event condition**: name (the event name), description, condition SQL, the DB Source binding it runs on, subscription
  arguments, check interval, when to notify, what a notification carries, on/off. Belongs to one Universe. Named this way
  and not "alert condition" so it is not confused with the conditions SendNotification works with.
- **Subscription argument**: a `:name` slot in the condition SQL, typed number, text or date, with a description and an
  optional default. The subscriber fills it; the set of them is the event's `inputSchema`.
- **Subscription**: one person's request to be told about one event condition with one set of arguments, by one delivery
  (poll, push, — where turned on — webhook to one address, or a Notification recipient by name). Created by an MCP client,
  or by an operator for a recipient; its identity is those parts, so subscribing again refreshes
  (or, for a recipient, keeps) the same subscription.
- **Subscriber**: the person whose access token created the subscription, or the operator who subscribed a recipient,
  recorded on it. Every check runs as that person.
- **Occurrence**: one notification: an id, the time, and the data (row count, rows when the condition carries them, and
  the Access Rule notice and rule name tags when shaping applied to the check, AS-C2). Kept on the subscription, newest 50.
- **Cursor**: a position in one subscription's occurrences, opaque to the client.

## 3. Invariants

#### MEV-I1 · A condition runs as its subscriber and never with more than the subscriber has
- **Applies to**: every check and the operator's Test condition
- **Rule**:
  - The SQL runs the way a Data Endpoint runs: on the event condition's DB Source binding of its Universe, refused when the
    person is not in that Universe; executed through the Semantic Layer gateway on main, so name resolution, Code Mapping
    and Access Rules apply at execution time; the result masked for that person. There is no other path.
  - The person is the subscriber recorded on the subscription, with the Request Attributes their access token last
    carried (captured on every subscribe, poll and stream open). Test condition runs as its caller.
  - The same condition therefore matches different rows for different people, and a notification's rows are masked for
    the person it goes to.
- **Why**: the condition is written by an operator but read by many people. Running it under a service identity, or under
  the operator who approved it, would hand every subscriber the operator's view of the data — an alert channel would become
  the widest read path in the product.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventDispatcher#check` · `McpEventEvaluator#run`
- **Tests**: `McpEventSubscriberIdentityTest`
<!-- /generated -->

#### MEV-I2 · An unattended check runs only while its subscriber still stands where they subscribed
- **When**: a subscription is due for a check
- **If all**:
  - the subscriber's account still exists and still has a role
  - the subscriber still stands in the subscription's Universe (decided as MSF-I2 decides it)
- **Then**: check
- **Otherwise**: skip, and record the reason on the subscription; the subscription stays and is checked again once the
  person stands there again (or it expires unread)
- **Why**: no person is present when the tick runs, so the only identity is the one recorded at subscribe time; a person
  who left the Universe must not keep receiving data computed under it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventDispatcher#check`
- **Tests**: `McpEventSubscriberIdentityTest`
<!-- /generated -->

#### MEV-I3 · The same state is notified once, and a failed check is not "not met"
- **Applies to**: judging a check's result
- **Rule**:
  - "Becomes met" notifies when the condition goes from not met to met, with the rows of that check. It does not notify
    again while it stays met; after it stops being met, the next time it is met notifies again.
  - "Each new row" notifies the rows whose key column value the subscription has not seen, and remembers the values (the
    newest 2000). A row that disappears and comes back is not new. A key column missing from the result is a failed check.
  - The first check after subscribing judges against nothing seen: a condition already met at that moment notifies once.
  - After an approved edit of the key column or of when to notify, the values remembered before it are dropped. If the
    last successful check found rows, the next successful check takes the current rows as seen and notifies nothing. If
    it found none, or no check has succeeded yet, the next one judges against nothing seen.
  - A check that could not run (or was skipped, MEV-I2) is recorded as a check failure with its reason, changes no state,
    and notifies nothing; it stays distinguishable from "not met". So is a check whose notification cannot be written.
  - A notification's rows write a date as a result shows it to the agent, in its wall-clock display form, never as an
    epoch number.
- **Why**: a condition that stays true would otherwise notify on every interval and train its receivers to ignore it.
  Counting the first check as a change tells a new subscriber the current state. Reading a failure as "not met" would
  arm "becomes met" to fire on the next success, announcing a change that did not happen; remembering rows whose
  notification was never written would drop them for good. Values of the old key column cannot be compared with the new
  one, so an edit would announce every row again; but a subscription that saw no rows has nothing to repeat, and taking
  the current rows as seen would swallow them. An epoch number reads as no date at all, and read as UTC
  it is the day before.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventDispatcher#check` · `McpEventJudge#judge` · `ResultPresentation#displayCell`
- **Tests**: `McpEventEditReconcilesSubscriptionsTest` · `McpEventNotifyTest`
<!-- /generated -->

#### MEV-I4 · An event condition is an approved SELECT
- **When**: an operator decides a pending request of an event condition, approval on
- **If all**:
  - the operator holds the Universe Admin or System Admin role in that Universe
  - the operator is not the requester
- **Then**: approve
- **Otherwise**: the request stays pending; the requester may reject it to withdraw it
- **Also**:
  - every change to a definition, the SQL included, is a request; an event condition has at most one pending request
  - before its registration is approved an event condition is not in `events/list`, is not checked, and cannot be turned on;
    while an edit or a deletion waits, the approved definition keeps running
  - an approved deletion ends the event condition's subscriptions (MEV-I9); deleting one that was never approved removes it
    at once — it never ran
  - turning on and off is outside approval and takes effect at once
  - with approval off (`quvi.mcp-event.approval-required=false`, default on) a request is approved on the spot in the
    requester's name; the history has the same shape
- **Why**: the SQL decides what data leaves QUVI unattended, on a schedule, to every subscriber. One person's mistake must
  not reach everyone at once — the reason MCP Server changes are approved (MC-I9). On/off only stops or resumes what was
  already approved.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventConditionService#approve` · `McpEventConditionService#requestRegister` · `McpEventConditionService#setEnabled`
- **Tests**: `McpEventApprovalTest` · `McpEventSettingAreaTest`
<!-- /generated -->

#### MEV-I5 · An event condition is checked for correctness when it is requested
- **Applies to**: every registration and edit request
- **Rule**: refused unless all hold — the name uses only `a-z`, `0-9`, `.` and `_` (at most 64) and is unique in the
  Universe; the description is not empty; the SQL is one SELECT; every `:name` in the SQL has a subscription argument and
  every argument is used; each default fits its type; the interval is a whole number of minutes (at least one) or a valid
  cron; "each new row" names a key column; the DB Source binding belongs to the Universe. The name cannot change after
  the first request. No LLM is involved.
- **Why**: a wrong setting found only at check time leaves notifications silently empty. The name is the key every
  subscription holds; renaming would cut them all without telling anyone. The effective resolution of an interval is the
  check tick (one minute by default); no further floor is imposed.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventConditionService#validated`
- **Tests**: `McpEventConditionReadOnlyTest` · `McpEventConditionUndesignatedSourceTest`
<!-- /generated -->

#### MEV-I6 · Arguments reach the SQL only as typed literals
- **Applies to**: filling `:name` slots
- **Rule**: a value is checked against its type and written as an ANSI literal — a number only if it reads as a number,
  a date only as `YYYY-MM-DD` (`DATE '…'`), text inside single quotes with quotes doubled. Slots inside quotes or comments
  and `::` casts are not slots. A missing value takes the default; with no default the subscription is refused.
- **Why**: one statement text has to pass the same gate on every DBMS QUVI connects to; literal forms are the part of SQL
  every one of them reads the same way. Type checks keep a subscriber's argument from becoming SQL.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventSql#bind` · `McpEventSql#literal` · `McpEventSubscriptions#normalized`
- **Tests**: `McpEventNumberArgumentTest` · `McpEventSubscribeArgumentsTest` · `McpServerEventsBoundaryTest`
<!-- /generated -->

#### MEV-I7 · A client-address webhook is off by default and, when on, goes only to a verified public https address
- **Applies to**: `events/subscribe` with webhook delivery to the client's own address
- **Rule**:
  - Off unless `quvi.mcp-event.client-webhook-enabled` is true. Off, `events/list` does not offer webhook delivery and
    `events/subscribe` is refused as Unsupported.
  - On, the address must be https, carry no credentials, and resolve only to public addresses, checked when subscribing
    and again before every POST; that POST connects to the addresses just checked and does not look the name up again,
    so a name whose answer changes in between (DNS rebinding) cannot lead it elsewhere. Redirects are not followed.
  - Before any delivery the address answers a signed verification challenge with the same challenge; one verified
    subscription of a person verifies that address for that person's other subscriptions.
  - Every POST is signed by Standard Webhooks with the secret the client gave (`whsec_` plus 24–64 random bytes), carries a
    fresh message id unrelated to the occurrence id, and the subscription id. The secret is stored encrypted when the
    deployment has an at-rest key.
- **Why**: whether outbound POSTs may go anywhere but approved Webhooks is not decided; the delivery is built so a
  deployment can turn it on, and kept in one class so it can be removed. The payload is the subscriber's own data, so an
  address the subscriber controls is acceptable; the checks make sure it is really theirs and not a door into the
  deployment's own network.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventClientWebhook#sign` · `McpEventClientWebhook#urlProblem` · `McpEventClientWebhook#verify` · `McpEventSubscriptions#subscribe`
- **Tests**: `McpEventClientWebhookTest` · `McpServerEventsBoundaryTest`
<!-- /generated -->

#### MEV-I8 · Webhook delivery tries a bounded number of times
- **Applies to**: each occurrence a webhook subscription has not delivered
- **Evaluation**: first matching row, top to bottom

| # | Condition | deliver | retry | drop | end |
|---|---|---|---|---|---|
| 1 | the receiver answers 2xx | done | no | no | no |
| 2 | the receiver answers 410 | no | no | no | yes, without telling it |
| 3 | the receiver answers 413 | no | no | yes | no |
| 4 | the fourth attempt failed | no | no | yes | no |
| 5 | otherwise | no | after 1, 5, then 10 minutes | no | no |

- **Also**: occurrences go out in order; one waiting for a retry holds the ones after it.
- **Why**: a receiver that is down must not be hammered or make the queue grow without end, and an occurrence is worth
  less the older it gets.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventDispatcher#deliver`
- **Tests**: `McpEventClientWebhookTest`
<!-- /generated -->

#### MEV-I9 · An operator can end any subscription in the Universe, and the client hears it
- **Applies to**: an operator ending a subscription, and an approved deletion
- **Rule**: ending stops checks at once, sends `terminated` to an open stream and to a webhook address, and leaves a mark
  so the subscription's next poll, stream or subscribe gets Forbidden once; after that the same request starts a new
  subscription. An approved deletion ends the event condition's subscriptions with NotFound. Turning an event condition off
  removes it from `events/list` and pauses checks; its subscriptions stay.
- **Why**: without the mark a polling client would silently recreate what the operator just ended. One refusal is enough
  to tell it; refusing forever would make an operator's ending a permanent ban nobody can see.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventConditionService#approve` · `McpEventConditionService#cut` · `McpEventDispatcher#end`
- **Tests**: `McpEventDispatcherCutDuringTickTest` · `McpEventDispatcherTurnedOffConditionTest` · `McpEventDispatcherUnreadableConditionsTest` · `McpEventStreamsEndedSubscriptionTest` · `McpServerEventsBoundaryTest`
<!-- /generated -->

#### MEV-I10 · One instance checks at a time, and what was checked or notified lives in the store
- **Applies to**: the check tick on an active/active deployment
- **Rule**:
  - A tick runs only while it holds the MCP Event lease — a sentinel row claimed with `SELECT … FOR UPDATE`, carrying
    `owner_instance` and an expiry. It renews the lease before each subscription and stops the moment it cannot (the lease
    expired and another instance took over); a crashed holder is replaced after the lease runs out.
  - Whether a subscription was checked, what it has seen, which occurrences exist and how far a webhook got are stored
    with the subscription, not memory of a JVM.
  - A push stream may be open on any instance: the instance that appends an occurrence writes it to its own streams at
    once, and every instance re-reads its streams' subscriptions at each heartbeat and sends what they have not had, so a
    stream gets every occurrence within one heartbeat, once.
- **Why**: two instances checking the same subscription would notify the same change twice, and a JVM-local "already
  running" set is invisible to the other instance.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventDispatcher#runTick` · `McpEventStreams#open` · `SchedulerLockSentinelInitializer`
- **Tests**: `McpEventStreamsCatchUpOrderTest` · `McpEventStreamsReconnectRaceTest`
<!-- /generated -->

#### MEV-I11 · An operator's subscription to a recipient goes out only through Notification's gate
- **Applies to**: a subscription an operator makes for a Notification recipient, and every occurrence it gets
- **Rule**:
  - The operator (Universe Admin or System Admin, in their current Universe) picks an approved, turned-on event condition, its
    subscription arguments (checked as `events/subscribe` checks them, MEV-I6) and a Notification recipient of that
    Universe by name. An address or a name that is not a recipient there is refused. The subscriber is that operator,
    with the Request Attributes of the request that subscribed; MEV-I1, MEV-I2 and MEV-I3 apply unchanged. The
    subscription does not expire; it lasts until an operator ends it (MEV-I9) or the event condition is deleted.
  - Each occurrence is handed to Notification's gate as that operator: Universe, operator, recipient name, and content —
    source `MCP Event <name>`, a subject line, the condition's description, and the occurrence's rows as evidence
    (already masked for the operator; a condition that carries only the count gives a one-cell table of the count). The
    gate decides as it does for every caller: the recipient's SQL conditions run as the operator, then the duplicate
    window and the daily cap, then the recipient's channel sends.
  - The gate's answer — sent, held or refused, and why — is the subscription's last delivery, which operators can see
    on the subscription; Notification's recent notifications record it on its side. A held occurrence is the gate doing its work, not a
    failure. Nothing is retried, and MEV-I8 does not apply.
  - MCP Event never sends to a Webhook or a mail relay itself.
- **Why**: a subscription made by an operator reaches people the operator chose, not the subscriber's own client, so it
  has to pass the same checks every other notification passes; a second sending path would be a way around the
  recipient's conditions and caps. Running as the operator keeps the rule that a condition never runs with more than its
  subscriber has. A retry would run the recipient's conditions again and count a second hold for one occurrence.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventRecipientDelivery#deliver` · `McpEventRecipientSubscriptions#subscribe`
- **Tests**: `McpEventRecipientSubscriptionTest`
<!-- /generated -->

## 4. Wire (MCP Events extension)

#### MEV-T1 · The extension is served on the data half of the door, on the stateless revision, where the feature is on
- **Applies to**: `events/*` on every forward MCP surface
- **Rule**:
  - Served on the data half only (DATA, and the one door ONE), and only on the stateless revision (`2026-07-28`). `server/discover` there lists
    `io.modelcontextprotocol/events` under `capabilities.extensions` with an empty settings object (no list-change
    notification). `initialize` does not, and on the session revision or with the feature off,
    `events/*` is a method that does not exist.
  - Identity is the request's access token (MSF-I13); the subscription belongs to that person, and only the event
    conditions of that person's Universe exist for them.
  - `events/poll`, `events/stream`, `events/subscribe` and `events/unsubscribe` need `Mcp-Name` equal to `params.name`,
    refused like every other header mismatch.
- **Why**: the extension is defined only for that revision. The data half is what already answers "get data as the
  signed-in user" (§8 of `mcp_server_forward.md`), under the caller's own roles; the operator half exists to operate QUVI and
  offers no events.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventMethods#serves` · `McpServerController#discover` · `McpStatelessProtocol#validate`
- **Tests**: `McpServerEventsBoundaryTest`
<!-- /generated -->

#### MEV-T2 · events/list describes each approved, turned-on event condition
- **Applies to**: `events/list`
- **Rule**: one entry per approved, turned-on event condition of the caller's Universe: `name`, `description`, `delivery`
  (`poll` and `push`, plus `webhook` where MEV-I7 is on), `inputSchema` (one property per subscription argument — number,
  or string with `format: date` for dates — with its description and default; arguments without a default are
  `required`; no other properties), and `payloadSchema` (`rowCount`; `columns`, `rows` at most 50 and `rowsTruncated`
  when the condition carries rows; `countTruncated` when a check stopped at its 1000-row limit; `notices.access` and
  `accessRules`, the Access Rule notice and rule name tags of AS-C2, present only when shaping applied). The operator's
  preview shows exactly this entry. Results carry the revision's cache hints like other lists.
- **Why**: the client's agent decides what to subscribe to from this entry alone.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventCatalog#descriptorOf`
- **Tests**: `McpServerEventsBoundaryTest`
<!-- /generated -->

#### MEV-T3 · Poll and push read the subscription's occurrences by cursor
- **Applies to**: `events/poll`, `events/stream`
- **Rule**:
  - The first request creates the subscription (no separate subscribe) and records the subscriber. A null cursor means
    "from now": no occurrences, the current cursor.
  - With a cursor: the occurrences after it, oldest first. `truncated` is true when some after it are no longer kept or
    when the subscription had lapsed and was made again. Poll returns at most `maxEvents` (default 50, at most 100) with
    `hasMore`, and `nextPollMs` is the condition's interval in minutes, or five minutes for a cron.
  - `events/stream` answers with Server-Sent Events: `notifications/events/active` first, then the kept occurrences after
    the cursor and new ones as `notifications/events/event`, `notifications/events/heartbeat` every 25 seconds, and
    `notifications/events/terminated` when the subscription ends. Every frame carries the stream request's id as
    `io.modelcontextprotocol/subscriptionId`. The web_quvi proxy relays it as a stream, not a buffered body.
  - A poll or push subscription nobody reads for 24 hours is deleted.
- **Why**: the client holds the only state it needs (the cursor); the server keeps the occurrences so a client that was
  away catches up on its next read.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventStreams#open` · `McpEventSubscriptions#poll` · `McpEventSubscriptions#stream`
- **Tests**: `McpEventDispatcherExpiryTest` · `McpEventLapsedSubscriptionCursorTest` · `McpServerEventsBoundaryTest`
<!-- /generated -->

#### MEV-T4 · Webhook subscriptions are subscribed, refreshed and removed by their key
- **Applies to**: `events/subscribe`, `events/unsubscribe`
- **Rule**:
  - With MEV-I7 off, `events/subscribe` answers Unsupported (`-32026`, `data.feature: deliveryMode`, `data.value:
    webhook`). On, it takes `delivery: {mode: "webhook", url, secret}`; another mode is Unsupported. The key is (person,
    address, name, arguments); subscribing again with it refreshes the TTL and replaces the secret. The TTL defaults to 24
    hours and is held between 5 minutes and 7 days; `refreshBefore` is always a time. The answer carries the subscription
    id, the cursor delivered so far, `truncated`, and on a refresh `deliveryStatus`.
  - `events/unsubscribe` removes the subscription with that key, or answers NotFound with `kind: subscription`.
  - Errors: an unknown event is NotFound (`-32023`, `kind: event`); a wrong argument, address or secret is `-32602`; an
    ended subscription is Forbidden (`-32024`) once (MEV-I9); more than 50 subscriptions of one person is
    ResourceExhausted (`-32025`); a failed verification is CallbackEndpointError (`-32027`) with the reason.
- **Why**: the key, not a server-issued id, identifies a webhook subscription, so a client that lost everything but its
  configuration can refresh or remove it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventMethods#handle` · `McpEventSubscriptions#subscribe` · `McpEventSubscriptions#unsubscribe`
- **Tests**: `McpEventClientUnreadableConditionsTest` · `McpServerEventsBoundaryTest`
<!-- /generated -->

## 5. Contracts

#### MEV-C1 · Storage is text_store JSON, written field by field
- **Applies to**: event conditions and subscriptions
- **Rule**: a Universe's event conditions — each with its approved definition and its request history — are one JSON list,
  deleted with the Universe. Each subscription is a row of its own table, keyed by the Universe and the subscription, that
  says it exists and holds its expiry, when it was last taken and when it was last checked; and one JSON document holding the
  rest: its settings, its check state (its failure, met or not, seen keys), its kept occurrences and its delivery state. A
  Universe's subscriptions are found by its rows, and deleting the Universe deletes the rows and the documents. Every
  writer (an operator, a client's request, the tick) re-reads the latest subscription and applies only its own change. A
  document that cannot be read is never overwritten with an empty list.
- **Why**: the experiment must be removable by no longer reading two keys and one table. Subscriptions are not folded into
  the Universe's one document because each carries occurrences and seen keys, and one poll would then rewrite every
  subscription of the Universe.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventStore#change` · `McpEventStore#changeEntries` · `UniverseConfigTeardown`
- **Tests**: `McpEventStoreConcurrentWritersTest`
<!-- /generated -->

#### MEV-C2 · A confirmation card and the MCP Event page write event conditions on one path
- **Applies to**: where event conditions are defined and recipient subscriptions are made or ended
- **Rule**: an operator — Universe Admin or System Admin, in their current Universe only — does it with the operator tools, which
  read with `ReadQuFeed` and change with `EditQuFeed` as a confirmation card the operator confirms (UX-I20), or on
  the MCP Event page. Both run the same request and approval path: a card's request waits for approval like
  the page's (MEV-I4), and the person who confirms is the requester, the one who decides, or the subscriber (MEV-I11).
  - Event conditions: an operator sees the Universe's conditions with their on/off state, DB Source and any pending
    request, and requests a new condition, an edit or a deletion. The DB Source is chosen among the Universe's sources and
    defaults to its default one. The operator can preview the `events/list` entry a condition produces and test the
    condition. A new one may start from a Saved SQL the operator can see — their own and the Universe's
    shared ones — whose text, DB Source and name fill the request as a copy.
  - Review: an operator other than the requester approves or rejects a pending request; for an edit the reviewer sees each
    changed field against the value in use, the SQL in use included.
  - Subscriptions: an operator sees each subscription's event, arguments, subscriber, delivery, creation and last
    notification, ends any of them, and subscribes a recipient (MEV-I11) by choosing an approved, turned-on condition, a
    value for each of its subscription arguments, and one of the Universe's Notification recipients.
  - The confirmation card does what the page does for conditions, review and subscriptions, a Saved SQL copied the same way.
    Previewing and testing a condition are on the page only, not in the operator tools. Folders (MEV-C4) are on both (LF-C2).
  - The page calls `/api/mcp-event`, which relays to quvi-data's `/mcp-event`; that API is the page's back end, not a second
    door. No slash command and no external API write event conditions or subscribe recipients. Clients only subscribe
    themselves.
- **Why**: an event condition is a definition operators are accountable for, so every write is a person's confirmation on
  one core path (`ui_ux.md`), whichever outlet raised it.
  A Saved SQL is copied, never linked: its owner can edit it at any time, and a condition that pointed at it would then
  run SQL nobody approved.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventConditionService#list` · `McpEventController`
- **Tests**: `McpEventSettingAreaTest`
<!-- /generated -->

#### MEV-C3 · Deliveries leave through one seam
- **Applies to**: sending occurrences out of QUVI
- **Rule**: the check hands occurrences of a subscription to the delivery that says it handles it. There are two: the
  client's own address (MEV-I7, off by default) and a Notification recipient (MEV-I11). A registered Webhook is reached
  only as a recipient's channel, never picked by its Alias here.
- **Why**: the check, the queue and the order of occurrences stay one piece of code whichever way an occurrence leaves;
  what may leave and where is decided by the delivery — for a recipient, by Notification.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpEventClientWebhook#handles` · `McpEventDelivery` · `McpEventRecipientDelivery#handles`
- **Tests**: none
<!-- /generated -->

#### MEV-C4 · Folders tidy the Event conditions list and stay outside requests
- **Applies to**: folders of event conditions
- **Rule**:
  - A Universe has one set of folders for its event conditions, and every operator of the Universe sees the same folders
    and placement. A folder is one level (no folder in a folder), its name is at most 40 characters and unique in the
    Universe ignoring case, and a Universe has at most 50 folders.
  - Creating, renaming and deleting a folder, and putting a condition in or out of one, are **not requests**: they take
    effect at once, make no revision, need no approval, and change nothing of the condition — its definition, its state,
    on/off and its subscriptions stay as they were.
  - Deleting a folder deletes no condition; its conditions move out of the folder. Deleting a condition removes its
    placement. A condition still waiting for its first approval can be placed, since it stands in the list.
  - The folders are stored in a text_store slot of the Universe's own, deleted with the Universe (LF-C1, LF-I5).
- **See**: LF-I1 · LF-I4 · LF-C3 (what every list with folders shares)
- **Why**: conditions multiply per team and purpose, and names alone stop telling which belongs to which work. Folders sit
  outside requests because they decide nothing about what runs or who is notified — making them requests would ask a
  second operator to approve tidying. They are the Universe's, not each person's, because the list is the Universe's and
  operators maintain it together; the Trigger and Notification pages keep their folders the same way.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderService` · `McpEventController` · `McpEventFolderService`
- **Tests**: `ListFolderServiceTest`
<!-- /generated -->

## 6. Known limitations (accepted)

- **Masking applies before the key**: in "each new row", a masked key column can make different rows look the same.
- **A check reads at most 1000 rows**; "each new row" sees keys only within them.
- **One tick at a time across instances** (MEV-I10): many due subscriptions are checked one after another by one instance.

## 7. Out of scope

- Subscribing straight to a registered Webhook by its Alias (MEV-C3); a Webhook is reached through a Notification recipient
  whose channel it is.
- A subscriber other than the operator for a recipient subscription (subscribing someone else, or a service identity).
- `notifications/events/list_changed` and `subscriptions/listen`: the extension's list-change notice rides only on
  `subscriptions/listen`, which the forward server does not serve.
- Signing with Ed25519 (`v1a`) and publishing signing keys or egress ranges on a Server Card.
- A client subscription that never expires (`ttlMs: null` is granted a finite TTL).
- Recording event-condition changes in Resources Version; the request history lives on the event condition.
- Ordering folders by hand, a folder inside a folder, and turning a whole folder on or off (MEV-C4).
- A data-surface tool that lists event conditions or runs one on demand: `events/poll` is the pull form, and a client
  that cannot subscribe is served by a recipient subscription (MEV-I11).
- People subscribing from the chat screen; subscriptions come only from MCP clients, and recipient subscriptions from
  operators (MEV-I11).

## Appendix

### Open questions

- Whether subscribers need a role or Tool Policy floor beyond being a DATA surface user.
- Whether the first check after subscribing should stay silent instead (MEV-I3).
- A limit on event conditions per Universe and on checks per tick, and whether to share one check among subscriptions with
  the same person and arguments but different deliveries.
- Whether client-address webhooks (MEV-I7) stay, or outbound POSTs go only through approved Webhooks.
