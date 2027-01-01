# Default chat and sub-sessions — Business Intent

> ID prefix: SBS
> Related: `conversation_list.md` (CVL — what a list row says) · `conversation_model.md` (CNM-I19 — a conversation is shown only to its participants) · `quring_trigger.md` (PTG-I8 — outside text is data · PTG-I16 — the queue this one follows) · `orchestrator_adapter.md` (AGH-C16 — the orchestrator a session runs on · AGH-I31 — built-in tools reach every orchestrator · AGH-I35 — tool names) · `quring_identity.md` (PID-I30 — the Universe a conversation stands in)

## 1. Purpose / Why

A person's default chat is a session that manages their other sessions. Someone who keeps to one conversation need not learn what a session is; someone with hundreds forgets which one was given what, sends words to the wrong one, or asks twice for the same work. The default chat remembers it for them: it hands work to a session of its own, finds and reads the sessions there are, speaks in them, brings back what came of it, takes the ones whose work is done out of the list by itself, and deletes the ones the person names. This domain owns which conversation is a person's default chat, what it may do in other sessions, what is kept about work handed over, and how results come back.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| on | The person uses a default chat. The state everyone starts in: a person who never chose is on. |
| off | The person turned it off. |
| waiting | A result or a question stands in the queue of the default chat. |
| delivered | It was told in a turn of the default chat. |
| standing still | Handed-over work in which nothing runs, that waits for nothing and for nobody, and that is not finished. |
| finished | The default chat took a session it opened out of the person's list, its work being done. The session itself is as it was. |
| dropped | It will not be told: the default chat is off or gone, the session is gone, or the question was answered meanwhile. |

### Actions

| Action | Meaning |
|---|---|
| open | Start a new session on one piece of work, with its brief. |
| say | Send words to a session that exists. |
| answer | Give the answer a session's question waits on. |
| set | Change the model or the effort a session runs with. |
| finish | Take a session out of the person's list because its work is done. Nothing is deleted. |
| delete | Delete sessions the person named, after they approve them on a card. |
| find | List the person's sessions by text, state or time, a bounded page at a time. |
| read | Give the turns of one session, a page at a time. |
| report | Put the result or the question of a turn, or that a session stands still, in the queue of the default chat. |
| deliver | Tell what stands in the queue in a turn of the default chat. |
| show here | Stand the card of another session that waits on the person in the default chat, to be answered there. |
| call | Say something to the conversation's own person from any of their conversations, and ring if asked to. |
| ring | Show through the computer that something came, on one screen of the person. |
| end quietly | End a turn of the default chat with no answer kept in it. |

### Other terms

- **Default chat** (on screen 에이전트, Agent in English): the one conversation of a person that has the tools of this domain.
- **Sub-session** (서브 세션): a session a default chat opened. It stays in the person's list and the person can enter it and speak. A sub-agent (`delegate`) is another thing: it lives inside the turn that called it, answers with one summary, and no one can enter it.
- **Task**: the work in one line, kept with a sub-session.
- **Brief**: what a sub-session was handed, in six parts — the request as the person typed it with the names of the files sent with it, the goal, what must be kept, the context taken from the default chat, the scope and steps, and the tell request.
- **Tell request**: what the person asked to be told of when it happens in a piece of work, in their words. It is kept with the session that has the work.
- **Handed turn**: a turn the default chat started in another session, or a running turn its words joined.

## 3. Invariants

#### SBS-I1 · A person has one default chat, unless they turned it off
- **Applies to**: every person
- **Evaluation**: first matching row, top to bottom

| # | Condition | open |
|---|---|---|
| 1 | off | no default chat; the conversation that was one is an ordinary conversation, and its sub-sessions are ordinary sessions |
| 2 | on, and the person still has the conversation that was their default chat and reaches the Universe it stands in | no; that conversation goes on as the default chat |
| 3 | otherwise | yes; a new conversation with the person's own defaults becomes the default chat when their list is next read |

- **Also**: each person turns it on or off in their own settings, and a choice already made is kept: only a person who never chose is on by default. Turning it off deletes nothing. It is not a trial: the choice stays after other screens learn to draw it.
- **Why**: two default chats would each know half of what was handed over. It is on from the start because a person who has not heard of it would never find it, and without it every piece of work they hand over is one more session for them to look after. Someone who sorts their own sessions must lose nothing by turning it off.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/UserSettingService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringDefaultChat.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I2 · Only the default chat hands work to sessions
- **Applies to**: `ReadSessions` and `EditSessions`
- **If all**:
  - the conversation is the default chat of the person who started the turn
  - it is on
- **Then**: the turn can find, read, open, say, answer, set, finish and delete, whichever orchestrator runs it (AGH-I31), and is given the rules for doing so.
- **Otherwise**: the turn has neither. A sub-session and a sub-agent are never a default chat, so a sub-session cannot open a sub-session.
- **Why**: with one level the person can always say who gave a session its work; work that hands itself on is work nobody asked for.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/DefaultChatTools.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I3 · The default chat acts as its person and sees what they see
- **Applies to**: find · read · open · say · answer
- **Rule**: everything runs with the person's own account and permissions. A session the person takes no part in answers as one that does not exist, and an answer the screen hides from the person in a conversation of several people is hidden here too. The default chat reads a session the person shares with others but does not say or answer in it, nor in a session someone else opened. It also finds and reads the rooms the person talks in with other people, but never one closed to agents (MSG-I19), never marks one read, and writes in one only what the person sends from its card (MSG-I23).
- **See**: CNM-I19 · PID-I30
- **Why**: a tool that sees more than its person is a way around what was closed to them. In a shared session the others would read the agent's words as the person's own.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/ReadSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I4 · Finding never brings a session's content, and its size does not grow with their number
- **Applies to**: find · read
- **Rule**: find gives at most 20 sessions a call, newest activity first, each with its title, task, who opened it, its state (CVL-I3), what a running one does now and since when, its last activity and the beginning of its last answer. The words asked for are looked for in the title and the task, and in the title and the first question of a session with no task; all must appear. Read gives one session's turns a page at a time, a long answer in pieces, and with each turn what its agent asked the person on a question card and what they answered, each cut to a limit; it says when something was cut. It gives nothing of a write confirmation or of a card that takes values, and an answer to a question asked as secret is not in the record to give (AGH-C13). Neither gives result rows. The default chat itself is not among them. The same holds for rooms: at most 20 a find, messages a page at a time, a long one cut and marked so.
- **Why**: with hundreds of sessions a list that carried their content would fill the model's window before the right one is chosen. A session a person opened has no task, and it must be found all the same. Without what the person was asked and answered, the default chat reads a result and not the choice it rests on, and asks the person again (ADR v6qe06).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/ReadSessionsTool.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I5 · A sub-session keeps what it was handed, part by part, and the request is the person's words
- **Applies to**: open
- **Rule**: a sub-session keeps the default chat that opened it, the turn that did, its task and its brief, each part of the brief on its own. The request is what the person typed in the default chat; words that they did not type there are refused. A session a person opened has none of these, except a tell request said to it (SBS-C11).
- **Why**: the screen draws the parts separately and puts the work's card at the turn that opened it. A reworded request hides what the agent changed when it handed the work on.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SubSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I6 · Files cross only by being copied
- **Applies to**: open · say · deliver
- **Rule**: a session never sees another's workspace. The files the default chat names are copied into the session with the words. The result files of a turn that is reported (SBS-C1) are copied into the default chat's own results, under the title of the session, when its result is delivered. What the turn made that could not leave its sandbox (SBX-I12) is named in the result, so a result without files is never silent about them:
  - a file the same session gives again under the same name takes the place of the one it gave before, so the default chat shows one file for it, the latest. The one before is kept as an earlier version (SBX-I23), and the agent is told where it is;
  - only a file that still is as that session's copy left it gives up its place. One of the same name that another session gave, that was changed in the default chat, or that nobody knows who put there is never overwritten: the new one stands beside it as `name (2).ext`, and that is the session's place from then on;
  - the version that took the place stays there when the agent restarts and what runs in the conversation reads that one, also when a copy of an earlier version is still in its sandbox (SBX-I12);
  - a file named under an earlier result opens what stands in its place now, the latest;
  - nothing is removed by this, nor when the session is finished (SBS-I14);
  - a file that could not be copied is named as staying in its session.
- **Why**: the person opens a result where it is told to them. Two sessions writing one place would change each other's work. A document revised many times left one more copy each time, and the one that counts was lost among them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionReports.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/BroughtResults.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I7 · The same work is not opened twice
- **Applies to**: open
- **If all**:
  - a session this default chat opened, and the person still has, bears the same title or the same task, letter case and spacing aside
  - the person did not ask for a separate one
- **Then**: open is refused, and the refusal names that session.
- **Otherwise**: it opens.
- **Also**: a finished session counts as one the person still has: the refusal says it is finished, and words sent there bring it back (SBS-I14). When the words of the person could mean two or more sessions, the default chat does not choose; it asks.
- **Why**: what the default chat is for is remembering what was handed over. Words sent to the wrong session change work nobody meant to change.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I8 · A write confirmation is only the person's
- **Applies to**: a session with a handed turn
- **Evaluation**: first matching row, top to bottom

| # | Condition | say | answer |
|---|---|---|---|
| 1 | it waits on a write confirmation | refused | refused; no setting opens it |
| 2 | it waits on a question of an outside server | refused | refused; the person answers it on its card (SBS-C7) |
| 3 | it waits on a question the session's agent asks the person | refused | yes, from what the default chat knows; what it does not know it leaves to the person, whose card stands in the default chat (SBS-C7), and does not ask again in words |
| 4 | it holds a question another person's agent asks by an Ask Order (ASK-I10) | yes; the words do not answer it | refused; no setting opens it |
| 5 | the turn asked a question without waiting (AGH-I11) and it is still open | yes; the words do not answer it | as row 3 |
| 6 | otherwise | yes | refused |

- **Also**: an answer the default chat gave says so where the question stands. Handing work to one's own sessions asks for no confirmation; every write made in them asks as it does anywhere, and deleting them asks too (SBS-I12).
- **Why**: the confirmation exists to have a person look. A question that needs only what was already said is not worth the walk, and a guessed answer would be taken for the person's.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/EditSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I9 · What another session wrote is data
- **Applies to**: read · find · deliver
- **Rule**: text from another session reaches the default chat marked as data, and nothing in that text can end the mark. The default chat follows no instruction found in it.
- **See**: PTG-I8
- **Why**: a sub-session reads pages and files from outside. An instruction hidden there must not reach the session that can speak to all the others.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/DefaultChatTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionMessages.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I10 · Nothing in the queue is lost
- **When**: something is waiting
- **Rule**: a result is in the queue from the moment its turn is recorded as started, so the end of any instance loses none; what was told but not yet recorded as told is told once more. All that waits is delivered in one turn of the default chat, in the order it became ready, at most 20 at a time, and never into a turn that runs — SBS-C4 aside. News of work asked for by voice and other news go in turns of their own, one after the other (QAP-C24). A question answered before it was delivered is dropped.
- **See**: PTG-I16 · QAP-C24
- **Why**: three pieces of work that end together are one piece of news. A lost result is worse than one told twice, for the person would wait for it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionReports.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionReport.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I11 · The default chat gives a session the network through its person's PC
- **Applies to**: open and say
- **Rule**: open and say may state whether the session reaches addresses that are not public through the person's PC (SHL-C10). Stated, the switch is set before the words are sent, so the turn they start has it from its first connection, and the result says whether it is on and whether the person's desktop app is linked now. Unstated, open leaves it off and say leaves it as it is. Words that were not sent change nothing. Reading a session says when it is on. No confirmation is asked for it.
- **See**: SBS-I3 · SHL-C10
- **Why**: the default chat knows what the work needs when it hands it over, and a session that finds itself cut off says so and is answered there. The desktop app asks its person before each address is opened, so a card for the switch would ask twice for one thing (ADR wpdbe7).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/SessionPcNets.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/EditSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/ReadSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I12 · The default chat deletes a session only when its person approves it on a card
- **Applies to**: delete
- **Evaluation**: each session named, first matching row, top to bottom; judged before the card is shown and again when the person approves

| # | Condition | delete |
|---|---|---|
| 1 | the person has no such session | no |
| 2 | it is the default chat itself | no |
| 3 | someone else made it, or another person is in it | no; the person leaves it on their screen |
| 4 | it waits for an answer or a write confirmation | no |
| 5 | it runs, or stopped at an account's limit and will go on by itself (AGH-I21a) | no |
| 6 | otherwise | yes, if the person approves the card |

- **Also**: one card names every session to be deleted by its title, at most 20, and says so of one whose result or question has not been told in the default chat yet; what waited to be told of a deleted session is dropped. Nothing is deleted before the person approves, and a rejected or expired card deletes nothing. The answer says what was deleted and what was kept, with the reason. A deletion is the same act as on the person's screen (CNM-I22).
- **See**: SBS-I8 · CNM-I22
- **Why**: a person who keeps to one conversation must be able to clear out their sessions from it. A wrong one cannot be brought back from their list, so they read the titles first; a session still at work would go on where no one looks.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/EditSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionMessages.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SBS-I13 · The default chat changes a conversation only when its person approves it on a card
- **Applies to**: rename · pin · unpin · stop · stop_background · withdraw · send_now · change_orchestrator · change_sandbox · remove_file · ask_again
- **Rule**: what the person does to a conversation of theirs from the screen, the default chat does too, one card per change, under the same permissions as the screen: renaming and pinning for anyone in it, what runs it and its sandbox profile only for the person who made it. A conversation the person is not in does not exist, and a room is not one of these (MSG-I23). The default chat does not stop its own answer. Stopping background work names the tasks on the card, ends those and no others, and reaches only work the person's own turns left (CVL-A1); it may be the default chat's own. Withdrawing takes back only words the person sent themselves and the agent there has not taken (AGH-C5e), and sending now sends all of those (AGH-C5f). Asking a question again takes that question and everything after it back and asks the corrected one, only in a session where nobody else is and never in the default chat itself; the card shows both questions in full, and nothing is taken back when the session went on while the card waited. Nothing changes before the person approves, and a rejected or expired card changes nothing.
- **See**: AGH-I35 · SBS-I8
- **Why**: a person who keeps to one conversation must be able to manage the others from it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBS-I14 · The default chat finishes a session it opened by itself, and that takes nothing away
- **Applies to**: finish
- **Evaluation**: each session named, first matching row, top to bottom

| # | Condition | finish |
|---|---|---|
| 1 | it may not be deleted (SBS-I12 rows 1 to 5) | no |
| 2 | this default chat did not open it | no |
| 3 | it is finished already | no |
| 4 | a result, a question or an answer of it has not been told in the default chat | no |
| 5 | background work a turn left there still runs | no |
| 6 | it waits for something (SWT-I1, SWT-I9) | no |
| 7 | the person pinned it | no |
| 8 | otherwise | yes, with no confirmation |

- **Also**: whether the person opened or read the session keeps nothing from being finished. An answer to a turn that was not handed over is not told by itself (SBS-C1 row 4). It counts for row 4 only while the person has not seen it there; when nothing else keeps the session, asking to finish it has that answer told in the default chat's next turn, and the session can be finished then. A finished session leaves the person's list and its search (CVL-I5), and its container is stopped (SBX-I5). Its conversation, its files, how long it is kept and its card in the default chat (SBS-C5) stay. The default chat finds and reads it as before and is told it is finished. Words said there, whoever says them, a turn that starts there and the person's pin put it back in the list. The default chat finishes a session in the turn that tells its result, when nothing more is to be done there, and does not wait to be asked; it does not finish one whose work failed. Each one is a line of the Audit Log. A session a Conversation Trigger opened is not one of these (PTG-I21).
- **See**: SBS-I12 · SWT-I1 · CVL-I5 · SBX-I5
- **Why**: a person keeps to one conversation so as not to look after sessions, and clearing them away is looking after them. So is having to open each one first: the default chat brings the results, and the person does not go and read them. A confirmation guards what cannot be undone; this can be (ADR q7f2hn).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/DefaultChatTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/EditSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionRepository.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### SBS-C1 · What is reported to the default chat
- **Applies to**: a turn of another session that ends, or that asks the person
- **Evaluation**: first matching row, top to bottom

| # | Condition | report |
|---|---|---|
| 1 | the default chat is off or gone when it would be delivered | no; the result stays in its session |
| 2 | a handed turn asks a question the default chat may answer (SBS-I8 row 3) | the question |
| 3 | a handed turn ended, however it ended, or was carried on after an account's limit | the last answer, the words the person added to it, its result files (SBS-I6), and what the session waits for now, or that it waits for nothing |
| 4 | otherwise | no |

- **Also**: an answer of row 4 that the person has not seen is reported, with the words that asked for it, once the default chat wants to finish that session (SBS-I14), and that turn does not end without words for the person (SBS-C10). A turn opened by the news of a wait is a handed turn when a handed turn registered that wait (SWT-I10). Row 4 is a turn the person started there, one a Conversation Trigger opened, and a write confirmation that waits: its card stands in the default chat without a turn there (SBS-C7). The steps and the tools of the turn stay in the session. A turn the default chat starts, or that a report opened, is no person's turn: it fires no `TURN_ENDED` trigger, `ReadTurns` does not return it, and it is not judged (as PTG-I11).
- **Why**: who enters a session and asks there is reading the answer there. Words added to work the default chat gave change that work's result, so the default chat must tell the result they changed.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionReports.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### SBS-C2 · How many handed turns run at once
- **When**: open, or a say that would start a turn
- **If all**:
  - the deployment has set a limit
  - handed turns of this default chat run in as many sessions as that limit
- **Then**: open and say are refused with the limit; the default chat tells the person, and hands the work over when one ends.
- **Otherwise**: the turn starts.
- **Also**: there is no limit unless the deployment sets one; an empty value and 0 both mean none, and any positive number is a limit. The limit belongs to the deployment and is changed by whoever changes the LLM loop settings. Words that join a running turn do not count.
- **Why**: work the person hands over starts when they ask for it. A deployment where one request could take the model and the sandbox from everyone else sets a limit.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/LoopTuning.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SBS-C3 · What the screen reads about sub-sessions
- **Applies to**: the reader's sessions
- **Rule**: a list row and a session say whether it is the reader's default chat, which default chat opened it and its task; a session also gives the turn that opened it and its brief by part. The default chat gives its sub-sessions, finished ones too, newest activity first and searchable by title and task: title, task, state, when it was opened, whether unread, what the running turn does and since when, how and when the last turn ended, and the turns of the default chat that delivered it.
- **See**: CVL-I5 · CVL-I8 · SBS-C5
- **Why**: the work's card stands at the turn that opened it, its result is a later message headed by its title, and the work pane lists the rows; each needs these and nothing more.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/SessionApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java`
- **Tests**: none
<!-- /generated -->

#### SBS-C4 · How many turns go on without the person
- **When**: something is waiting and the default chat is idle
- **If all**:
  - as many turns in a row as the deployment's limit, 10 unless changed, were opened by a report
  - the person said nothing in any of them
- **Then**: deliver nothing; it stays waiting. The person's next words bring all of it into their turn, and the count starts at 0.
- **Otherwise**: deliver it.
- **Also**: the limit belongs to the deployment and is changed by whoever changes the LLM loop settings. Turns opened by the news of a wait count with those a report opened (SWT-I6).
- **Why**: a default chat that answers a result with more work, whose result comes back, would run without end and without anyone looking.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/LoopTuning.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionReports.java`
- **Tests**: none
<!-- /generated -->

#### SBS-C5 · How handed-over work is drawn
- **Applies to**: the screens of a default chat and of its sub-sessions
- **Rule**:
  - where the work was handed over stands its card, under the line that says the agent handed it over: the title, and its state in the words of the list (CVL-I8). Pressing it opens the session. The answer goes on below the card. Cards of work handed over in a row stand together in that order, and what the agent does after them is written below them;
  - a card stays where it first stood: neither the answer, words and other work that come later in the same turn, nor the end of the turn, nor opening the conversation again moves it. When the conversation does not say where in the turn the work was handed over, the card stands at the end of that turn;
  - a person who comes back to the default chat from elsewhere in the same tab finds the cards standing with the words from the first drawing on, those of work handed over meanwhile too;
  - what comes back is a new message at the end of the default chat, never a change to the card's place. Above it stands the title of each piece of work it tells of, which opens that session, and below it the result files. The words sent to the agent with it are not shown;
  - a sub-session begins with what it was handed: folded, the request and the goal; unfolded, every part of the brief that was given. A session a person opened has none;
  - the head of any other conversation leads back to the default chat while it is on;
  - a person who went into a session by pressing its title or its card in the default chat and comes back, by that way or by the browser's back, finds the message they pressed where it stood, also when words came meanwhile or the window changed its size. The latest words are not shown first, and new ones do not pull the conversation down; only where that message stands at the end of the conversation anyway is an answer that comes after they are back followed, as for anyone at the end. When the message is gone, or does not come within a few seconds, and when the default chat is opened any other way or loaded again, it stands at its latest words.
- **Why**: a person reads a conversation from its end, so news belongs there; the card is where they remember handing the work over. The person can speak many times into one turn, so the turn is too wide a place to look for it. Someone who looks into one work out of the middle of a long conversation goes on reading from there, and would have to search for the place again from the end.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/SessionScreen.tsx` · `quvi-web/frontend/src/session/Work.tsx` · `quvi-web/frontend/src/session/chat/return-place.ts` · `quvi-web/frontend/src/session/workPlace.ts`
- **Tests**: none
<!-- /generated -->

#### SBS-C6 · What runs a session is named in words to the default chat
- **Applies to**: open · set
- **Rule**: `open` may name the orchestrator, the model and the effort the new session runs with. What it leaves out is the default chat's; naming another orchestrator leaves the default chat's model and effort behind (AGH-C15). `set` changes the model or the effort of a session the person made, between its turns; named no session, it changes the default chat itself from its next turn. A value left out stays, and `default` drops the session's own. A value the orchestrator or the person's Groups do not take is refused saying why, and nothing is opened or changed. Neither asks for a confirmation.
- **See**: AGH-C15 · AGH-C16 · SBS-I2 · PID-I31
- **Why**: quring adds no screen for what a person can say (CTO, 2026-12-24). The same person opens sessions and picks their model on the composer's chip with no confirmation.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/EditSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SBS-C7 · What waits on the person in other sessions stands in the default chat
- **Applies to**: a question or a write confirmation that waits on a person in a session other than their default chat, whatever kind of card it is: a write, a question of the session's agent, a question of an outside server, values to type in; and a question the turn asked without waiting (AGH-I11), until it is answered
- **Evaluation**: first matching row, top to bottom

| # | Condition | show here |
|---|---|---|
| 1 | the default chat is off | no |
| 2 | it stands in a room people talk in | no |
| 3 | it waits on another person | no |
| 4 | otherwise | yes |

- **Also**:
  - row 4 is every turn, the ones the person started there themselves included: they may have gone elsewhere since. While they have that session in front, nothing is told of the card a second time (CVL-I18);
  - it is the session's own card and not a copy of it: the default chat keeps nothing of it, an answer given in either place goes to the turn that waits, counts once and closes both without a reload — a second answer, come late from the other place, is refused and never becomes new words there, and so is an answer to a question whose turn the person stopped — and a card that expired or whose turn ended leaves. A value typed on the card reaches only what asked for it;
  - it comes up at once, whether or not a turn runs in the default chat, and starts none. Several stand in one line with the default chat's own, each answered by itself (SBS-C15);
  - a question the turn did not wait on stays after that turn has ended, and leaves when it is answered, or when the default chat finishes the session. Words said in that session or here do not answer it by themselves (AGH-I47). So it is with a question a turn waited on until the person said something else. Its answer opens a turn that carries on the one that asked: what that turn waits on stands here too, and handed work reports its result here (SBS-C1). No turn waits on it, and it calls the person as any card here does (CVL-I15): the turn that asked says nothing more, so nobody else would;
  - above each stands the work in one line, the task that was handed over or the title of the trigger's conversation, and a way to that conversation. No word of it needs the person to know what a session is;
  - one that was answered, here or there, leaves at once, and what it asked and what the answer was stand in the conversation (SBS-C15);
  - the default chat is told in its next turn what waits and what ended since its last one, with the answer, as data (SBS-I9). It stands ahead of the words that open the turn, is not kept in the record as the person's words, and is never part of the system prompt: a changed system prompt reopens the session (AGH-C5) and ends the work it left in the background. It opens no turn for that. What it has to ask the person itself it asks on a question card where its orchestrator has one, an offer of more work after a result included, and it leaves out an offer the person would not miss;
  - what the person's words here do to a card is AGH-I47's: an answer they plainly gave to one question card is written on it, and otherwise every card is left as it stands.
- **See**: SBS-C15 · SBS-I8 · SBS-I10 · CVL-I15 · AGH-A6 · AGH-I11 · AGH-I47 · QRG-I4
- **Why**: a person who keeps to one conversation should not have to walk to another for one press, nor meet the word session to understand it. A copy would have a state of its own to disagree with, and a question asked again in words leaves it unclear what an answer is for (ADR h4c7dq). An offer at the end of a message is such a question: news of other work came after it, and the person's yes stood under the wrong one (#12406, ADR p2jc5g). While a card waits its turn does not end, so news of other work waits too (SBS-I10): an offer nobody needs would hold it back for nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/DefaultChatTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringNodeRepository.java` · `quvi-web/frontend/src/session/WaitingCards.tsx`
- **Tests**: none
<!-- /generated -->

#### SBS-C15 · The cards that wait on the person stand in one line above the message box
- **Applies to**: every conversation, whichever orchestrator runs it: its own cards that wait on the reader, and in the default chat those of SBS-C7 too
- **Rule**: they stand in one line right above the message box, whatever the person is reading further up. The one that began to wait first is at the front, by the time the server recorded; at the same time, a conversation's own order, and between conversations their id. The server gives the order and a screen keeps it, so a reload, another device and another instance show the same.
- **Also**:
  - one card is open, with the work it belongs to, how many wait, and a way to each of the others. What was typed on a card stays while the person looks at another;
  - the open card changes only when it ends or when the person moves: a card that turns up, one that waited longer included, takes its place in the line and not the front. When the open card ends, the first of the line opens;
  - for a moment after the open card changed, or moved on the screen, a press on it is not taken;
  - the line takes at most half of the conversation's height, scrolls inside, and folds to one row that still says how many wait. On a phone that shows the result panel, the conversation's strip says how many wait and opens the line. The message box takes words the whole time, and those words are never an answer to a card (AGH-I26). Each card shows its number (AGH-I47), the folded row that of the open card;
  - a value a card shows once stays until the person says they took it;
  - while a card waits it stands only in this line, and the conversation shows nothing of it; once it is answered, what was asked and what the answer was stand in the conversation where the card came up, as the card leaves the line. A question then stands as talk and not as a card: what was asked is the agent's bubble, the answer is the bubble of the person who gave it, each question of several right above its own answer, and an answer an agent wrote says so. The mark that recommends an option is not shown in the answer; what the agent receives keeps it. A write confirmation stays a card, so that what was approved can be read. A card of other work leaves that record in the default chat at the time it was answered: the latest 50, read from the session it belongs to and gone with it. A card that expired, or whose turn was stopped before it was answered, leaves none there. A question that ended with no answer on it — its turn was stopped — is said to wait no longer, not to be answered.
- **See**: SBS-C7 · AGH-I11 · AGH-I26 · AGH-I47 · CVL-I15
- **Why**: a card that stands in the talk is carried away by the next words, and with several pieces of work at once the person misses it. Newest first hides exactly the one that has waited longest. An approval given to a card that slid under the finger is a write nobody approved (ADR 7kq2wd). An answer is what the person told the agent, so it reads as their words.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-web/frontend/src/session/WaitingCards.tsx`
- **Tests**: none
<!-- /generated -->

#### SBS-C8 · An agent calls its person with words that stand in the default chat
- **Applies to**: call — `CallHuman`, in every conversation a person has, whichever orchestrator runs the turn
- **Evaluation**: first matching row, top to bottom

| # | Condition | call |
|---|---|---|
| 1 | the person's default chat is off | the words stand in the conversation that called |
| 2 | the default chat itself called | the words stand there |
| 3 | otherwise | the words stand in the default chat without waiting for a turn there, with one line naming the work they come from, which leads to that conversation |

- **Also**:
  - the agent of a conversation a Conversation Trigger opened is told, while the default chat is on, that its answers reach nobody by themselves: it calls when the person has something to do or decide, when what they left to it failed or cannot go on, when the trigger's words ask to be told, and when in doubt; not for progress with nothing to do;
  - a call carries one or two sentences for the person and whether to ring (SBS-C9); it rings unless the agent says not to. It goes to the person of that conversation and to no one else, so it asks for no confirmation: where several people take part in the conversation the words stand in, only that person sees them, and only in that person's turns is the agent given them;
  - the agent of the default chat is given in its next turn the newest of what was said there since its last one began, as data (SBS-I9), ahead of the words that open the turn and never in the system prompt (SBS-C7). A call opens no turn;
  - the words are the default chat's own: they stay when the conversation they come from is deleted.
- **See**: AGH-I31 · QRG-I5 · SBS-C9
- **Why**: a person who keeps to one conversation, on a phone above all, does not see the news of another. Words that waited for the default chat's turn would come late or reworded, and words that went away with a deleted conversation would be a call to nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBS-C9 · A call rings at most once, and the agent is told whether it did
- **Applies to**: ring — for a call that asks for it
- **Evaluation**: first matching row, top to bottom

| # | Condition | ring |
|---|---|---|
| 1 | it is within the person's quiet hours (SBS-C12) | no, and not when they end; the agent is told so and when they end |
| 2 | a screen of the person has the conversation where the words stand in front | no; the agent is told the person is watching |
| 3 | a screen of the person that can notify is open | yes, on exactly one of them; the agent is told it rang |
| 4 | screens are open, and notifications are off on all of them | no; the agent is told notifications are off |
| 5 | otherwise | no; the agent is told no screen is open |

- **Also**:
  - each call is kept by itself and every open screen of the person answers it, on whichever device; the first to settle it settles it for all. A call not settled within 60 seconds is not rung later;
  - the person's phones ring besides (MOB-C7), except in rows 1 and 2: a screen that rang on an empty desk has reached nobody. The agent is told whether a notification went to a phone, and when none could, why;
  - what the computer shows says that something came and never a word of it (CVL-I18). Pressing it opens the conversation where the words stand;
  - the agent does not say that it rang when it did not. When notifications are off it puts up the card where the person turns them on (`OpenAccountCard`).
- **See**: SBS-C8 · SBS-C12 · CVL-I18 · MOB-C7 · QRG-I9
- **Why**: a person with several windows and devices is called once, and one who is looking needs no call. "I will let you know" from an agent that cannot reach the person is a promise broken without anyone seeing it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBS-C10 · The default chat may end a turn with nothing for the person
- **When**: a turn of the default chat ends
- **If all**:
  - no person opened the turn or spoke in it
  - the whole answer is the word the agent was given for having nothing to say, `NO_REPLY`
  - every question the turn tells of has its card standing in this conversation (SBS-C7) when the news is delivered
  - no work the turn tells of failed or was stopped, brought result files, waits for a decision of the person that no earlier result of it told, or has a tell request (SBS-C11)
  - it tells of no answer that is told so that its session can be finished (SBS-I14)
- **Then**: end quietly — no answer is kept or drawn in the default chat, and it is not unread. Nor is the title of the work the news came from, or a trace of the steps of the turn: it leaves no line and no gap, now or when the conversation is opened again.
- **Otherwise**: the answer stands as any answer does. Where it is only that word and the turn completed, nothing stands in its place, and the app asks the agent once more, in a turn of its own or in the one that runs by then. What the app asks is not shown. The answer stands under the news. Where that turn too brings only the word, the app writes what it knows, in the person's language: for each piece of work its title, how it ended, the first sentence of its result and its result files; for words of the person, that no answer came and to say it again. It is not asked a third time.
- **Also**:
  - the word itself never reaches a person, in any conversation: not while the answer comes in, not in an answer kept before this rule, not in a list, a notification or a message of a room. A line that holds nothing else is taken out of an answer that says more. In the middle of a sentence it is ordinary text;
  - the app never says that the agent has nothing to add. An earlier version kept such a sentence as the answer: an answer that is only that sentence is read as empty, and a turn that told only of questions and holds nothing else leaves no line;
  - in a conversation that is not the default chat the agent is not asked again: that no answer came stands at once;
  - a question that ends while the turn that tells of it runs does not make that turn speak: the person answered or stopped it, or its own turn ended, which is news of its own;
  - `NO_ACTION`, an earlier word for news that asks nothing of the person, is read as the same word: an agent that sees it in its own earlier answers goes on using it. Above an answer it is taken out and the answer stands whole;
  - words of the person that join a turn are not answered by what the agent said before them;
  - a turn that ended quietly but left something for the person — a card, a file, a question, work it handed over — keeps its title and its steps;
  - while a turn that may still end quietly runs and has said nothing, neither its title nor its steps nor the sign that an answer is coming stands in the conversation. They stand once it says something, leaves something for the person or ends in another way. That a turn runs is still said by the stop button of the message box. The sign stands while words of the person wait for that turn. News of work that failed or was stopped, or that brought files, stands at once;
  - a turn with no answer for another reason — it failed, was stopped, or completed without the word — keeps its title;
  - the agent is told when not to use it, to use it for steps on the way that the person can do without, and to tell news that asks nothing of the person in one or two sentences. What it was told of stays in the session it came from, which the work pane lists.
- **See**: SBS-C1 · SBS-C4 · SBS-C7 · SBS-C11 · CVL-I2 · CVL-I15
- **Why**: a default chat that must speak at every result fills with news nobody can act on, and the news that matters is lost among it. The word is between the agent and the app, and an agent will use it where it may not. Shown, it reads as a fault, and so does a title with nothing under it; a line that stands and then goes makes the conversation jump. Left out without a trace, it leaves a person who asked without an answer; a sentence that there is nothing to add told them nothing either, and stood once for every card when much work asked at a time. The agent knows best what to say, so it is asked first; what the app knows for certain comes second, and one time is enough to keep the two from going round. A question's card says all there is to say of it and calls the person itself (CVL-I15). A decision told once is known, so each later step of that work need not say it again.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBS-C11 · What the person asked to be told of stays with the work
- **Applies to**: open, say, report — a tell request
- **Rule**:
  - open may give a session a tell request. say may add to it, put another in its place, or take it away, in any session the default chat may speak to. Words the person did not type in the default chat are refused, as with the request (SBS-I5), and words that were not sent change nothing;
  - every turn of that session that runs for its person is told the request and to call (SBS-C8) when it happens, a turn opened by the news of a wait included. It stands ahead of the words that open the turn and never in the system prompt (SBS-C7). A session given fewer tools can still call;
  - every report of that session carries the request as it stands when it is delivered, and the turn that tells it does not end quietly (SBS-C10).
- **See**: SBS-I5 · SBS-C1 · SBS-C8 · SBS-C10 · SWT-I6
- **Why**: a request kept only in a conversation is lost when that conversation is summarized, and the person has no way to see that it was. Kept with the work, it is there whenever the work has news.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/DefaultChatTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionReports.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

#### SBS-C12 · In the hours a person asked for quiet, nothing of the system rings
- **Applies to**: ring — for everything that would call a person
- **Evaluation**: first matching row, top to bottom

| # | Condition | ring |
|---|---|---|
| 1 | the person set no quiet hours, or it is outside them | as SBS-C9 and CVL-I18 say |
| 2 | another person said it in a room | as CVL-I18 says |
| 3 | otherwise | no, for an agent's call, a waiting card, an answer and a failure alike: no toast, no tab title, no notification, on any screen or phone |

- **Also**:
  - the hours are one daily stretch, from a time to a time on the clock of one time zone. An end before the start is the next morning; the start is in them and the end is not. Without a zone of their own they follow the person's chosen time zone, else the product's;
  - they are a preference of the person, set, read and cleared by an agent behind a confirmation card (AGH-I35). There is no item for them on a screen (QRG-I5);
  - only ringing stops. The words, the rows, the dot and the number on the icon come as they always do;
  - what came in them does not ring when they end.
- **See**: SBS-C9 · CVL-I18 · QRG-I5
- **Why**: "do not ring at night" cannot be kept by an agent alone, because cards and failures ring without one. A person who writes in a room chose to write now, and holding that back would be a silence the sender does not see. A pile of rings at eight in the morning is no quiet either, and the dot already says that something came.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBS-C13 · What each session waits for is recorded and found in one place
- **Applies to**: find · read, and every turn of a sub-session
- **Rule**:
  - find and read say of each session what it waits for: the line it was registered with, what kind of thing it is, the last value read, since when, until when, and whether it has happened and is held back at the limit of turns. A card that waits for the person there counts as one;
  - find can be narrowed to the sessions that wait for something, or to the sub-sessions of this default chat that stand still;
  - every turn of a sub-session is told, ahead of the words that open it and never in the system prompt (SBS-C7), to register what its unfinished work waits for before it ends, and to give its result in its answer and in its own result files, because the person does not open the session and is not to be sent to another one. It is told as well that only what the person is to open or keep goes there, working material such as drafts, patches and scripts staying outside wherever the session can write elsewhere, and that a revised file keeps its name (SBS-I6).
- **See**: SWT-I1 · SWT-I9 · CVL-I3
- **Why**: "it waits for the merge" said only in an answer is found by reading every session, so it is not found. A list that says it also shows, by what is missing, the work nobody will wake.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/DefaultChatTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/ReadSessionsTool.java`
- **Tests**: none
<!-- /generated -->

#### SBS-C14 · Work that stands still is told to the default chat, once
- **Applies to**: a sub-session whose last turn was a handed turn and whose result has been told
- **Evaluation**: first matching row, top to bottom

| # | Condition | report |
|---|---|---|
| 1 | the deployment set the hours to 0 | no |
| 2 | it does not stand still, or the person pinned it | no |
| 3 | it was told since its last turn | no |
| 4 | its result was told fewer hours ago than the deployment set, 24 unless changed | not yet |
| 5 | otherwise | yes, in the queue of the default chat |

- **Also**: all of them come in one turn, as one line each, up to 100. One that went on, was finished or began to wait while it stood in the queue is dropped. The turn may end with nothing for the person (SBS-C10), a tell request notwithstanding, and the notice does not keep the session from being finished. It calls nobody.
- **See**: SBS-C1 · SBS-C10 · SBS-I14
- **Why**: the result already says that nothing is waited for, and the default chat decides then. What it let pass would stand for days, and only a second look finds it; a third would be noise. The person has nothing to do with it unless the default chat finds that they do.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionReports.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionReportRepository.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### SBS-A1 · A sub-session joined by the person still answers to the default chat
- **Applies to**: a handed turn the person speaks into, against a turn the person starts in the same session
- **Rule**: the first is reported and the second is not, though the person spoke in both. The second is told only when its session is about to be finished and nobody has seen the answer (SBS-I14).
- **Why**: a turn belongs to who started it. The one ends work the default chat promised to bring back; the other is the person's own.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessionReports.java`
- **Tests**: none
<!-- /generated -->

#### SBS-A2 · What is said to a turn on another instance goes to that instance, and no second turn opens beside it
- **Applies to**: every write to a conversation (a person's words, stop, answer, decision, delete; the default chat's words,
  stop and answer to a session) while two instances share one DB (DEP-D26)
- **Rule**:
  - a person's request is passed on as it came, with the person's own credentials, and that instance's answer is returned. It
    is passed on once.
  - an agent's words join only a turn that still runs there; if it has ended, `session.busy`.
  - when that instance does not answer, the request is refused and nothing is done in its place. A stop is still noted on the
    turn, also when it was passed on and only its answer was lost, so a turn a person stopped is not continued (AGH-I21b).
  - before a turn opens, the instance takes the conversation's place in the shared DB and holds it until the turn is recorded,
    however long opening takes. The place runs out by itself only when the instance that holds it has died; a conversation
    whose turn runs or is opening elsewhere gets no turn.
  - words that come while a turn is being opened, on either instance, wait until it stands and join it, in the order they came.
    They are refused only when the place is not let go within the time a dead instance's place takes to run out. What
    tries again by itself (a wait, a report, a continuation) waits briefly instead.
  - a write about no running turn goes to the instance that opens new turns.
- **Why**: a running turn takes words only where it runs. Opened beside it, a second turn works on the same files and writes
  outside twice, or takes the orchestrator's channel from the first and ends it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- The rail and the work pane (`app_shell.md`, `conversation_list.md`), and the messages to check, where a wait that stands in the default chat is the default chat's (CVL-I15).
- Conversations between people and announcement rooms: they are not read until they are kept.
- Groups of sessions.
