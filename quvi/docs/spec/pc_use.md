# Using the PC — Business Intent

> ID prefix: PCU
> Related: `pc_files.md` (PCF — the files of the PC and their grants) · `agent_boundary.md` (BND — Allowances and limits) · `app_shell.md` (SHL-C11–SHL-C14 PC calls) · `quring_identity.md` (PID-I40) · ADR t4w8pc · ADR r6h3zd · ADR y6cu4n · ADR m6r2vn · ADR k5wd8r

## 1. Purpose / Why

An agent that works for a person needs what the person has at hand: the camera on their desk, the screen, the mouse, the keyboard, the command line, the microphone, the speaker. With the desktop app running, a conversation uses these on the PC of the person who made it — "look with my camera", "turn it left and look". All of it can be used; a person grants each thing the first time work needs it, and a deployment closes what it does not want. This file owns that one frame of grants for everything of the PC that is not a file, and what each kind of thing does in it. The files have more to them — places, blocked lists, a look before a file leaves — and are `pc_files.md`'s; their grants last and end by the same rules and stand in the same list.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| granted | The person has allowed this thing for the conversation, or for all of them (PCU-I1). |
| closed | The deployment does not let conversations use this kind of thing (PCU-C1). |
| in use | The PC is using the thing for a conversation now, and shows it (PCU-I2). |

### Actions

| Action | Meaning |
|---|---|
| look | Take one picture: with a camera, after turning it where that was asked; or of a screen, of one window, or of a part of an earlier picture. |
| act | Move the pointer, click, double-click, right-click, drag, scroll, type or press keys. |
| stop | End what is being done, let go of what is held, and do no more for the turn. |
| refuse | Do nothing and say so. |
| wait | Do nothing until the person's hands are off, for a bounded time. |
| turn | Point a camera another way, or zoom it. |
| run | Start a script in the PC's own shell, as the person. |
| ask | Put a command to the person in the app's window before it runs. |
| stop | End a command with all it started. |
| fetch | Bring a file of the PC, or the whole output of a command, into the conversation's workspace. |
| withdraw | End a grant. |

### Other terms

- **thing**: what of the PC is granted — a camera, a microphone, a speaker, the screen, the mouse, the keyboard, the command line. Of the first three a PC can have several, and each one is granted by its name; of the others it has one.
- **risky command**: one that can delete, install, change settings, stop programs or the PC, reach stored secrets, or send data out, and one that runs code the app does not read.
- **the helper**: the separate program of the app's that alone takes the pictures of the screen and makes the input, one run for each call.
- **the bar**: the small window on the PC that says an agent is using it, for which conversation, with the button that stops it.

## 3. Invariants

#### PCU-I1 · A thing of the PC is used only while its person's grant for it holds
- **Applies to**: every use of a thing of the PC that is not a file
- **Rule**: the first time work needs a thing, the app asks in its own window: what is wanted, why, what the agent will do with it, where the result goes, and until when. The person chooses this conversation, or until they take it back. They may also allow a thing beforehand, in the app's window of what is allowed (PCU-I14). One window asks for all the things a piece of work needs, and nothing is granted when any is refused. A grant opens the one thing it names: one camera and not another, the screen and not the mouse. No call, card or setting of the server makes a grant. It ends when the person withdraws it in the app or asks for that in a conversation, when its conversation is deleted, when the time the deployment set is over, or when the deployment stops allowing it. A use under way stops when its grant ends, and what it brought is not taken.
- **See**: PCF-I18 · PCF-I19 · PCU-I14 · BND-C3
- **Why**: people know this from their phones and from other agents: each thing is asked for once, in the system's own words, and taken back in one place. A frame for each kind would ask in a different way each time.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/pcUse.ts` · `quvi-desktop/src/core/pcUseWords.ts` · `quvi-desktop/src/main/pcUse/pcUseParts.ts` · `quvi-desktop/src/main/pcUse/useAsk.ts` · `quvi-desktop/src/main/pcUse/useGrants.ts` · `quvi-desktop/src/main/relay/pcControlCalls.ts` · `quvi-desktop/src/main/relay/pcUseCalls.ts` · `quvi-desktop/src/renderer/pc-use-grant.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I2 · A camera is on only for the picture that was asked for, and the person sees it
- **Applies to**: a look
- **Rule**: the camera is turned on for one picture and off right after. While it is on, a small window stands on the screen with the camera's name, the conversation and what it sees, and stops it with one press. Where that window cannot be shown, as on a locked screen, there is no picture. Nothing looks between pictures, and no video is kept.
- **See**: PCU-I1
- **Why**: a camera that is on without a sign is watching, whoever granted it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/main/pcUse/camera.ts` · `quvi-desktop/src/main/relay/pcCameraCalls.ts` · `quvi-desktop/src/renderer/pc-camera.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I3 · What cannot be done is told, not passed over
- **Applies to**: a look, and a turn before it
- **Rule**: if a camera cannot turn, tilt or zoom, the picture is taken as it stands and the answer names what the camera cannot do. A turn past its end goes as far as it can, and the answer says so. A camera that is not there, one that another program holds, and one the system refuses are told apart.
- **Why**: a picture of the same place after "turn left" is otherwise read as what stands to the left.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/cameraMove.ts` · `quvi-desktop/src/main/pcUse/camera.ts` · `quvi-desktop/src/renderer/pc-camera.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I4 · Only the person's own turns use their PC
- **Applies to**: every use of a thing of the PC
- **Rule**: only a turn of the person who made the conversation is given these tools, and only their own app takes the call. The other members see the results, and the window that asks says how many they are.
- **See**: PCF-I12 · PCF-I8
- **Why**: another member's question must not reach into this person's room.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileTools.java`
- **Tests**: none
<!-- /generated -->

#### PCU-I5 · A command runs as the person until it ends or is stopped
- **Applies to**: a run
- **Rule**: a script runs in the shell the system has — Windows PowerShell on Windows, bash on a Mac — as the person, from their home folder or the one it names, in no window, with nothing to answer a prompt. The app puts no limit on how long it takes. When the call has waited as long as it was told to, the command goes on and the answer says so. It stops with all it started when the conversation asks, when the turn that waits for it is stopped, when its grant ends (within half a minute where that was not in the app), when the person presses [지금 모두 중지], signs out or ends the app. The app lists it among what is running until it ends, and does not renew itself meanwhile. A program that detached itself from its command is not stopped with it.
- **See**: PCU-I1 · SHL-C12 · SHL-C14
- **Why**: a conversion or a build takes as long as it takes; what the person can see and stop needs no limit.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcShellTool.java` · `quvi-desktop/src/main/pcUse/pcUseParts.ts` · `quvi-desktop/src/main/pcUse/shell.ts` · `quvi-desktop/src/main/relay/pcShellCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I6 · Which commands are asked about is the grant's, and the app alone judges it
- **Applies to**: a run, once its grant stands; rows 1 and 4 also to a fetch of a file, which is risky when its path names a place of stored secrets
- **Evaluation**: first matching row, top to bottom; what PCU-I12 asks about is asked on every row

| # | Condition | Ask |
|---|---|---|
| 1 | the grant asks about none | no |
| 2 | the grant asks about every one | yes |
| 3 | the script cannot be read whole, or what it runs is decided only as it runs | yes |
| 4 | the script holds a risky command | yes |
| 5 | otherwise | no |

- **See**: PCU-C5 · PCU-I12 · PCU-A2 · RD-I2
- **Why**: a question for each look at a folder makes the answer a reflex; one before what cannot be undone is read. The person picks the row in the window that grants, and may turn the questions off in a window that asks. When a question's turn comes, the app looks again whether the grant stands, how it asks now, and whether the conversation still waits. On a locked screen nobody answers: granted commands run, and a question waits or expires (SHL-C12).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/bashRules.ts` · `quvi-desktop/src/core/pcShell.ts` · `quvi-desktop/src/core/powershellRules.ts` · `quvi-desktop/src/main/relay/pcShellCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I7 · The grant of the command line says that it goes past the folders
- **Applies to**: the window that grants the command line, and a fetch
- **Rule**: a grant of the command line reaches what the person's account reaches, whatever folders are opened (PCF-I18), and the window says so. It says beside that whether commands are kept out of the folders the person blocked, and that not every way round is seen (PCU-I12). A fetch needs this grant and none of a folder's; the deployment's size limit for files holds for it (PCF-C5), and a conversation that ran a command or fetched has read files of the PC (PCF-I14): what an output holds cannot be told.
- **See**: PCU-I1 · PCU-I12 · PCU-A2
- **Why**: a person who opened one folder would otherwise believe the rest stays closed.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileReadCalls.java` · `quvi-desktop/src/core/pcUseWords.ts` · `quvi-desktop/src/main/relay/pcShellCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I8 · The person's hand stops an agent's use of the PC at once, for the rest of the turn
- **Applies to**: every act, and every look at the screen and act of a turn that was stopped
- **Evaluation**: first matching row, top to bottom

| # | Condition | act |
|---|---|---|
| 1 | the person moves the mouse, presses a button of it or a key, presses the bar's button, stops everything in the app, or stops the turn wherever they are, while the agent acts | stop |
| 2 | the turn was stopped before | refuse |
| 3 | the person is using the mouse or the keyboard as the act is to begin | wait, then refuse |
| 4 | otherwise | act |

- **Also**: a step not yet begun is not begun, and a button a drag holds is let go of. The app's end stops it too. The agent is told how many steps were done and to go no further; what the person says next is a new turn, which may act again. Where the helper cannot watch for the person's hand it does nothing. Input another program makes counts as the person's. Calls are done one at a time; one that waited is judged again when its turn comes: whether it was stopped, whether its grants still hold, whether the PC is locked.
- **See**: PCU-I1 · SHL-C14
- **Why**: two hands on one mouse press what neither meant. The person reaches for the mouse first, before any button, so that has to be enough.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcControlWords.java` · `quvi-desktop/hold/src/bin/hands/pc.rs` · `quvi-desktop/src/main/pcControl/pcControlParts.ts` · `quvi-desktop/src/main/relay/pcControlCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I9 · What no grant and no option opens on the screen
- **Applies to**: every look at the screen and every act, whatever was granted
- **Rule**: the agent does not press or type in a window of the app itself, where approvals and confirmations stand; it sees them. While the person types a secret into the app nothing is looked at and nothing done, and a picture taken as that began does not leave the PC. While the PC is locked nothing is looked at, done or asked for, and what runs as it is locked ends without its picture. A window with an administrator's rights and Windows' own question for consent are the person's: the agent is told so. The bar stands on the screen while a picture is taken or an act done and for a moment after, and is in no picture. A picture and its places belong to the conversation that asked.
- **See**: PCU-A3 · PCF-I20 · BND-I5
- **Why**: an approval the agent can press is none.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/hold/src/bin/hands/pc.rs` · `quvi-desktop/src/main/localWindow.ts` · `quvi-desktop/src/main/pcControl/bar.ts` · `quvi-desktop/src/main/pcControl/pcControlParts.ts` · `quvi-desktop/src/main/relay/pcControlCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I10 · A point is where it was seen, or nothing is pressed
- **Applies to**: every act that has a point
- **Rule**: a point is told in the picture it was seen in. One of a window follows the window when it was moved; when its size changed, the picture is old and the act is refused. Right before the press the window under the pointer is judged again: another program's window that came there is not pressed, and typing goes on only while the window in front is one the agent may use.
- **Why**: the screen goes on while a model thinks.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/hold/src/bin/hands/pc.rs` · `quvi-desktop/hold/src/bin/hands/plan.rs` · `quvi-desktop/src/core/pcControl.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I11 · A camera with only a motor is always stopped, and its turn is told by its time
- **Applies to**: a turn of a camera that takes no position
- **Rule**: such a camera is turned by starting and stopping its motor. The stop is sent after every start, when the turn is over, fails, is stopped by the person or loses its grant, and when the app ends in any way. A stop the camera does not take is sent again, and the answer tells when it was never taken. The answer says which way and for how many seconds the motor ran and whether the picture changed, and gives no angle, neither the one that was asked nor one worked out. When two cameras cannot be told apart, neither is turned.
- **See**: PCU-I2 · PCU-I3
- **Why**: nothing tells where such a camera points or how fast it turns, so an angle in the answer would be made up; and one that is not stopped turns on with nobody looking.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCameraTool.java` · `quvi-desktop/hold/src/bin/camera.rs` · `quvi-desktop/src/core/cameraMove.ts` · `quvi-desktop/src/main/pcUse/camera.ts` · `quvi-desktop/src/main/pcUse/cameraMotor.ts` · `quvi-desktop/src/renderer/pc-camera.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I12 · A command is kept out of what the person blocked
- **Applies to**: a run and a fetch on Windows, beside the person's own list (PCF-I2), unless the deployment says no (PCU-C7)
- **Evaluation**: first matching row, top to bottom, for each blocked place

| # | Condition | run |
|---|---|---|
| 1 | the place is closed to commands, with all in it, and the script shows no way round | as PCU-I6 says; Windows refuses it the place |
| 2 | otherwise | asked first, also where the grant asks about none |

- **Also**: Windows itself refuses, to the command and to all it starts, by any name or path of a file. For that the app changes the permissions of the blocked place, for commands alone: the person's own programs use it as before. It looks before each command whether something in it stands open, as a file moved in does, and closes that too. Unblocking puts the permissions back. A command does not start in a blocked place, and a fetch brings nothing that a command could not open; both are answered as if nothing were there (PCF-I17). Not closed are a place on the network or on a disk without permissions, one in which the person may not change every permission, and one that the system or programs live in, whose permissions are left alone. The window names the place and why. Ways round are what is started later or by the system, a program of the person's that is running, this PC as a network share, other rights, another machine. They are seen where the script says them, and a program that takes one by itself is not.
- **See**: PCF-I2 · PCF-I7 · PCU-A2 · PCU-A4
- **Why**: to the person a blocked folder is closed to everything an agent does. A way that stays open and is not told would be found by the one it harms.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/hold/src/keep/mod.rs` · `quvi-desktop/hold/src/keep/sddl.rs` · `quvi-desktop/src/core/aroundBlocks.ts` · `quvi-desktop/src/main/pcUse/commandKeep.ts` · `quvi-desktop/src/main/pcUse/pcUseParts.ts` · `quvi-desktop/src/main/pcUse/shell.ts` · `quvi-desktop/src/main/relay/pcShellCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I13 · A window that shows a blocked folder is left alone, as far as Windows tells what it shows
- **Applies to**: every look at the screen and every act, while the person has a folder blocked, or the app cannot read whether they have, and the deployment has not turned it off (PCU-C6); blocked is what the person blocked (PCF-I2), as for a command (PCU-I12)
- **Evaluation**: first matching row, top to bottom

| # | Condition | act |
|---|---|---|
| 1 | the app cannot tell whether a path is blocked | refuse |
| 2 | the picture would show any part of a window that shows a blocked folder, or a press, a key or a letter would go to it or to a window that belongs to it | refuse |
| 3 | what is to be typed names a path in a blocked folder | refuse |
| 4 | otherwise | act |

- **Also**: a window shows a blocked folder when one of these says so: the folder of a file explorer window, in any of its tabs, and the folders of the files it lists where it shows a search or "Home"; the address of a window that opens or saves a file; a full path in the window's title; the path its program was started with; a file its program registered with Windows as open, as Word, Excel and PowerPoint do. A file explorer window that lists more files of a search or "Home" than the app looks at, which is 300, is taken for one that shows a blocked folder. A program started with a blocked file is left alone until it ends, whatever it shows by then. While there is such a window, Windows' overviews of all windows are left alone too. The picture is judged before it is taken and after, and refused whole, not greyed; another window can still be looked at by itself. The list of open windows leaves the window out, for its title tells of what is in the folder. The person closes or minimizes the window to go on. Moving the pointer is not refused.
- **See**: PCU-A4 · PCU-I9 · PCU-I12 · PCF-I2
- **Why**: a person who blocked a folder does not expect it to be read off the screen. Greying leaves the edges, menus and previews of a window to chance.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcControl.java` · `quvi-desktop/hold/src/bin/hands/pc.rs` · `quvi-desktop/hold/src/bin/hands/places.rs` · `quvi-desktop/hold/src/bin/hands/plan.rs` · `quvi-desktop/src/main/pcControl/runHands.ts` · `quvi-desktop/src/main/pcUse/commandKeep.ts` · `quvi-desktop/src/main/pcUse/pcUseParts.ts` · `quvi-desktop/src/main/relay/pcControlCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-I14 · One window shows what agents can do on this PC, and turns it on and off
- **Applies to**: the app's window of what is allowed and what is blocked, [PC access…] in the tray
- **Rule**: the window is laid out by what a person comes to do. First what is allowed now, named by what the agent does with it, in which conversations, and with one press that ends it (PCF-I19). Under it, what can be allowed beforehand: the things this PC can be used for that no standing grant is there for. Then the folders the person blocked, to block one and to unblock one (PCF-I2). What is seldom needed is folded and nothing of it is left out: the record (PCF-C6), the range and the day of each grant, the always-blocked places, and how far a block holds. Before a thing is allowed beforehand, the same window says what the agent will do with it, where the result goes and until when, and lets the person pick the camera and which commands are asked about; the second press grants it, standing. Only what the window itself just offered is granted.
- **Also**: a thing that is not allowed is not forbidden: it is asked about when work needs it (PCU-I1), and the window says so. A folder is allowed only where work asks for one (PCF-I20). The app learns what the deployment sets (PCF-C5, PCU-C1) with each call, so a grant made here that the deployment does not let stand ends at the first use or when the server hears of it, whichever is first, and the window says that the company's settings go first.
- **See**: PCU-I1 · PCF-I2 · PCF-I19 · PCF-I20 · UX-I10 · UX-I28
- **Why**: the window once listed the app's own parts — grants, lists, places, a record — all open and equally loud, so a person had to know how it is built to find what they came for.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### PCU-C1 · Every limit is a deployment's setting, and each starts open
- **Applies to**: what a deployment sets, in a conversation, by those PID-I40 admits
- **Rule**: each kind of thing has a switch of its own, on until the deployment turns it off, and apart from the switch of the PC's files. What a grant starts as, whether it may stand until withdrawn, and for how long, are the settings of the files' grants (PCF-C5) and hold for every thing. A kind that no tool uses yet has no switch to show. Each change makes a Limit Version (BND-I3).
- **See**: PCF-C5 · BND-I3 · PID-I40
- **Why**: customers differ on what they close, and what is closed for all by the product cannot be opened by one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/PcFilesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PcFileSettings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PcThing.java`
- **Tests**: none
<!-- /generated -->

#### PCU-C2 · One tool looks, turns and withdraws
- **Applies to**: the camera
- **Rule**: `UsePcCamera` lists the cameras without turning one on, takes a picture, and withdraws the grant. A picture may name the camera, and a turn: degrees from where the camera points now, right and up being more, and the zoom as a share of what the camera has. For a camera with only a motor (PCU-I11) the degrees become a time, at a speed the app guesses. The answer has the picture for the model to see, where the camera points and how far it goes, and the name of the file kept in the conversation's workspace. Every orchestrator has the same tool. An app that cannot use a camera is told of at once.
- **See**: SHL-C11 · SHL-C14 · SBX-I16
- **Why**: people say "a little to the left"; a position in a camera's own numbers means nothing to them or to the agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCameraTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileTools.java` · `quvi-desktop/src/main/relay/pcCameraCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-C3 · The server knows a grant by its kind and never by its name
- **Applies to**: the copy of a grant on the server, and the Audit Log
- **Rule**: the copy holds the kind, the PC, the conversation and the times, and stands in the person's list of Allowances. One withdrawn there gives nothing more from then on, whether or not the app has heard. The Audit Log tells each use, the grant it ran by and the size of what came, and not the name of a camera or anything of the picture.
- **See**: BND-A3 · BND-C1 · PCF-C6
- **Why**: a person withdraws in one place, from wherever they are; the names of what they own are theirs.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcControl.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcGrantCopies.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcGrants.java`
- **Tests**: none
<!-- /generated -->

#### PCU-C4 · One tool runs, looks at, stops, fetches and withdraws
- **Applies to**: the command line
- **Rule**: `UsePcShell` runs a script, tells how one that goes on is doing, stops it, fetches a file or a whole output, and withdraws the grant. An answer has the exit code, and the two outputs apart, each with its head and tail when they are long. A command is named by the call that started it, and only the PC that runs it takes a call about it. The app says which shell it has; a script for another is refused at once. Every orchestrator has the same tool. The Audit Log tells the grant and the exit code, and nothing of the command or its output; the PC's own record tells the command to its person.
- **See**: SHL-C11 · SHL-C12 · PCU-C3
- **Why**: what an agent knows of shells it can use as it stands, and an output that fills the conversation helps nobody.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcShellTool.java` · `quvi-desktop/src/main/relay/pcShellCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-C5 · A deployment sets how the questions start, and may hold them
- **Applies to**: `shellAsk` and `shellAskHeld`, beside the switch of PCU-C1
- **Rule**: `shellAsk` is what the window that grants the command line has picked at first: risky commands until set, or none, or every one. The person may pick another. With `shellAskHeld`, off until set, they may not pick to be asked less, and a grant made before that asks less follows the deployment's from the next command on.
- **See**: PCU-C1 · PCU-I6 · BND-I3
- **Why**: the measure is an option, and the product's first value is the one its people chose.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/PcFilesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PcFileSettings.java` · `quvi-desktop/src/core/pcShell.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-C6 · Two tools look at the screen and use the mouse and the keyboard
- **Applies to**: the screen, the mouse and the keyboard
- **Rule**: `LookAtPc` looks and tells which windows are open; it ends the three grants when the person says so. `ControlPc` does up to twenty steps in order and answers with a picture of what came of them. A look needs the screen, and names the mouse and the keyboard where the work will go on to them, so that one window asks for all of it; steps need the screen and what they use. Every orchestrator has the same tools, and work handed over by voice reaches them as typed work does. Where the turn's model is shown no images it is told so, and not to guess. A turn that may not look is not given `ControlPc`. The app says that it can do this, which is one on Windows; the bar takes the place of the notification and the list of recent runs. The picture stays on the server until the model was given it, and is then deleted; the conversation keeps it no longer than any picture a tool shows. What is typed is in no line of the Audit Log.
- **Also**: a deployment narrows what was granted: whether agents click and drag or only move the pointer and scroll (they click); the windows they may see and use (all); windows closed to them (none); whether windows that show a folder the person blocked are left alone (they are, PCU-I13). A window is named by its program's file name or by words of its title, and a closed one is grey in a picture. The PC judges these from what goes with each call, and one the server does not name is closed. Where the names on the app's windows are hidden from agents (PCF-C5), those windows are grey too.
- **See**: SHL-C11 · SHL-C12 · SHL-C14 · AGH-I35 · QAP-C24 · PCU-C1
- **Why**: a click whose outcome has to be asked for costs a second round of the model for each step. A title or a program's name is what an administrator can write down; a window has no other lasting name.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/PcFilesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ControlPcTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/LookAtPcTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcControl.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PcFileSettings.java` · `quvi-desktop/hold/src/bin/hands/plan.rs` · `quvi-desktop/src/core/pcControl.ts` · `quvi-desktop/src/main/relay/pcControlCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-C7 · A deployment may let commands into what people blocked
- **Applies to**: `shellKeepsBlocked`
- **Rule**: on until set: PCU-I12 holds. Off, commands reach blocked places without a question for that, the permissions that were changed are put back before the next command, and the window that grants the command line says so. The places the deployment blocks (PCF-C5) are kept from the file tools only, either way.
- **See**: PCU-C1 · PCU-I12 · BND-I3
- **Why**: the measure is an option, and some deployments may not have permissions changed on their PCs. The deployment's list can name patterns and system folders, which no permission of the person's closes.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/PcFilesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PcFileSettings.java` · `quvi-desktop/src/core/pcShell.ts` · `quvi-desktop/src/main/pcUse/commandKeep.ts`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### PCU-A1 · A picture is not looked through before it leaves, though a file is
- **Applies to**: a look, beside PCF-I6
- **Rule**: a picture goes to the server as it was taken. Faces and screens in it are not covered.
- **Why**: the person chose the moment and sees the same picture on their screen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PCU-A2 · The rules for commands help the person, and only the blocked places are held
- **Applies to**: PCU-I6, beside the hold on the file program (PCF-I4)
- **Rule**: a script is judged by what it says. A program it starts may do more than that. Windows keeps it from what the person blocked (PCU-I12), and from nothing else: not from a folder that was not opened, nor from what the deployment blocked. An output is not looked through before it leaves, though a file is (PCF-I6).
- **Why**: a shell held to a few folders is not one; a deployment that needs a wall turns the switch off (PCU-C1).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/bashRules.ts` · `quvi-desktop/src/core/powershellRules.ts`
- **Tests**: none
<!-- /generated -->

#### PCU-A3 · A confirmation of quring in a browser is not told from another page
- **Applies to**: PCU-I9 where the person uses quring in a browser and not in the app
- **Rule**: the agent is told not to press a confirmation of quring's, and nothing on the PC keeps it from it. A deployment that needs the wall closes the browser's window by the title of the page (PCU-C6).
- **Why**: the PC sees a browser's window and not whose card stands in it. It is written down so that nobody takes PCU-I9 for a wall there.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PCU-A4 · The screen shows what the grants of files keep closed
- **Applies to**: PCF-I2 and PCF-I18 beside a grant of the screen
- **Rule**: a folder that is not granted or that the deployment blocked, and a file of one the person blocked where no window tells its path, can be seen and used in a program's window, and what was seen can be sent on without the question that follows a file that was read (PCF-I14). Not told are a file opened from within a program that shows only its name, one of several files in a program that was started with another, a path a command window is at, a page of a browser that hides its address, the small pictures on a folder's icon, a name typed without its folder, and a copy of a file elsewhere. The window that grants the screen says that this cannot always be told. The agent is told not to open by hand a place the file tools refused.
- **Why**: a picture bears no path, and Windows does not say which files a window shows. Nor does it refuse one: what is pressed in a program is done by the person's own (PCU-I12). What PCU-I13 knows is less than all. A deployment that relies on the grants of files closes the screen, or lists the windows it allows.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Recording, and looking again and again without being asked**.
- **Knowing people by their faces**.
- **The screen, mouse and keyboard of a Mac or a Linux PC**: not yet; the app there does not say it can.
- **Looking at and working quring's own screen**: SHL-C25.
- **A camera that has a server of its own**: that server's.
- **What a kind of thing without a tool will do in the frame**: written here with its tool.
