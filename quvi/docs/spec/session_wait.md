# Waiting for something outside — Business Intent

> ID prefix: SWT
> Related: `quring_trigger.md` (PTG-I8 — outside text is data · PTG-A5 — no code for one service · PTG-I15 — the stored call) · `sub_session.md` (SBS-I10 — the queue this one stands beside · SBS-C4 — turns without the person) · `quring_identity.md` (PID-I5 — the person's server grant) · `conversation_list.md` (CVL-I15 — messages to check · CVL-A1 — background) · `sandbox.md` (SBX-I5, SBX-I19 — the container's life) · `messages.md` (MSG-I19 — the rooms an agent reads)

## 1. Purpose / Why

An agent often asks its person to do something elsewhere — approve, merge, sign, upload — or needs something elsewhere to finish, and then ends its turn. Without this domain it learns of the outcome only when the person comes back and says so, though a server the person has attached knows it. Here a conversation registers one thing it waits for, and hears of it as its next turn. The thing is a value a server tells, the end of a command the agent leaves running in the conversation's sandbox, another session of the person ending its work, a message from someone else in a room, a time, or the person's own decision: work that goes on after the turn is the same to the person whichever orchestrator runs it. What is registered is also the record of what a session waits for, which the default chat reads (SBS-C13). A Conversation Trigger is the other half of the same reading: it is a standing definition that acts at every event, saved on a card. A wait belongs to one conversation, ends at the first answer, and changes nothing outside.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| waiting | The wait is registered and read again and again. |
| ready | The wait has ended with an outcome that the conversation has not been told. |
| told | A turn of the conversation carried the outcome. |
| dropped | There is no conversation to tell any more. |
| cancelled | The person's agent called it off before it was told. |
| ending | It was called off, and its left command has not been ended yet. |
| met | Outcome: the value became one of the values waited for. |
| expired | Outcome: it was read at the deadline and had not. |
| unreadable | Outcome: it could not be read for an hour, or at the deadline. |
| gone | Outcome: a left command is no longer there and left no exit code, or a room can no longer be read for the person. |

### Actions

| Action | Meaning |
|---|---|
| register | Keep a wait for the conversation and the person of the turn that asks. |
| read | Call the wait's tool once with the person's server grant and look at the value at its path. |
| end | Give a waiting wait its outcome. |
| tell | Open the conversation's next turn with the outcome. |
| drop | Give up a wait whose conversation is gone. |
| cancel | Give up a wait because the agent of its conversation says so. |
| settle | Take a wait for the person's decision as told, because their words are the news. |

### Other terms

- **Wait**: one thing one conversation waits for — a line saying what, a source server, a read tool of it with its arguments, a path to one value in what it returns, the values that end it, how often to read, and a deadline.
- **Source server**: a registered MCP Server, called only with the person's own server grant.
- **Room wait**: a wait for messages that people other than its person write in one room, after a place in it that the wait keeps.
- **Left command**: a command started in the conversation's sandbox for a wait, which goes on after the turn that started it.

## 3. Invariants

#### SWT-I1 · Only what a conversation registered comes to it, once, as its next turn
- **Applies to**: every wait
- **Rule**: a wait is told in the conversation that registered it and in no other, whichever kind of conversation it is, the default chat included. It ends once and is told once; one that was told but not yet recorded as told is told once more. Nothing that no wait names is told. The turn runs as the person who registered it, with their identity, model, tools and permissions, and a write in it asks them for confirmation as in any other turn.
- **See**: SBS-I10
- **Why**: a person who is told of every merge stops reading, and an agent that is told of none has to be told by the person.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SessionWaitStore.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I2 · What is waited for is a value read as the person from a tool that only reads
- **Applies to**: register · read, of a wait on a source server; not of a left command (SWT-I8), of what the app itself knows (SWT-I9) nor of a room (SWT-I11)
- **If all**:
  - the source server is registered and the person has a server grant for it
  - it lists the tool and says that the tool only reads
  - no Group of the person closes the tool or has it ask first
  - one read finds a single value at the path
- **Then**: register the wait. No confirmation is asked.
- **Otherwise**: it is refused with the reason, and nothing is registered.
- **Also**: no code knows a particular server or service; what to read, where the value stands and which values end the wait are the wait's own.
- **See**: PTG-A5 · PTG-I15
- **Why**: a wait changes nothing but the conversation it is in, so a card would ask about nothing. For the same reason a tool that does not say it only reads is refused here, where a trigger's card would have had a person look.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/trigger/McpWaitSource.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I3 · What happened before it was registered is not missed
- **When**: a wait is asked for
- **If all**:
  - the read made then finds one of the values waited for
- **Then**: register nothing; the answer says at once that it has happened.
- **Otherwise**: register the wait. The same wait asked for again in the same conversation by the same person is the one that stands.
- **Why**: a person can act between the request and the registration. A wait compares where the thing stands and not what happened since, so no moment falls between the two.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I4 · A wait outlives the turn, the instance and the deployment
- **Applies to**: every wait that is waiting or ready
- **Rule**: it is kept in the database. After a restart it goes on from there, and a read missed meanwhile is made once. Of several instances one makes each read and one tells it. While no license is in force nothing is read or told, and it goes on afterwards.
- **Why**: a person may act days later, and a deployment is often the very thing they were asked for.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionWaitRepository.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I5 · How a wait ends
- **Applies to**: a read of a waiting wait
- **Evaluation**: first matching row, top to bottom

| # | Condition | end |
|---|---|---|
| 1 | the conversation is gone for the person: deleted, left, or in a Universe they no longer reach | no; drop, with every other wait of theirs there, and it is not read |
| 2 | the value is one of those waited for | yes: met, also at the deadline |
| 3 | the read failed, **and** the deadline has come **or** reads have failed for an hour | yes: unreadable, with the reason |
| 4 | the read failed | no; the reason is kept, and it is read again at the next interval |
| 5 | the deadline has come | yes: expired, with the value read |
| 6 | otherwise | no |

- **Also**: the last read is made at the deadline and not before it. A read that works starts the hour over.
- **Why**: a wait nobody hears of again looks like one that still runs, so every end is told. That a server did not answer says nothing about the thing itself: told as "it did not happen" it would be false. An hour is longer than a server's own redeploy and short enough for an ended consent to be mended the same day.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I6 · When an ended wait is told
- **Applies to**: a wait that is ready
- **Evaluation**: first matching row, top to bottom

| # | Condition | tell |
|---|---|---|
| 1 | the conversation is gone for the person | no; drop. No conversation is opened for it |
| 2 | a turn runs there, one waiting on the person's answer or confirmation included | no; it is told when the turn has ended |
| 3 | as many turns in a row as SBS-C4 allows were opened by news, and neither the person nor the default chat said anything in between | no; it is told after the next turn one of them opens. Where its turn would be reported (SWT-I10), the default chat is told once that it is held back |
| 4 | otherwise | yes; all that is ready for the same person, at most 20, in one turn — what was asked for by voice and the rest in turns of their own (QAP-C24) |

- **Also**: news from sub-sessions and news of waits are counted together for row 3, and never open a turn of one conversation at the same time. Until its waits are told, dropped or cancelled, a trigger does not delete a conversation whose target is over (PTG-I21).
- **See**: SBS-C4 · SBS-I10 · PTG-I21 · QAP-C24
- **Why**: news read into a running turn would change work half done. Without row 3 an agent that answers each piece of news with a new wait would go on with nobody looking.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I7 · What the outside said is data
- **Applies to**: tell
- **Rule**: the value read, the reason of a failure and the line the wait was registered with reach the agent marked as data, and nothing in them can end the mark. The turn is not a person's turn: it fires no `TURN_ENDED` trigger, `ReadTurns` does not return it, and its text is not taken for the person's words. The screen says there that news of a wait came, without the text sent to the agent, and does not offer to edit it.
- **See**: PTG-I8 · PTG-I11 · SBS-I9
- **Why**: the text was written by someone beyond the server. Read as an instruction it would act in the person's name.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionMessages.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I8 · A command left in the sandbox is waited for like anything outside
- **Applies to**: a wait for a left command, whichever orchestrator runs the conversation
- **Rule**:
  - the command is started when the wait is registered, and only where the sandbox's shell runs processes. It is refused where a Group of the person closes the shell or has it ask first. No confirmation is asked, as none is for a command in the shell. The same command is not started twice while it runs
  - it reaches what a command of the conversation's shell reaches (SBX-I14, SBX-I15), after the turn too; only the remote server commands need a running turn (RD-I11)
  - it ends met when the command exits, whatever the exit code, and gone when the command is no longer there and left none. A sandbox that does not answer is a failed read (SWT-I5), not an end
  - when the sandbox is started again or replaced (SBX-I5), what ran in it is gone, so its commands are read at once and not at their next interval. One that had exited before is told with its exit code
  - what is told carries the exit code and the end of the output, marked as data (SWT-I7)
  - while it is waited for, its sandbox is not stopped for being idle. When the wait is cancelled or reaches its deadline, the command is ended
  - where the sandbox is on another instance or does not answer at the cancel, the wait is over at once and the instance that has the sandbox ends the command as soon as it can. It tries for an hour
  - when another person's turn ends what runs in the sandbox (SBX-I19), a command that had ended by then is still told; the wait of one that had not is dropped, and the line that turn begins with is its news
  - where instances do not share a sandbox, the one that has it reads. Another reads only when that one has missed its reads for some minutes, so that the end is told even then
- **See**: SWT-I4 · SWT-I5 · SWT-I7 · SBX-I5 · SBX-I19 · PID-I31 · CVL-I3
- **Why**: an orchestrator that keeps background work of its own goes on by itself and the others do not, and the person cannot be expected to know which one runs. Telling the dropped one as its person's turn would end in turn what the other person's turn had started.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerExecutor.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I9 · Another session, a time and the person's decision are waited for without a server
- **Applies to**: a wait on what the app itself knows
- **Rule**:
  - another session of the person: it ends met when nothing runs there, it asks the person nothing, and it waits for nothing itself; also when it is deleted. The value says how its last turn ended
  - a time: it ends met at that time, which is its deadline
  - the person's decision: it is settled by the person's next words in the conversation, or by those the default chat says there for them. At the deadline it ends expired
  - an answer to what the conversation asked by an Ask Order (ASK-I11): registered by asking, not by `WaitFor`. It ends met when the ask is answered, a decision was sent and whether it was taken is not known, nobody can be asked, it is taken back, or everyone was asked without an answer; after this last the app waits on for a late answer
- **Also**: a session the person takes no part in answers as one that does not exist. A wait on the default chat, on the conversation itself, or on a session that directly or through others waits for this one, is refused. What has happened already is answered at once and not registered (SWT-I3). A settled wait opens no turn of its own.
- **See**: SWT-I3 · SWT-I5 · SBS-I3
- **Why**: work handed over in parts goes on when another part has ended, and no server tells that. Two sessions that wait for each other would both stand still until a deadline. A decision has no place to be read, but unrecorded it looks like work that is over; and the words that decide it open a turn anyway, so news of them would be told twice.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SessionWaitStore.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I10 · What comes of handed-over work's wait goes where its result went
- **Applies to**: tell, in a sub-session
- **If all**:
  - a wait told in the turn was registered in a turn whose result is reported to a default chat (SBS-C1)
  - that conversation is still the person's default chat, and it is on
- **Then**: tell it in a handed turn: its result and its questions are reported there.
- **Otherwise**: what comes of it stays in the session.
- **See**: SBS-C1 · SBS-A1 · SWT-I6
- **Why**: a turn that ends with "I go on when it is merged" is half of the work that was handed over. If the other half stayed in the session, the default chat would take the work for standing still, or its person would have to go and look.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SWT-I11 · Someone's answer in a room is waited for, and comes with its words
- **Applies to**: a room wait
- **Rule**:
  - it is registered only on a room the person's agent may read at that moment (MSG-I19), and never in a session given fewer tools. Any other room is refused as one that is not there. No confirmation is asked
  - what counts is a message another person wrote after the wait's place, and not taken back. The person's own messages, an agent's answers and room events do not count. The place is the message the agent names, or else the person's own last message there, or else, where they never wrote, the moment of registering
  - it ends met once 10 seconds passed since the last message that counts, or a minute since the first, or at the deadline when any is there. A message in a room has the waits on it read at the app's next look and not at their next interval
  - whether the person's agent may read the room is asked again at every read and again when the news is told. When it may not, the wait ends gone, and what is told holds no word of the room and does not say why
  - the news carries the messages as they are when it is told, at most 20 and each up to 2,000 characters, marked as data (SWT-I7), and says when there are more. What the wait itself keeps is the room and the place, never a word of it. When every message was taken back by then, the news says that
  - a conversation has one wait on a room for a person. Asked for again without a message named, the one that stands stays; with one, the new wait takes its place
- **Also**: telling marks nothing read (MSG-I9). An answer to it is written as any message is (MSG-I23).
- **See**: SWT-I3 · SWT-I7 · MSG-I9 · MSG-I19 · MSG-I23
- **Why**: an agent that asked a colleague for its person learned of the answer only when that person told it to look. The words come with the news because only the default chat can read a room, while every conversation can send to one. People answer in several short messages, and a turn at the first would act on half an answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### SWT-C1 · WaitFor registers, lists and cancels the waits of its own conversation
- **Applies to**: the built-in tool `WaitFor`, in every turn a person started, a trigger's and a report's turns included
- **Rule**: `start` takes the line, the server, the tool and its arguments (up to 2,000 characters), the path, 1 to 20 values, the minutes between reads (1 to 1,440, 1 when left out) and the hours to wait (1 to 8,784). For a left command it takes the line, the command and the hours only, and answers with the file its output goes to. For another session or the person's decision it takes the line, that and the hours; for a time, the line and the time; for a room, the line, the room, the message to count after when one is named, and the hours, and where messages are there already (SWT-I3) it answers with them. One wait is for one thing. `list` gives what this person still waits for here, with the last value, the deadline and why it cannot be read when it cannot; a left command is looked at then, so that one that is gone is not listed as running. `cancel` ends one of those, also one that ended and was not told. Another conversation's or another person's wait answers as one that is not there. A sub-agent does not have the tool, and a room between people cannot wait. A session given fewer tools still has it, for what needs no server and no room, and for a command where it has the shell.
- **Why**: waiting is the conversation's own business. A person who asks "what are you waiting for?" is answered in the conversation that waits.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/WaitForTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/WaitTools.java`
- **Tests**: none
<!-- /generated -->

#### SWT-C2 · The deployment's limits
- **Applies to**: register
- **Rule**: the deployment may set the days a wait lasts when its hours are not said — 7 unless changed, 0 for the longest a wait may be given (8,784 hours) — and the most waits one conversation may have at once, which is no limit unless set. A wait over a set limit is refused with the number.
- **Why**: a wait costs one small read a minute, so nothing has to hold it back; a deployment whose servers feel it sets a limit. A deadline by default is what tells the person of a thing everyone forgot, and no wait is without one: it holds the deletion of its conversation (PTG-I21).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### SWT-A1 · A wait is not a Conversation Trigger that points at a conversation
- **Applies to**: a wait, against an `MCP` trigger
- **Rule**: a trigger is saved on a card, counts among its owner's 20, reads a list of events past a cursor, never fires on what was there before it was switched on, and goes on until switched off. A wait has none of these. They share how a server is read.
- **Why**: each of a trigger's rules is right for something that acts at every event from then on, and wrong for one question asked once.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java`
- **Tests**: none
<!-- /generated -->

#### SWT-A2 · A wait registered in a turn the person started in a sub-session is told there only
- **Applies to**: a wait in a sub-session whose turn is not reported, against one in a handed turn (SWT-I10)
- **Rule**: what comes of the first stays in that session (SBS-C1 row 4), and what comes of the second goes to the default chat, though both stand in one session.
- **Why**: a turn belongs to who started it, and nobody in the default chat asked for the first.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionWaits.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- What any server offers to be waited for, and what its values mean.
- Being called by an outside system: a `CALL` trigger does that (PTG-C5).
- Work that starts by itself at a time in a conversation of its own: a `ONCE` trigger (PTG-I19).
- Work that starts at every new message of a room: that would be a source of a Conversation Trigger.
- A screen for waits: they are made, listed and cancelled in the conversation.
