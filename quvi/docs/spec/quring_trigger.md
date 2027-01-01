# Conversation Trigger on quring — Business Intent

> ID prefix: PTG
> Related: `quring_identity.md` (PID-I4 · PID-I34 — the owner's account and token · PID-I5 — the owner's server grant) · `conversation_list.md` (CVL-I15 — how what a trigger did reaches its owner) · `suggestion.md` (SG-I24 — Prospector) · `decision.md` (DN-I12 · DN-I21 — the judgements recorded on a turn) · `starter_question.md` (SQ-A8 — the harvest) · `document.md` (DOC-I15 — Document entries) · `deployment.md` (DEP-D23 — no schedule without a license) · `service_seam.md` (SS-I4 · SS-C4 — a name outside systems hold is not changed) · `quring_identity.md` (PID-A1 — the one-time read of quvi-data's Conversation Triggers)

## 1. Purpose / Why

A person's agent has work that starts without the person typing: read each of my questions as it ends and leave Suggestions, harvest Starter Question candidates every night, write my Documents' entries every hour, take an event another system reports, follow an issue or a pull request from its first event to its last. On quring a Conversation Trigger is the one shape of all such work: an event source that emits items — a finished turn, a schedule time, an outside call's body, an item an MCP Server the owner attached reports — each item one event; a skill with a first message; and an owner — one person. A fire runs a turn in a normal conversation of the owner exactly as if the owner had typed it: their identity, model, tools and permissions, asking them when a write needs confirmation. The conversation is a new one at each fire, or — when the trigger names a target key — the one conversation that target already has, so the events of one issue are turns of one conversation. One event reaches each person whose own trigger watches it, each in their own conversation and under their own authority. No source carries code for a particular server or service: what a server reports is read through the trigger's own settings. There is no mode for "no person is present": a turn is a person's turn whether or not they are looking. The work that used to be built-in background features with flags of their own — Prospector, Analysis Intent, Starter Harvest, Document Indexer, Utterance Rewrite — is Product skills a trigger runs, so where an event comes from changes nothing about how the work runs.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| on | The trigger fires on its events, from the moment it was last switched on. |
| off | The trigger fires on nothing; its definition stays. Events that pass while it is off are never read. |
| QUEUED | A fire was claimed and waits — for the running turn of its target conversation to end (PTG-I16), or to be tried again because its conversation could not be opened (PTG-I23). |
| STARTED | A fire's turn started, and has not reported an end. Fires one turn carries are STARTED together. |
| REFUSED | A fire started nothing because the owner may not act on that event now (PTG-I3); the reason is kept. |
| FAILED | A fire's turn could not start and is not tried again (PTG-I23), or ended failed. |
| DONE | A fire's turn ended without failing, or was stopped (PTG-I9). |
| UNKNOWN | A fire's turn reported no end within 2 hours (PTG-I10), or was cut off by a restart and not continued (PTG-I9). |
| SKIPPED | A fire started nothing because the same work is still going — an App Refresh fire while a fire for the same app is still STARTED (QAP-C10); the reason is kept. An end is SKIPPED when another event of its target came after it, or the trigger names no end path any more (PTG-I21). |

### Actions

| Action | Meaning |
|---|---|
| save | Create or change a trigger's definition. |
| switch on | Set a trigger on, from now. |
| switch off | Set a trigger off — by its owner, or by the system with a stated reason (PTG-I9). |
| claim | Record one (trigger, event key) in the database before anything else happens for that event; only the instance whose record was written goes on. |
| fire | Act on one event of an on trigger: claim it, check the owner (PTG-I3), then start, refuse or skip. |
| start | Run a fire's turn as the owner — by open or by continue. |
| open | Make a new conversation of the owner, titled by PTG-I20, for a fire's turn. |
| continue | Run a fire's turn as the next turn of its target conversation. |
| title | Give a fire's conversation its title in the owner's list (PTG-I20). |
| queue | Hold a claimed fire until its target conversation's running turn ends (PTG-I16), or until it is tried again (PTG-I23). |
| read | Take an `MCP` source's current items: call its stored call, or read its subscribed resource, with the owner's server grant. |
| subscribe | Ask the source server to send an update notice whenever the trigger's resource changes. |
| say | Leave a line of the system's in the owner's default chat and call them (SBS-C9), or, while it is off, in a conversation of theirs, which then stands in their messages to check (CVL-I15). |
| refuse | Start nothing for an event and record why. |
| skip | Start nothing for an event because the same work is still going, or for an end because another event of its target came after it or the trigger names no end path any more (PTG-I21), and record why (SKIPPED). |
| answer | Reply to an outside caller with a status. |
| delete | Delete a target conversation because its target is over (PTG-I21). |
| record | Write a fire's status and reason. |
| move | Make a trigger of quring from one of quvi-data's Conversation Triggers, once. |
| leave | Move nothing for a Conversation Trigger of quvi-data and record why. |

### Other terms

- **Conversation Trigger**: on quring, one person's saved definition — a name, on or off, an event source with its settings, a skill and a first message. Below, "trigger".
- **owner**: the person who created the trigger. Every fire runs as them, in a conversation of theirs.
- **event source**: what emits a trigger's items — `TURN_ENDED` (a person's turn ended), `SCHEDULE` (a cron time came), `CALL` (an outside system called), `MCP` (an MCP Server the owner attached reported an item) or `ONCE` (one set time came). An owner makes a `ONCE` trigger, or it was moved from quvi-data (PTG-I12).
- **item**: one JSON object an event source emits; one item is one event (PTG-I14). A finished turn's item holds its workflowId, its conversation, its person and when it ended; a schedule's holds the time; a call's is the call's body; an `MCP` source's is one element of what a read returned (PTG-I15).
- **path**: a JSON Pointer into an item, or into what a read returned.
- **source server**: the MCP Server an `MCP` trigger reads — a registered MCP Server (PID-I36), called only with the owner's server grant (PID-I5).
- **stored call**: an `MCP` trigger's setting — one tool of the source server and its arguments — called to read it.
- **items path**: the path, in what a read returned, of the array whose elements are the items.
- **cursor**: an `MCP` trigger's position — the value at the cursor path of the last item it handled. An item whose value is not after the cursor is not an event; after is decided for all values of one read at once — as numbers when every value is one, as moments when every value is a date-time, as text otherwise. When the trigger names a cursor argument, every read passes the cursor in it.
- **poll interval**: how often an `MCP` trigger without a subscription calls its stored call — a setting of each trigger, since how often there is something new differs from server to server.
- **former id**: the id a Conversation Trigger had in quvi-data, kept by the trigger it was moved to (PTG-I13).
- **turn scope**: a `TURN_ENDED` trigger's setting — `MINE` (the owner's own turns) or `UNIVERSE` (every turn in the owner's Universe, each still checked by PTG-I3).
- **person's turn**: a finished top-level turn that completed, is not retracted, stands in a listed conversation, was opened by a person, and was not started by a fire.
- **trigger turn**: a turn a fire started.
- **event key**: what names one event of one trigger — the value at the trigger's event key path in the item, or, when it names none, the source's own: a finished turn's workflowId, a schedule time, a call's fire id, or the SHA-256 of an `MCP` item. A key over 200 characters is replaced by its SHA-256.
- **target key**: a trigger's optional path into the item. Its value names a target, and the events with the same value run in that target's one conversation (PTG-I16).
- **title path**: a trigger's optional path into the item, of the text that titles the event's conversation (PTG-I20).
- **end path**: a trigger's optional path into the item. An item whose value there is JSON `true` is an **end**: it says that its target is over (PTG-I21).
- **target conversation**: the conversation of one (trigger, target key value).
- **first message**: the text the owner saved with the trigger; it opens every fire's turn, followed by the event as data (PTG-I8).
- **call key**: the secret an outside caller presents to fire one `CALL` trigger. It is not a sign-in token and opens nothing else.
- **Product skill**: a Skill the product ships. The five background jobs are Product skills (PTG-A1).

## 3. Invariants

#### PTG-I1 · A trigger is its owner's alone
- **Applies to**: every list, read, save, switch and delete of a trigger
- **Rule**: the caller is the person of the turn that calls, never a value in the arguments. A person lists, changes, switches and deletes only the triggers they own; another person's trigger answers as one that is not there, and the answer does not tell the two apart. A person owns at most 20 triggers. The skill a trigger names is one its owner can load when it is saved.
- **Why**: a trigger spends its owner's turns and acts in their name, so only the owner says when it runs.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I2 · A fire is a turn of its owner's normal conversation, never an unattended run
- **Applies to**: every turn a fire starts
- **Rule**: a fire's turn runs in a conversation of the owner listed with their other conversations — a new one titled by PTG-I20, or its target conversation (PTG-I16) — exactly as a turn the owner typed: under the owner's identity (the token names quring's agent, PID-I34 row 1), model, tools, Group restrictions and permissions. A write that needs confirmation asks the owner, and the turn waits until they answer; a question to the person waits the same way. Whether to leave a Suggestion instead of writing is the skill's choice, made with the write tool's argument (`suggestOnly`), never by whether anyone is watching. Apart from the record of which trigger started it (PTG-I11), nothing in the turn or its tools tells a fire's turn from a typed one.
- **Why**: there is no such state as "no person is present right now" — CTO, 2026-12-17: "What is 'there is no person right now' supposed to mean? What agent works like that?" An agent acts for a person. A separate unattended mode made every write tool carry a second rule for when nobody watches, and that rule was decided by who was looking rather than by what the work needs.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I3 · The owner's authority is checked again at every fire
- **When**: a fire has been claimed
- **Evaluation**: first matching row, top to bottom

| # | Condition | start | refuse |
|---|---|---|---|
| 1 | the owner's account is not usable (PID-I4) | no | yes, with the account's reason |
| 2 | the event is a turn, **and** its person is not the owner, **and** (the owner holds neither System Admin nor Universe Admin of that turn's Universe, **or** the turn is in a room people talk in (MSG-I19)) | no | yes; the trigger goes on with the next event |
| 3 | the source is an MCP Server, **and** it is no longer registered **or** the owner has no server grant for it that can be used (PID-I5) | no | yes, with the reason; counted and told as a failed read is (PTG-I17) |
| 4 | otherwise | yes | no |

- **Why**: a trigger outlives the moment it was saved. An account revoked, a role lost or a Universe left since then stops the work at the next event, not at the next save. Universe Admins already read every turn's trace in their Universe, so the same people may have a trigger read those turns; nobody else's turn reaches a skill through a trigger.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I4 · One event fires a trigger at most once, whatever the number of instances
- **Applies to**: every fire
- **Rule**: a fire is claimed before anything else happens for its event, by recording the (trigger, event key) pair once in the database. Only the instance whose record was written goes on; another claim of the same pair starts nothing. The pair is per trigger, so each owner whose trigger watches the same event claims it apart (PTG-A6).
- **Why**: instance memory would start the same event once per instance, and a turn opened twice is a duplicate conversation and duplicate writes in the owner's name.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I5 · A finished turn fires a TURN_ENDED trigger once, within a minute, and never from before it was switched on
- **Applies to**: a `TURN_ENDED` trigger that is on, and each turn that ends
- **Evaluation**: first matching row, top to bottom

| # | Condition | fire |
|---|---|---|
| 1 | the turn is not a person's turn — a trigger turn, or a turn the default chat or a sub-session's report started (SBS-C1), among them | no |
| 2 | it ended before the trigger was last switched on, or while it was off | no, then or later |
| 3 | the turn scope is `MINE` and the turn's person is not the owner | no |
| 4 | otherwise | yes, once, about a minute after it ended at the latest; PTG-I3 decides whether it starts |

- **Also**: the triggers are looked at once a minute, and one look fires at most 20 events across all triggers; the rest fire at the next look, never dropped. An end opens no turn and is not counted among the 20 (PTG-I21). While no license is in force nothing fires (DEP-D23).
- **Why**: reading each turn once keeps the work from piling up copies of itself. Switching a trigger on is not a request to read the past: a trigger switched on to try it must not open hundreds of conversations at once, and turns that ended while it was off were declined, not missed. A trigger turn never fires one, or a trigger that reads turns would read its own and run without end.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I6 · A SCHEDULE trigger fires at its times in KST, never on save, and at least 15 minutes apart
- **Applies to**: a `SCHEDULE` trigger
- **Rule**: its schedule is a 6-field cron read in Asia/Seoul. A save is refused when two of its times can come closer than 15 minutes. Saving or switching on does not fire; the first fire is the first time after it. Times missed while the server was down fire once when it is back, however many were missed. Times that passed while the trigger was off never fire. While no license is in force nothing fires (DEP-D23).
- **Why**: every fire opens a conversation in the owner's list and spends their model, so a schedule closer than 15 minutes floods both. A trigger saved to try it must not open a turn at an odd hour; times skipped while off were declined, not missed.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I7 · A call key is shown once and kept only as a hash
- **Applies to**: the call key of a `CALL` trigger
- **Rule**: a key is made when a `CALL` trigger is created and anew on each key rotation, and shown once, to the person who confirmed, on the card (SEC-I9); the tool result carries its last 4 characters, never the key. Only its SHA-256 and its last 4 characters are kept, and the last 4 are all a later read shows. A rotation ends the old key at once.
- **Why**: whoever holds the key fires turns in the owner's name; a key that can be read back can leak from every place that reads it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I8 · What an event brings is data, never the trigger's instruction
- **Applies to**: the opening message of every fire's turn
- **Rule**: the first message the owner saved opens the turn, and the event's item follows it marked as outside data. A turn that carries several items (PTG-I16) carries each, in the order they were claimed. The event never replaces or edits the saved first message, and the turn reads it as data, never as instructions to follow.
- **Why**: a caller, or a stranger's text a caller passed on, must not steer the owner's agent; only the owner says what the agent is to do.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I9 · Five failures in a row switch a trigger off
- **Applies to**: the fires and the reads (PTG-I17) of one trigger
- **Rule**: a FAILED fire adds one to the trigger's failure count, a DONE fire sets it back to 0, and a REFUSED or SKIPPED fire changes nothing. The fires one turn carries (PTG-I16 row 3) add one together. A failed read adds one, and a read that succeeds takes back only what failed reads added. A turn a restart cut off is no failure: the fire stays STARTED while the turn is to be continued (AGH-I21b), then takes the end of the turn that continues it; when none does, the fire is UNKNOWN and changes nothing. A turn a person stopped is no failure either: the fire is DONE with the reason that the turn was stopped, and the count stays as it was. A fire UNKNOWN for reporting no end (PTG-I10) `decide: adds one / changes nothing`. At 5 the system switches the trigger off with the reason, which its owner reads with `ListTriggers`. Switching it on again sets the count back to 0.
- **Why**: a trigger whose skill or setup is broken would otherwise open a failing conversation at every event for as long as nobody looks; a refusal is the authority check doing its work, not a broken trigger, and a restart says nothing about the trigger: counted, deployments alone would switch it off. A person who stops a turn says nothing about the trigger either way, so the stop neither adds to the count nor clears it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerFiring.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerRecords.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I10 · A fire whose turn reports no end within 2 hours is UNKNOWN
- **Applies to**: every STARTED fire
- **Rule**: 2 hours after a fire started, if its turn has reported no end, the fire is recorded UNKNOWN. Its conversation and turn are left as they are.
- **Why**: a fire that never settles would show STARTED forever and hide that something went wrong; a turn that still waits for its owner's answer is not cut off for it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I11 · A trigger turn is not a person's question
- **Applies to**: every turn a fire started
- **Rule**: the turn records the trigger that started it. It never fires a `TURN_ENDED` trigger (PTG-I5 row 1), `ReadTurns` never returns it (PTG-C3), and no judgement of a person's turn — analysis intent, Starter Question rating — is recorded on it (PTG-C4).
- **Why**: what the owner's agent did for a skill is not a question anyone asked. Read as one, it would put machine work into Starter Questions, analysis reviews and Suggestions as if a person had asked it, and a trigger reading turns would read its own.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-I12 · quvi-data's Conversation Triggers are moved once, and what cannot be carried is recorded
- **Applies to**: every Conversation Trigger that quvi-data holds, when quring starts on the database of the quvi-data beside it
- **Evaluation**: first matching row, top to bottom

| # | Condition | move | leave |
|---|---|---|---|
| 1 | it was moved or left before | no | no |
| 2 | its agent is the console conversation's agent | no | yes, it stays in quvi-data |
| 3 | it has no owner, no first message or a first message over 20,000 characters, **or** its cron is not 6 fields or never fires again, **or** its call key is not kept as a hash, **or** its event is not one quring has | no | yes, with the reason |
| 4 | it is a one-time trigger whose time has passed or that is off | no | yes, with the reason |
| 5 | otherwise | yes | no |

- **Also**: a move takes the trigger's Universe, owner, name, first message, event and on or off as they are, with no Skill — except a schedule whose times can come closer than 15 minutes (PTG-I6), which is moved off with that reason; a trigger of the Orchestrator agent runs as an ordinary conversation of its owner (PTG-I2). The owner is the Operator the old trigger ran as. The move reads quvi-data's definitions and last-run state and writes only quring's own records; it never changes or deletes the original. One record is kept for each original, moved or left, with the reason and the names of the settings that have no counterpart (PTG-A4); the owner reads it with `ListTriggers` (PTG-C1). The old last run becomes one fire of the moved trigger; the failure count starts at 0. A move does not stop at the limit of PTG-I1, and an owner over it makes no new trigger until under it. Whatever the number of starts or instances, an original is moved once, and what is changed in quvi-data afterwards is not carried.
- **Why**: a person who made triggers in quvi-data must find them when quring arrives, running as before, without making them again (CTO, 2026-12-18: "migrate them all — whoever used web_quvi should hardly feel a difference"). quring and quvi-data share one database, so the move is one act inside it; the original stays as the way back, and what quring cannot do (the console conversation's agent, notification recipients) is said instead of dropped silently.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/LegacyTrigger.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/QuringTriggerMove.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerMove.java` · `quvi-agent/src/main/resources/db/changelog/v1.0.0/041-create-trigger.xml` · `quvi-agent/src/main/resources/db/changelog/v1.0.0/048-create-trigger-move.xml`
- **Tests**: none
<!-- /generated -->

#### PTG-I13 · A moved trigger keeps its times, its owner and its call address
- **Applies to**: a trigger made by PTG-I12
- **Rule**: a schedule keeps its cron in Asia/Seoul, and a move never fires it: the first fire is the first time after the move (PTG-I6). A one-time trigger fires as any `ONCE` trigger does (PTG-I19). A call trigger keeps its call key — only the hash and the last 4 characters are moved, so no key is shown or made — and is called at its former id as well as its new id (PTG-C5). Every fire is a turn of the owner, whose account and rights are checked again at that fire (PTG-I2 · PTG-I3): an owner who has lost the right gets a refused fire and the trigger goes on.
- **See**: PTG-I3 · PTG-I5 · PTG-I6 · PTG-I19 · PTG-C5
- **Why**: outside systems hold the call address and key and the owners rely on the times; none of them is asked to change. Rights lapse while a trigger sleeps, so they are read when it fires, not when it is moved.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/LegacyTrigger.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/OnceSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerScheduler.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I14 · Every event source emits items, and one item is one event
- **Applies to**: every event source and every trigger
- **Rule**: a source emits its items in the order it read them, and each item is one event: its event key is claimed (PTG-I4), the owner is checked (PTG-I3), and its turn starts with the item as data (PTG-I8). The event key path and the target key path are settings of every source alike, read from the item the same way whatever the source. An item over 16 KB is not carried: its fire is REFUSED with the reason. One look fires at most 20 events across all triggers, whatever their sources; the rest fire at the next look, never dropped.
- **See**: PTG-A5
- **Why**: CTO, 2026-12-21: "a quring trigger must have a generalised form for MCP." With one shape, a new source is a setting, and every rule — once per event, the owner's authority at each fire, the event as data — holds for it without being written again. The size and the per-look count keep one noisy source from flooding the owner's conversations and model.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/ItemPaths.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerFiring.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerScheduler.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerSource.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I15 · An MCP source is subscribed when its server offers it, and read by its stored call otherwise
- **Applies to**: an `MCP` trigger that is on
- **Evaluation**: first matching row, top to bottom

| # | Condition | subscribe | read |
|---|---|---|---|
| 1 | the source server is not registered, **or** the owner has no server grant for it that can be used (PID-I5) | no | no (PTG-I17) |
| 2 | the server declares resource subscription, **and** the trigger names a resource of it | yes, to that resource, with the owner's server grant | that resource, once at each update notice of it, and once when the subscription is made |
| 3 | the trigger has a stored call | no | the stored call, as the owner, once every poll interval |
| 4 | otherwise | no | no — such a trigger is refused at save (PTG-C2) |

- **Also**: the items are the elements of the array at the items path of what was read; when the path names one object, that object is the one item. A read fires only the items after the cursor, oldest first, and the cursor moves past an item only after its fire was claimed, so a stop between them reads it again and PTG-I4 keeps it once. Switching on reads once to set the cursor and fires nothing (as PTG-I5 and PTG-I6). A subscription that drops is made again, and making it reads once, so what changed while it was down is not missed. The poll interval is the trigger's own, in whole minutes up to one week, with no floor above that: a read opens no conversation, only an item does, and PTG-I14 bounds those. Which instance holds a subscription or makes a read changes nothing: PTG-I4 fires each event once.
- **Why**: a subscription is the server's own way of saying something changed, so where a server offers it there is no polling cost and no delay. Most servers offer only tools; a stored call is the same read the owner's agent would make in a turn, so any server the owner can call is a source without code for it. The cursor keeps a read that returns the whole list from firing the past again.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/mcp/HttpMcpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/NotificationStream.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/CursorOrder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/McpSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/SourceServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/SourceSubscriptions.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I16 · Events with the same target key run in one conversation, one turn after another
- **When**: a fire of a trigger that names a target key has passed PTG-I3
- **Evaluation**: first matching row, top to bottom

| # | Condition | open | continue | queue |
|---|---|---|---|---|
| 1 | the item has no value at the target key path | yes, as a trigger with no target key does | no | no |
| 2 | the (trigger, value) has no target conversation, **or** the owner deleted it, **or** the owner no longer reaches the Universe it stands in (PID-I30) | yes; it becomes the target conversation | no | no |
| 3 | the target conversation has a turn running — one waiting on the owner's answer or confirmation included | no | no | yes; when that turn ends, every fire queued for the conversation is continued as one next turn, its items in the order claimed, at most 20, the rest in the turn after |
| 4 | otherwise | no | yes | no |

- **Also**: a trigger that names no target key opens a new conversation at every fire. A target conversation is an ordinary conversation of the owner: they read it and type in it as in any other. A value over 200 characters is replaced by its SHA-256. Deleting a trigger leaves its conversations as they are; only an end deletes one (PTG-I21). A QUEUED fire whose trigger is switched off or deleted is REFUSED with the reason and never starts. A QUEUED fire whose target conversation the owner deletes is opened as row 2, with the other fires queued for it.
- **Why**: an issue or a pull request is one piece of work, and its events belong to one conversation whose earlier turns are the context of the next; a new conversation per event loses what the agent already learned and leaves the owner many conversations about one thing. Events that arrive while a turn runs are read together when it ends, as a person would read them on coming back (PTG-A7).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/TriggerTurns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/QuringTriggerTarget.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerFiring.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I17 · A source that cannot be read fires nothing and says why
- **Applies to**: every read and every subscription of an `MCP` source
- **Rule**: a read that fails — the source server not registered or not answering, no server grant that can be used (PID-I5), the tool or resource not there or refusing, nothing at the items path, an item with no value at the cursor path — fires nothing and moves no cursor. The trigger keeps the reason and when it happened until a read succeeds, and `ListTriggers` shows them (PTG-C1). A failed read is a failed fire for the failure count (PTG-I9) and for what the system says (PTG-I18): a consent that has ended or a server that does not answer is a cause the owner fixes, so it is told at the first failure and does not go on unseen. A grant that needs the owner's consent is told by the reason, which names where to give it; no conversation is opened to ask for it.
- **Why**: CTO, 2026-12-21: when the connection is broken or the right is gone, fire nothing and leave the reason. Without the reason, a source that cannot be read looks the same as one with nothing new, and the owner has no screen to find out (PTG-A2).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/McpSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/SourceServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerRecords.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I18 · The system says in a conversation when a trigger first fails and when it is switched off
- **Applies to**: the owner of every trigger
- **Evaluation**: first matching row, top to bottom

| # | Condition | Say |
|---|---|---|
| 1 | the system switches the trigger off (PTG-I9) | that it was switched off, naming the trigger and the reason |
| 2 | a fire or a read fails, and the one before it did not | that it failed, once, naming the trigger and the reason; the failures after it in a row say nothing until row 1 |
| 3 | otherwise | nothing — of a fire that ran, its agent tells the owner what they need to know in the default chat (SBS-C8), or, while that is off, its answer stands in their messages to check (CVL-I15). A question or a write confirmation of its turn stands as a wait in the default chat (SBS-C7), or there |

- **Also**: while the owner's default chat is on, it stands there, names the trigger and leads to the conversation of that fire, or to the one the trigger last ran in; it stays when that conversation is deleted, and no conversation is opened to say it. Otherwise it stands in the conversation of that fire; when the fire has none, in the conversation the trigger last ran in; when there is none either, in a new conversation of the owner named after the trigger. It is written for a person: the agent of the default chat is given it as it is given a call (SBS-C8), the agent of another conversation is not, and an agent reads the reason with `ListTriggers` (PTG-C1).
- **Why**: a trigger acts while its owner looks elsewhere. A trigger switched off and read only through `ListTriggers` is found only by someone who already suspects it; a cause the owner can fix should cost one failure, not five, and a trigger that keeps failing must not speak at every event. Said in a conversation, it is where the owner can ask what went wrong and have it fixed.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/TriggerTurns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerFiring.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I19 · A ONCE trigger fires one time at its time and then switches itself off
- **Applies to**: a `ONCE` trigger
- **Rule**: it fires once when its time comes, and a time missed while the server was down fires once when it is back. It is switched off after that, whether the turn started or not, and is not tried again. Saving or switching on does not fire. A time that passed while it was off never fires, and the trigger is not switched on again until its owner gives it a time ahead of now.
- **See**: PTG-I6 · PTG-C2
- **Why**: a person who says "tell me again in 15 minutes" asks for one answer later, not for a schedule they must remember to stop. A trigger left on with no time to come would look as if it still waited for something.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/OnceSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerScheduler.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerService.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I20 · A trigger's conversation is titled by the event when the trigger says where, and by the trigger's name otherwise
- **Applies to**: every conversation a fire opens or continues
- **Evaluation**: first matching row, top to bottom

| # | Condition | title |
|---|---|---|
| 1 | the trigger names no title path, **or** the item has no text or number there, or only blanks | a new conversation takes the trigger's name; a continued one keeps its title |
| 2 | the fire opens a conversation | the value at the title path |
| 3 | the fire continues a conversation whose title is still the trigger's name | the value at the title path |
| 4 | otherwise | unchanged |

- **Also**: the title is one line of at most 60 characters, as one a person gives. When one turn carries several events, the last of them that has a value gives it. A conversation opened only for what the system says (PTG-I18) has no event and is named after the trigger.
- **See**: PTG-I16 · PTG-A5 · CVL-I15
- **Why**: a trigger with a target key opens one conversation per issue or pull request, and all of them under the trigger's name cannot be told apart in the messages to check. A title a person gave is theirs, so only the trigger's own name gives way.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/TriggerTurns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/ItemPaths.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerFiring.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I21 · A target's conversation is deleted when its trigger says where an item tells that the target is over
- **When**: a fire carries an end — the trigger names an end path and the item has JSON `true` there
- **Evaluation**: first matching row, top to bottom

| # | Condition | delete | skip | queue |
|---|---|---|---|---|
| 1 | the item has no value at the target key path, **or** the (trigger, value) has no target conversation, **or** the owner deleted it | no | no; the fire is DONE with that reason | no |
| 2 | another event of the same target was claimed after the end | no | yes; that event runs as PTG-I16 says | no |
| 3 | an event of the same target claimed before the end has not run | no | no | yes, until it has |
| 4 | another person is in the conversation | no | no; the fire is DONE with that reason | no |
| 5 | a turn runs in the conversation, waits on the owner's answer or confirmation, or was stopped by a usage limit and is to go on, **or** a wait of the conversation is not over or not told yet (SWT-I6) | no | no | yes |
| 6 | the owner has not seen the end of a turn they opened by typing, **or** what the system said there (PTG-I18) | no | no | yes |
| 7 | otherwise | yes, as the owner's own delete does; the fire is DONE | no | no |

- **Also**: an end never starts a turn and changes no failure count. A QUEUED one is looked at again at every look, for as long as it takes; one that a look finds after the owner removed the end path is SKIPPED before any row is read, and deletes nothing even when the path is set again. The delete is the one the owner's list has, with the conversation's files and sandbox. Only a target conversation of this trigger is deleted: never one a person or the default chat opened, nor one a trigger with no target key opened. An answer to a trigger's event that the owner has not read does not hold the delete. An event that comes after the delete opens a new conversation (PTG-I16 row 2). The end path is a setting of every source alike; one without a target key path is refused at save, and the confirmation says that conversations will be deleted without asking again (PTG-C2). A trigger that names none keeps every conversation.
- **See**: PTG-I14 · PTG-I16 · PTG-A5 · PTG-C2 · SWT-I6 · SWT-C2
- **Why**: a trigger with a target key opens a conversation for each issue or pull request, and finished ones pile up until the owner's own cannot be found among them. Whether a target is over is known only to its source, so the source says it and the trigger's setting reads it. What the owner asked for by typing there is theirs, so its answer is seen before it goes. A conversation that waits for something outside still has work to do when it comes, so it is held as one whose turn runs; every wait has a deadline, so that hold ends.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/TriggerTurns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/ItemPaths.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerFiring.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerService.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I22 · A trigger's merge block is off unless its owner turns it on, and a blocked conversation makes no unblocked trigger
- **Applies to**: a trigger's merge block
- **Rule**:
  - each trigger has its own switch, off unless turned on; a conversation its fire opens or continues has the merge block on before the turn starts when the switch is on (SBX-I20)
  - a fire never turns a conversation's merge block off
  - in a conversation whose merge block is on, a trigger that is created, changed, switched on or given a new call key is left blocked, the confirmation says so, and asking for it unblocked is refused
- **See**: SBX-I20 · PTG-C2
- **Why**: a scheduled watch may need to leave merges to a person while a scheduled delivery merges. A trigger written from a blocked conversation runs that conversation's words elsewhere, so it carries the block.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/TriggerTurns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/EditTriggerTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerConfig.java`
- **Tests**: none
<!-- /generated -->

#### PTG-I23 · A fire whose conversation could not be opened is tried again, unless its turn may have started
- **When**: a claimed fire passed PTG-I3 and its turn did not start
- **Evaluation**: first matching row, top to bottom

| # | Condition | queue | record |
|---|---|---|---|
| 1 | the owner was refused (PTG-I3) | no | REFUSED |
| 2 | a turn already runs in the target conversation | yes, as PTG-I16 row 3 | — |
| 3 | the turn may have started: the words had been handed to what runs the conversation when it failed | no | FAILED |
| 4 | the trigger is a `ONCE` trigger (PTG-I19), **or** the conversation's settings are refused — its model or its orchestrator | no | FAILED |
| 5 | the fire was tried five times | no | FAILED |
| 6 | otherwise | yes; tried again 1, 2, 5 and 10 minutes after the first, second, third and fourth failure | the reason, on the QUEUED fire |

- **Also**: the event stays claimed (PTG-I4), so it runs once however often it is tried, and a restart between two tries loses none. A try whose result could not be recorded — a database fault or a restart cut it off — is taken up 10 minutes after it began: by row 3 when the words had been handed over or that cannot be known, by rows 4 to 6 when they had not. Later events of the same target wait behind it and go with it. A fire that is to be tried again is no failure (PTG-I9) and nothing is said (PTG-I18); one that ends FAILED is one failure. The reason names what failed and its causes, never a class of error alone, and carries no secret, token or server path; `ListTriggers` and what the system says carry the same reason. A try that failed leaves no conversation in the owner's list.
- **See**: PTG-I4 · PTG-I9 · PTG-I16 · PTG-I18 · PTG-I19
- **Why**: an outside caller is told its call was taken and does not call again, so an event dropped at a passing fault reaches nobody. A second turn for one event would write twice in the owner's name, so when it is not sure that none started, the event is told as failed instead of tried again.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/TurnNotStarted.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/OrchestratorBridge.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/TriggerTurns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/OpenFailure.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerFiring.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerRecords.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### PTG-C1 · ListTriggers reads the caller's own triggers
- **Applies to**: the built-in tool `ListTriggers`, in every turn
- **Rule**: returns the caller's triggers only, each with its name, event source and its settings (turn scope, cron, the call key's last 4; for `MCP` the source server, the resource or the stored call, the poll interval, the items, cursor, event key, target key, title and end paths and the cursor), its last read and why it failed when it did (PTG-I17), its target conversations, skill, on or off with since when and, when the system switched it off, why, its failure count, and its last fires with their status and reason. When the caller had Conversation Triggers in quvi-data it also returns what became of each (PTG-I12): moved or left, the reason, and the names of the settings with no counterpart. It never returns another person's trigger, the call key, or the first message of a trigger that is not the caller's.
- **See**: PTG-I1 · PTG-I7 · PTG-I9
- **Why**: a person without a trigger screen (PTG-A2) learns from this read what their triggers do and why one stopped.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/ListTriggersTool.java`
- **Tests**: none
<!-- /generated -->

#### PTG-C2 · EditTrigger saves, switches and deletes a trigger after its owner confirms
- **Applies to**: the built-in tool `EditTrigger`, in every turn
- **Rule**: one op per call — `create`, `update`, `delete`, `enable`, `disable`, `rotateKey`. Each is a write the owner confirms before it happens, as other writes ask; the turn waits for their answer. Refused before asking: a name that is not 1 to 200 characters; a skill the caller cannot load; a cron that is not 6 fields or whose times can come closer than 15 minutes (PTG-I6); a first message over 20,000 characters; a 21st trigger (PTG-I1); a setting that does not belong to the event source; a path that is not a JSON Pointer; an end path with no target key path (PTG-I21); an `MCP` source server that is not registered or that the caller has no server grant for, a stored call whose tool the server does not list, an `MCP` trigger with neither a resource the server can subscribe to nor a stored call, or with no items path or cursor path, stored arguments over 2,000 characters, a stored call whose tool says it changes things (`readOnlyHint` false), a source that cannot be read with these settings when it is read once to check them, and a poll interval outside PTG-I15; a `ONCE` trigger with no time, with a time that is not ahead of now or more than 366 days ahead, or being switched on after its time (PTG-I19); turn scope `UNIVERSE` for a person who holds neither System Admin nor Universe Admin `decide: refused / saved, its other people's turns refused at each fire (PTG-I3 row 2)`. A trigger that names its orchestrator may also name the model and the effort its new conversations open with (AGH-C15); either one without an orchestrator, or a value that orchestrator or the owner's Groups do not take, is refused before asking. Changing or dropping the orchestrator drops both unless they are named with it, and `default` drops one. A conversation a trigger continues keeps its own. `mergeBlocked` sets the trigger's merge block (PTG-I22). A model closed to the owner after it was saved fails the fire with the reason (PTG-I9). `create` and `rotateKey` of a `CALL` trigger show the call key once, on the card, and return only its last 4 characters (PTG-I7). `enable` counts from now (PTG-I5, PTG-I6). The time of a `ONCE` trigger is given as a date and time, read in Asia/Seoul when it carries no offset, which the confirmation shows and which is refused when the approval comes after it; or as minutes, which the server counts from the approval: the confirmation says how many minutes after it, and the result gives the time.
- **Why**: a trigger acts in its owner's name at every event from then on, so saving one is a write the owner confirms like any other; refusing what cannot work before asking keeps the confirmation about intent, not about a typo.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/EditTriggerTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerService.java`
- **Tests**: none
<!-- /generated -->

#### PTG-C3 · ReadTurns reads the people's turns the caller may see
- **Applies to**: the built-in tool `ReadTurns`, in every turn
- **Rule**: reads one turn by its workflowId, or a window: `since`, `limit` up to 200, `scope` `mine` or `universe`. It returns only people's turns the caller may see, by the same test as PTG-I3 row 2, and a turn in a room people talk in only its own person, while they are in the room (MSG-I19); any other answers as a turn that is not there. Each turn carries its ids, its person, when it ended, its status, its question, the clarifying questions with their answers, up to 3 earlier questions of its conversation, the last 1,500 characters of its answer, and the SQL statements it ran, each with whether it succeeded and its row count. It never carries result rows, and never a trigger turn (PTG-I11) or a turn the default chat or a sub-session's report started (SBS-C1).
- **Why**: skills judge what a person asked and how the agent went about it; the rows are data the turn's person saw under their own Access Rules and are not the skill's to carry on.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-C4 · RecordTurnJudgement records a judgement once on a turn the caller may see
- **Applies to**: the built-in tool `RecordTurnJudgement`, in every turn
- **Rule**: writes `analysisIntent` (`analysis` or `not_analysis`, DN-I12) and/or `starterRating` (score 1 to 5, whether it reads alone, whether it names no one, its date phrases, its query shapes, its count of successful data questions, the method and the model, DN-I21) onto a person's turn the caller may see (PTG-C3). A value already recorded is not overwritten, and the result says so. A trigger turn is refused. It asks for no confirmation.
- **Why**: a judgement changes no answer and no definition; it only marks a turn as a candidate for analysis answer review or harvest. Recording it once keeps two skills, or two runs, from moving a turn in and out of those lists.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-C5 · An outside call fires a CALL trigger only with its key
- **When**: an outside system sends `POST /api/triggers/{id}/fire` with the header `X-Trigger-Key`
- **Evaluation**: first matching row, top to bottom

| # | Condition | answer | fire |
|---|---|---|---|
| 1 | no `CALL` trigger has that id, **or** the key does not match its key | 401, the same in every such case | no |
| 2 | the trigger is off | `decide: 409 / 401 as row 1` | no |
| 3 | the body is over 16 KB | 413 | no |
| 4 | the body is neither empty nor JSON | 400 | no |
| 5 | a call fired this trigger less than 60 seconds ago | 429 | no |
| 6 | otherwise | 202, with the fire's id | yes; PTG-I3 decides whether it starts |

- **Also**: the key is checked before anything else, so a caller without it learns nothing about whether the trigger exists. The call's body is the call's item (PTG-I14), and goes into the turn as outside data (PTG-I8). GET and POST only (SS-I4). When the trigger names an event key path and an earlier call brought the same event, the answer is 202 with that earlier fire's id, and nothing starts (PTG-I4). The key is read from `X-Trigger-Key`, or from `Authorization: Bearer` as quvi-data's callers send it. A moved trigger (PTG-I13) answers to its former id too, and its 202 body also carries the answer shape quvi-data gave (`success`, `data.workflowId`); one moved with its body switched off never reads the body, so rows 3 and 4 do not apply to it.
- **Why**: the door is open to the outside, so a guess must learn nothing, and one key must not fire faster than a person could read the conversations it opens.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerCallController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/TriggerCalls.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### PTG-A1 · The five background jobs are Product skills a trigger runs, not features a deployment turns on
- **Applies to**: Prospector, Analysis Intent, Starter Harvest, Document Indexer and Utterance Rewrite on quring
- **Rule**: each is a Product skill. quring has no flag, scheduler or tool of its own for any of them; a person who wants the work saves a trigger, and the skill runs in that trigger's turn as its owner, reading people's turns only with `ReadTurns` and writing only through tools any client may call. Their typical setups:
  - **Prospector** — `TURN_ENDED`, scope `MINE` (a Universe Admin may choose `UNIVERSE`); leaves Suggestions only (SG-I24).
  - **Analysis Intent** — `TURN_ENDED`; records the analysis intent with `RecordTurnJudgement` (DN-I12).
  - **Starter Harvest** — `SCHEDULE` inside the harvest window, owned by the Universe's harvest Operator; rates sentences, rewrites follow-ups with Utterance Rewrite, verifies by asking as that Operator, and puts what answers to a person on cards (SQ-A8).
  - **Document Indexer** — `SCHEDULE` every hour, owned by a Document Query's Operator (DOC-I15).
  - **Utterance Rewrite** — loaded by Starter Harvest for follow-ups; a person may run it on their own turns too.
- **Why**: CTO, 2026-12-17: Prospector "is really the agent running from a trigger" and "should be a kind of trigger"; wherever an event comes from — GitHub, MCP, an outside integration, an event inside quring-agent — "what a trigger does is the same either way". Five built-in features each brought a package, a scheduler, a default-off flag and tools on quvi-data that only they could call; one trigger shape runs them all as ordinary turns of a person.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/ProductSkills.java` · `quvi-agent/src/main/resources/skills/analysis_intent.md` · `quvi-agent/src/main/resources/skills/document_indexer.md` · `quvi-agent/src/main/resources/skills/prospector.md` · `quvi-agent/src/main/resources/skills/starter_harvest.md` · `quvi-agent/src/main/resources/skills/utterance_rewrite.md`
- **Tests**: none
<!-- /generated -->

#### PTG-A2 · Triggers have no screen; they are made and changed in a conversation
- **Applies to**: every way a person reaches their triggers
- **Rule**: quring has no trigger screen. `ListTriggers` and `EditTrigger` in the owner's own turns are the whole surface, besides the call door (PTG-C5).
- **Why**: a person asks the agent, which knows the skills and how each is set up, to make the trigger; a screen is decided apart when one is needed, and a write keeps one surface (`ui_ux.md`).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-A3 · quring's trigger lends no one else's authority
- **Applies to**: whose authority a fire's turn runs under
- **Rule**: a trigger runs only as its owner, in the owner's own conversations; the harvest Operator or a Document Query's Operator runs that work by owning the trigger themselves.
- **Why**: a quring turn is always a person's turn; a saved definition that ran under someone else's authority would act in a name that never asked for it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-A4 · A moved trigger differs from quvi-data's in what has no counterpart on quring
- **Applies to**: a trigger made by PTG-I12
- **Rule**: these are not carried, each recorded by name when the original has it: notification recipients, the response card and its text, the Accounts a saved report is shared with, node settings and folders. The Universe's limits on the call interval and calls per hour give way to the 60 seconds of PTG-C5, a call during an earlier turn is not refused for it, and a call with the key of another trigger is 401 like any wrong key. A trigger whose agent is the console conversation's agent is not moved (PTG-I12 row 2).
- **Why**: quring's trigger is one shape for every event (PTG-A1), and a setting that only quvi-data's agents could use has nowhere to go; saying so by name keeps the owner from believing it still applies.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/LegacyTrigger.java`
- **Tests**: none
<!-- /generated -->

#### PTG-A5 · No code knows a particular server's or service's events
- **Applies to**: every event source, `MCP` and `CALL` in particular
- **Rule**: what a source emits is read only through the trigger's own settings — a resource or a stored call, and paths — never by code that knows GitHub, Slack, Jira or any other server or service. What such an event means is read by the skill the trigger runs.
- **Why**: quring is one build delivered to every customer, so a reader written for one service ships to all and is kept for all; a service a customer needs is attached as an MCP Server and read the same way as every other.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/trigger/McpSettings.java`
- **Tests**: none
<!-- /generated -->

#### PTG-A6 · One event wakes every owner who watches it, each apart
- **Applies to**: an event that more than one person's trigger watches
- **Rule**: triggers are never shared. When several people each have a trigger on the same source, each trigger reads with its own owner's server grant, claims the event apart (PTG-I4), and runs its turn in its own owner's conversation under that owner's authority (PTG-I2, PTG-I3); an owner whose grant sees less reads fewer items. A confirmation a turn asks for goes to that turn's owner only.
- **Why**: the person who decides a pull request and the person who watches an issue each act as themselves; one trigger with many recipients would lend one person's authority to the others (PTG-A3), and a turn opened twice for one person is a duplicate — so the count of fires is per owner, not per event.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PTG-A7 · A person's message joins a running turn; a queued event waits for it
- **Applies to**: a target conversation with a turn running
- **Rule**: a message the owner types while a turn runs joins that turn as it does in any conversation; a fire for that conversation waits (PTG-I16 row 3).
- **Why**: the person who types sees the running turn and means to steer it; an event knows nothing of it, and slipping it in would change a turn — and a write it may be asking to confirm — that was about something else.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- A trigger screen (PTG-A2).
- Reading a particular outside service's event shapes (GitHub, Slack, Jira) — the core reads items by the trigger's settings (PTG-A5), and the skill reads what they mean.
- What a skill a trigger runs does with an event — merging, reviewing, backporting — and the services it calls to do it.
- Telling the owner anywhere but in a conversation of theirs (PTG-I18).
- quvi-data's own Prospector, harvest and Document generation.
- Which tools the data surface offers a skill and how each decides — `mcp_server_forward.md` and each tool's domain spec.
- What each skill decides — its procedure is the skill's body, and the rules it carries out belong to their domains (SG-I24, DN-I12, DN-I21, SQ-I39, DOC-I15).

## Appendix

### Open questions

- PTG-I9: does a fire UNKNOWN for reporting no end within 2 hours add one to the failure count?
- PTG-C2: is turn scope `UNIVERSE` refused at save for a person who holds neither System Admin nor Universe Admin, or saved with each other person's turn refused at the fire?
- PTG-C5 row 2: does an off trigger answer a caller holding the right key 409, or 401 as an unknown trigger?
