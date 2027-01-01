# PC files — Business Intent

> ID prefix: PCF
> Related: `app_shell` (SHL-C8 the app's link · SHL-C11–SHL-C14 PC calls) · `remote_dirs` (RD — the other calls the app runs) · `sandbox` (SBX-I8 · SBX-I23) · `quring_trigger` (PTG-I2) · `quring_identity` (PID-I40) · ADR c7gngq · ADR ev2e05

## 1. Purpose / Why

People's work is in files on their PC, and many deployments have no cloud drive an agent could read instead. With the desktop app running, a conversation's agent finds, reads, changes and makes files on the PC of the person who made the conversation: "fix the spreadsheet on my desktop" changes that file, and the person opens it in their own program. Nothing on the PC is open at first. When a piece of work needs files, the app offers the folders that look right and the person grants the one it may use. People do not know beforehand which of their files are sensitive, and often see it only when they open one, so the PC also looks through a granted file and asks before one that looks sensitive leaves it. This file owns what a grant gives, how it is asked for without telling the names of what is on the PC, what stays blocked even inside a grant, and versions that make a change easy to take back.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| granted | In a place the person has granted (PCF-I18), and not blocked. Only what is granted is found, read or changed. |
| blocked | In a place of one of the three lists (PCF-I2). The agent's tools neither read nor change anything there, granted or not. |
| system-held | On this PC the operating system itself keeps the file helper out of what is blocked (PCF-I7). |
| app-held | On this PC only the app's own judgement keeps it out. |
| has read | A conversation in which a PC file's content has been read, for as long as the conversation lives. |

### Actions

| Action | Meaning |
|---|---|
| find | List files by name, place or date, without their content. |
| read | Copy a file's content from the PC to the conversation. |
| save | Put new content in a file that stands on the PC. |
| create | Make a file where none stood. |
| move | Rename a file or put it elsewhere on the PC. |
| delete | Put a file in the PC's recycle bin. |
| open | Open a file in the PC's own program for it. |
| offer | Show the person places on their PC to grant. |
| grant | Let a conversation, or every conversation of the person, use a place. |
| withdraw | End a grant. |
| block | Add a place to a list. |
| unblock | Take a place off a list. |
| ask | Wait for the person's decision before acting. |
| run | Act without asking. |
| refuse | Do nothing and say so. |
| keep | Store what stood in a file before a change. |
| undo | Put back what was kept, moved or deleted. |

### Other terms

- **the person**: the one who made the conversation, on whose PC the app runs.
- **the app**: the desktop app (SHL).
- **file helper**: the separate program of the app's that alone touches the files, except the recycle bin and the kept versions, which the app itself reaches (PCF-I7). It does the actions above and nothing else, and takes no command and no code.
- **place**: a folder, or one file.
- **grant for a conversation**, **standing grant**: one that ends with its conversation, and one that lasts until it is withdrawn.
- **always-blocked place**: a place of PCF-I3.
- **app's window**: a window the app draws itself, which neither the server nor the console page can press.
- **file that runs**: a program, a script or a shortcut that runs when it is opened, and a document that holds macros — told by its name or by its content.

## 3. Invariants

### What is granted

#### PCF-I18 · Nothing on a PC is used until the person grants its place there
- **Applies to**: every find, read, save, create, move, delete and open
- **Rule**: only a file in a granted place is used, and a blocked place inside it stays blocked (PCF-I2). A place is granted only by the person's press in the app's window. Grants are kept and applied on the PC, by the place's real path and its own identity on the disk (PCF-I4); no call, card or setting of the server makes one. A whole drive and the person's whole home are not granted: the window asks for a narrower place. A file the person attaches to a conversation needs no grant.
- **See**: PCF-I2 · PCF-I4 · PCF-I19
- **Why**: people cannot say beforehand which folders an agent must not see, and a folder nobody thought of would stand open. Granting the whole drive would be that again.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/pcGrants.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts` · `quvi-desktop/src/main/pcFiles/pcGrantAsk.ts` · `quvi-desktop/src/main/pcFiles/pcGrants.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I19 · A grant is for reading, with what is under it, for the conversation, unless the person says otherwise
- **Applies to**: a grant when it is made, and afterwards
- **Rule**: the window starts from these, shows them, and lets the person change each: a folder with everything under it; for reading only; for this conversation. The person may pick one file instead of a folder, or make the grant standing. The first save, create, move or delete in a place granted for reading asks, in the app's window, to grant that place for changes; after a no, that turn asks no more for it. A grant for a conversation covers no other one, a session that was handed work from it included. A grant ends when it is withdrawn, when its conversation is deleted, when the time the deployment sets for it is over, or when the deployment stops allowing it. The person sees all grants in the app's window (PCU-I14) and withdraws any with one press; asked to in a conversation, the agent can withdraw but not grant. The person's one list of Allowances (BND-C3) has them too, without the places' names; one withdrawn there ends in the app when it next asks what is over, and until then quring takes nothing that came by it. What is under way in a place stops when its grant ends.
- **See**: PCF-C5 · PCF-I9 · BND-I4 · BND-C3
- **Why**: work folders are divided by month and by customer, so a grant without what is under it would ask again at each step. No one can say when a piece of work is over, so a grant for "this work" would ask at every further question; a standing one is forgotten.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/EditPcFilesTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PcFileSettings.java` · `quvi-desktop/src/core/pcGrants.ts` · `quvi-desktop/src/main/pcFiles/pcFilesUse.ts` · `quvi-desktop/src/main/pcFiles/pcGrantAsk.ts` · `quvi-desktop/src/main/pcFiles/pcGrants.ts` · `quvi-desktop/src/renderer/pc-files.ts` · `quvi-desktop/src/renderer/pc-grant.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I20 · The app picks what to offer, and whether the agent reads the names on its windows before the grant is the deployment's to set
- **Applies to**: a piece of work that needs a place that is not granted
- **Rule**: the agent sends what it looks for, in words, and why. The app picks at most three places to offer, on the PC alone, from folder and file names that match, the PC's own list of recent documents, places granted before, and the desktop, the documents and the downloads. A blocked place is not offered. A call's answer carries none of the names. With nothing that matches, the window says so. The system's own folder dialog opens from the window, at the person's press only (SHL-C26). Where the work will change files too, the one window asks for that as well. The answer to the call tells the place the person granted, or that none was granted. An agent that looks at the person's screen (SHL-C25) reads what stands on that window as the person sees it, the names too: that is no grant, and opens nothing. A deployment may hide them (PCF-C5): then the app leaves them out before anything goes to the page, with what lets one be guessed, as how many files there are, how big one is, of what kind, why one is marked and whether any was found, and the server passes on no reading that still holds them. This holds for every window of the app on which names of the PC stand. The window keeps the person's own words apart from the reason the agent gives.
- **Also**: a path the agent names is only a word to look for. Picking what to offer reads names and dates, never the content of a file. The voice alone, when the person asks it about that window, is told the names that stand there also where they are hidden from the agent, on the page inside the app; to a browser's tab they then do not go at all (QAP-C36). There, nothing the voice says after it was told one is kept in the conversation but that it was left out, and what it hands on to the agent (QAP-C24) goes without them and without what the voice had answered. What the person says themselves stays as they said it. Why a file is marked, and the places the app suggests to block, are told to neither.
- **See**: PCF-I16 · PCF-I17 · PCF-C5 · QAP-C21 · QAP-C24 · QAP-C36 · SHL-C25
- **Why**: an agent cannot name a folder it has never seen, and to show it the names so that it can choose would tell what is on the PC before anyone agreed. An agent misled by words in a file may ask for a place the work does not need, so the person sees whose words they are.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ReadPcFilesTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/PersonsWords.java` · `quvi-desktop/src/core/pcOffer.ts` · `quvi-desktop/src/main/pcFiles/pcFilesParts.ts` · `quvi-desktop/src/main/pcFiles/pcGrantAsk.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I21 · What is granted already is not asked again
- **Applies to**: asking for a grant
- **Rule**: the agent looks in granted places first and asks only when what it needs is not there. One window can grant several places. A place the person did not grant is not offered again in that conversation until the person names it. At the third grant of the same place, the window offers once to make it standing. A trigger's run is a conversation of its own, so without a question it uses standing grants only.
- **See**: PCF-I13
- **Why**: a question that comes too often is answered without being read. Three is arbitrary.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ReadPcFilesTool.java` · `quvi-desktop/src/main/pcFiles/pcGrantAsk.ts` · `quvi-desktop/src/main/pcFiles/pcGrants.ts`
- **Tests**: none
<!-- /generated -->

### What is blocked

#### PCF-I2 · Three lists block, anyone's block counts, and only a person at the PC unblocks
- **Applies to**: the always-blocked places, the person's own list and the deployment's list
- **Rule**: a place on any one list is blocked, with everything under it. The person adds to their list in the app's window or by saying so in a conversation, and an addition takes effect at once without a question. A place leaves the person's list only when the person confirms it in the app's window, which says that what was allowed before reaches it again. The deployment's list only adds: it takes nothing off another list, and the person cannot take a place off it. Nobody takes off an always-blocked place; a person who wants one file of it used attaches that file to the conversation. The lists are kept and applied on the PC. A blocked place is blocked inside a granted one too, and taking a place off a list grants nothing. The person's list may stay empty: nothing asks for it to be filled. On Windows the person's list holds for commands too (PCU-I12).
- **See**: PCF-I3 · PCF-I18 · PCF-C5 · PCU-I12
- **Why**: a block tightens, so asking would only slow it; an unblock is what an attacker would want, so it is out of reach of the server, the console page and the agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/EditPcFilesTool.java` · `quvi-desktop/src/core/pcPlaces.ts` · `quvi-desktop/src/main/pcFiles/pcFilesUse.ts` · `quvi-desktop/src/main/pcFiles/pcLists.ts` · `quvi-desktop/src/main/relay/pcBlockCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I3 · The places blocked from the start are whole areas, not a list of programs
- **Applies to**: the always-blocked places on Windows
- **Rule**: blocked are the person's application data as a whole (browser profiles, password managers, mail and messenger stores, startup programs, certificates, the app's own settings, lists and kept versions); every file and folder directly in the person's home whose name starts with a dot; a certificate folder named `NPKI`, `GPKI` or `EPKI` on any drive; the system's and the installed programs' folders, their shared data, other people's homes, the account's registry file, the recycle bin and volume snapshots; and the file systems of Linux distributions on the PC. Another operating system's list names the same kinds of place.
- **Also**: no path given to an action reaches the recycle bin or the kept versions. A delete, a keep and an undo use them only as PCF-I7 says.
- **See**: PCF-I7 · PCF-I10
- **Why**: naming programs one by one misses the next browser or tool, and sign-in data lives in these areas whoever made the program.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/pcPlaces.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I4 · The PC judges the file it has opened, not the path it was given
- **Applies to**: every action on a file
- **Rule**: the file is opened first, its real place is asked of the operating system, and only when that place is granted and not blocked is anything of it read or changed — through that same opening. A blocked folder is known by its path and by its own identity on the disk, and either one is enough; a granted one has to match by its path, and by its identity too where the disk gives one — for one file its folder's, since a program that saves may put a new file in the old one's place. A judgement that fails refuses. The judgement is the PC's alone; the server may add a reason to ask and never removes one.
- **See**: PCF-I5 · PCF-A1
- **Why**: one place has many names, and only the PC can tell which place a name leads to; judging and then opening again leaves a moment in which the file can be exchanged.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/hold/src/bin/files.rs` · `quvi-desktop/src/core/pcPlaces.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I5 · No other name of a blocked file reaches it
- **Applies to**: a path given to any action
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | refuse |
|---|---|---|---|
| 1 | the path names a device, a volume snapshot, a named stream of a file, or the PC itself as a network server | no | yes |
| 2 | the real place, once short names, letter case, trailing dots and spaces, links, junctions and substituted or mapped drives are resolved, is blocked | no | yes |
| 3 | the folder it is in was renamed or moved after it was blocked | no | yes |
| 4 | the file has several names on the disk and one of them is blocked, or its names cannot be read | no | yes |
| 5 | it is on a network share, a folder on a network share is blocked, and the PC cannot tell whether the two are the same place | no | yes |
| 6 | otherwise | yes, as PCF-I6 and PCF-I9 say | no |

- **Why**: a granted folder may hold a link or another name that leads into a blocked place, and every name a list does not foresee is a way in.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/hold/src/bin/files/windows.rs` · `quvi-desktop/src/core/pcPlaces.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts` · `quvi-desktop/src/main/pcFiles/thisPc.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I6 · A granted file is looked through on the PC, and one that looks sensitive is asked before it leaves
- **Applies to**: a read of a file in a granted place; rows 2 and 3 also to a save, move or delete
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | ask | refuse |
|---|---|---|---|---|
| 1 | it is locked with a password, or encrypted by an information-protection program | no | no | yes, saying so to the person |
| 2 | its name is that of a file of secrets or keys, or is among the words for sensitive papers (pay, appraisal, diagnosis and the like) | no | yes | no |
| 3 | its content holds a private key, or an access key of a widely known form | no | yes | no |
| 4 | it bears a sensitivity label the deployment counts as sensitive, or its text is marked as confidential | no | yes | no |
| 5 | its text holds a resident registration number, or five or more card or account numbers, an account number counting only beside a word for one | no | yes | no |
| 6 | its text cannot be read by the app, as in a scan or a photograph | no | yes, once for each granted folder, with all such files together | no |
| 7 | otherwise | yes, as PCF-I9 says | no | no |

- **Also**:
  - The look is the PC's alone. Until the person answers, neither the content nor what was found of it leaves the PC. Files found together are asked in one window, which says of each what marked it; the person leaves them out, picks among them, or lets all be read. An answer holds for that file as it is, in that conversation.
  - The agent is told how many files were not read, not what marked them. A find tells a file that row 2 marks by number only, without its name, until the person lets it be read.
  - A resident registration number is told by its form alone, not by its last digit: the numbers given since October 2020 carry none that can be checked.
  - The words, the labels and the numbers are first values; a deployment may add to them (PCF-C5). Where labels are not named by the deployment, any label whose name says confidential counts.
- **See**: PCF-A5 · PCF-C3 · PCF-I9
- **Why**: people cannot sort their files beforehand, and once a file has gone to the model it cannot be called back. Asking for every file would make the answer a reflex, so only what is marked is asked. Scans and photographs are where identity cards and bankbooks are. Five is arbitrary.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ReadPcFilesTool.java` · `quvi-desktop/hold/src/bin/files/look.rs` · `quvi-desktop/src/core/pcAsks.ts` · `quvi-desktop/src/core/pcLook.ts` · `quvi-desktop/src/main/pcFiles/lookAsk.ts` · `quvi-desktop/src/main/pcFiles/lookText.ts` · `quvi-desktop/src/main/pcFiles/lookThrough.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts` · `quvi-desktop/src/main/relay/pcChangeCalls.ts` · `quvi-desktop/src/main/relay/pcFileCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I7 · The operating system holds the file helper where it can, and no folder's permission is changed
- **Applies to**: the file helper on a PC
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | refuse |
|---|---|---|---|
| 1 | the PC can hold a program out of named places, and the helper started so held | yes, system-held | no |
| 2 | the PC can, and the helper could not be started so held | no | yes |
| 3 | the PC cannot, and the deployment allows only system-held PCs (PCF-C5) | no | yes |
| 4 | otherwise | yes, app-held | no |

- **Also**: whether the PC can is asked of the PC, never told from its version. PCF-I4 applies on every row. The helper has no network of its own, and never reaches the recycle bin or the kept versions: the app itself, outside the hold, puts a file there and takes it back. It does so only for a file PCF-I4 let through, and takes back only what it put there, to a place PCF-I4 lets through again. Both ways the file is known by its own identity on the disk, and one that would be deleted for good stays or is written back. One that saves may write only in the folder of that file, and one that moves a file only in its folder and in the one it goes to. Where the system opens to a program only what is named, the app names each time it starts the helper the places granted to that conversation, less what is blocked, and the blocked places as closed besides. It names no place inside a blocked one. A place granted later is open from the next start. Picking what to offer (PCF-I20), and looking at the granted places with the folders above them before the helper that reads is started, use a start of its own, which names the folders directly under each drive, less what is blocked, and is asked for names and dates only. Learning the identity of the folders the deployment blocks (PCF-I4) uses another, which names those folders alone and is asked for their identity only. Installing and using it needs no administrator, and leaves no permission of the person's files changed, so removing the app leaves nothing to put back. Where commands are run, the folders the person blocked are another matter (PCU-I12). The person is told which of the two holds on this PC.
- **See**: PCF-I4 · PCF-A4 · PCU-I12
- **Why**: the app runs as the person and may open whatever they may, so a mistake in its judgement needs something behind it. A permission written on a person's folders outlives the app and is hard to undo, and many customers' PCs give no administrator. Falling to the app's judgement in silence after a failure would hide that the hold is gone.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/hold/src/main.rs` · `quvi-desktop/src/core/pcPlaces.ts` · `quvi-desktop/src/main/pcFiles/fileHelper.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts`
- **Tests**: none
<!-- /generated -->

### The person's part

#### PCF-I8 · The window that grants a place says where its files go
- **Applies to**: every window that asks for a grant
- **Rule**: it says that the names of the files in the place and what is read of them go to this server and to the model that answers, naming both as they are now, and that a copy stays with the conversation until the conversation goes. There is no question before it for the PC as a whole. After a grant, a read in it is not asked for where it goes. What a turn read and changed is named with its answer, and the app shows while files are being used.
- **See**: PCF-I18 · PCF-I20
- **Why**: a person can weigh where files go when they pick the folder; asked at each file they stop reading.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/main/pcFiles/pcGrantAsk.ts` · `quvi-desktop/src/renderer/pc-grant.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I9 · What is asked, and what runs
- **Applies to**: an action on a granted file that PCF-I6 does not ask for
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | ask |
|---|---|---|---|
| 1 | create or save a file that runs, or move a file under a name that makes it one | no | yes |
| 2 | open a file that runs | no — the person opens it themselves | no |
| 3 | delete where there is no recycle bin | no | yes |
| 4 | the turn would delete, save or move more than ten files that stood before it, each of the three counted apart and a folder by the files in it | no | yes, once with the whole list |
| 5 | otherwise | yes | no |

- **Also**: ten is the first value; the person and the deployment may change it. No tool deletes for good or empties the recycle bin. A question about a PC's file is asked in the app's window.
- **See**: PCF-I6 · PCF-I10 · PCF-I11 · PCF-A2
- **Why**: only what matters is worth asking, and what can be taken back need not be asked. What runs by itself, what is gone for good and what touches many files at once cannot be taken back by looking at one answer. Ten is arbitrary.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/pcAsks.ts` · `quvi-desktop/src/main/relay/pcChangeCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I10 · What stood in a file is kept on the PC before the first change of a turn
- **Applies to**: a save on a file that stood before the turn, and a move onto one
- **Rule**: what stood there is copied to the app's own store on the PC and checked against the original before the file changes. Where it cannot be kept, the file is not changed. Later changes of the same turn to that file keep nothing more, unless the person changed it in between. The answer offers undo for each saved, moved and deleted file; an undo is a change like any other and keeps what stood. Where another file has since taken the place of a moved or deleted one, the undo puts the file beside it, under a name that says so. Kept versions have no limit of number or age unless the deployment or the person sets one.
- **See**: SBX-I23 · PCF-I9
- **Why**: keeping is what lets a save, or a move onto a file, run without a question; it is the conversation files' rule, so a person learns one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/EditPcFilesTool.java` · `quvi-desktop/src/main/pcFiles/keptVersions.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts` · `quvi-desktop/src/main/relay/pcChangeCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I11 · A save never writes over what the person did meanwhile
- **Applies to**: a save on a file read before in the conversation
- **Evaluation**: first matching row, top to bottom

| # | Condition | save | create |
|---|---|---|---|
| 1 | another program holds the file | when it is let go, within ten minutes, judged again by this table | after ten minutes: the new content, beside it under a name that says so |
| 2 | its content is not what was read | no — the agent reads it again and makes its change on that | only when both changed the same part: the new content, beside it |
| 3 | otherwise | yes, whole or not at all | no |

- **Also**: what was read is the content this conversation last read from the file or saved to it; a file it has not read is not saved to. The person is told that a save waits for their program to close the file. Where a save would lose what the person gave the file — a read-only mark, other names of it, permissions or an encryption of its own that the new content cannot carry — the file is left as it is, and the new content goes beside it.
- **Why**: a spreadsheet is usually open when someone asks about it, and work typed by a person is worth more than an agent's turn. Ten minutes is arbitrary.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/EditPcFilesTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-desktop/src/core/pcSave.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts` · `quvi-desktop/src/main/relay/pcChangeCalls.ts`
- **Tests**: none
<!-- /generated -->

### Who sees it, and where it can go

#### PCF-I12 · Only the person's own turns use their PC
- **Applies to**: a conversation several people take part in
- **Rule**: the tools of PCF-C1 are given only to turns the person started. Before the first read in a conversation others see, and again before the next read after someone joins, the app's window asks, saying how many see it.
- **See**: SBX-I8 · MSG-I23
- **Why**: another participant would use a PC that is not theirs, and an answer shown to several people cannot be taken back.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileTools.java` · `quvi-desktop/src/main/pcFiles/pcFilesUse.ts` · `quvi-desktop/src/main/pcFiles/pcGrantAsk.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-I13 · A trigger's turn has no rule of its own
- **Applies to**: a turn a trigger started
- **Rule**: every rule here holds as in a turn the person typed. What is asked waits for the person as any PC call does and is not done when no answer comes. With the app not linked the action is refused at once, in words.
- **See**: PTG-I2 · SHL-C12
- **Why**: there is no state in which no person is present; what a piece of work needs decides whether it asks, not who is looking.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ReadPcFilesTool.java`
- **Tests**: none
<!-- /generated -->

#### PCF-I14 · In a conversation that has read, a tool that sends something out is confirmed by the person
- **Applies to**: a tool call in a conversation that has read, and in a session that was handed work from one
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | ask |
|---|---|---|---|
| 1 | a command in the sandbox, `ssh` and `scp` included | yes, as without PC files | no question is added |
| 2 | a tool of a registered MCP Server that does not declare itself read-only, and that its server declares to ask the person itself | — | the server's own question; none is added |
| 3 | another tool of a registered MCP Server that does not declare itself read-only | no | yes, showing where it goes, what is sent and the names of PC files in it |
| 4 | opening a web address that neither the person wrote nor a search returned | no | yes, once for each site in a conversation |
| 5 | otherwise | yes | no |

- **Also**:
  - Rows 3 and 4: what is sent, and the address, stand on the card whole (QRG-I4).
  - Row 3: a call its server declares to be a preview (AGH-I40) sends nothing on, so it is row 5; the call that runs is row 3.
  - Row 4: the address has to be the very one written or returned; more after it makes it another. What an app, a trigger or another agent said in a turn of the person is not the person's word, and neither are words added to a running turn, whose writer the record does not tell. An address in a question the agent asked stays the agent's when the person picks it. An address of a site the search words named does not count as returned.
  - Row 4: an orchestrator's own tool that opens an address cannot ask, and cannot be turned off once a turn runs, so it is off in such a conversation, and in every turn in which `ReadPcFiles` can read, from the turn's start; `FetchWeb` takes its place. Codex searches and opens addresses with one tool, so there its own search goes off too, and the conversation searches only where the deployment's search is a tool of an attached server (AGH-I31).
  - Where what the conversation read, or where an address came from, cannot be told, the person is asked.
- **See**: PCF-I15 · QRG-I4 · RD-I2 · AGH-I31 · AGH-I40 · WS-I11 · WS-A4
- **Why**: a file may hold words meant for the agent, and no model tells them apart every time. The question stands where a tool acts in the person's name or carries text to an address the agent made up. An address alone can carry a file's content.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sidecar/claude/src/options.ts` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/codex/CodexConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileReadCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/SentAfterPcFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/WebAddress.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RelayTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/PersonsWords.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/StoredOpenableAddresses.java`
- **Tests**: none
<!-- /generated -->

#### PCF-I15 · The sandbox's network stays as the deployment has it
- **Applies to**: the sandbox of a conversation that has read
- **Rule**: reading a PC file changes nothing about what the sandbox reaches. A deployment may set that such a conversation's sandbox loses the public internet; the setting is off until a deployment turns it on.
- **See**: SBX-I14 · PCF-A3 · PCF-C5
- **Why**: the sandbox is there to be used freely, and taking its network away in the middle of work breaks what people use it for. A customer that weighs it otherwise has the setting.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PCF-I16 · What a file says is data
- **Applies to**: the content and the name of every file read or found
- **Rule**: it is given to the model as outside data. Nothing in it unblocks a place, answers a question or changes a setting.
- **See**: PCF-I2 · PCF-I14
- **Why**: a person opens files other people sent them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/OutcomeNotices.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ReadPcFilesTool.java`
- **Tests**: none
<!-- /generated -->

#### PCF-I17 · A refusal does not tell what is blocked
- **Applies to**: what the agent and the server are told of a place that is blocked or not granted
- **Rule**: inside a granted place, they are told that the file is not there or is blocked, the same words for both. Of a path outside every granted place they are told only that it is not granted, whether or not anything is there. A find says that blocked places were not looked at, without their number or names. The person sees their list in the app's window.
- **Why**: the name of a folder someone chose to hide says much of what is in it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/OutcomeNotices.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ReadPcFilesTool.java` · `quvi-desktop/src/core/pcFind.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts` · `quvi-desktop/src/main/relay/pcBlockCalls.ts`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### PCF-C1 · Two tools, one that reads and one that writes
- **Applies to**: the tools a person's turn is given while the app is on the feature
- **Rule**: `ReadPcFiles` asks for a grant (PCF-I20), finds in granted places, and reads a file into the conversation's workspace by reference — the model is told its name and size, and reads the content with the tools it has for workspace files. `EditPcFiles` saves and creates from a workspace file, moves, deletes, opens, undoes, withdraws a grant, and blocks a place; asked to unblock, it only brings the app's window up. What the agent changes is a copy under `outputs/`, so the Canvas and its earlier versions work as for any result.
- **See**: SBX-I16 · SBX-I23 · AGH-I35
- **Why**: a tool each for a read and a write is what quring's other functions have; a file through the model is cut short and costs its length.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/EditPcFilesTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ReadPcFilesTool.java`
- **Tests**: none
<!-- /generated -->

#### PCF-C2 · The calls are PC calls of quring's own
- **Applies to**: how the two tools reach the PC
- **Rule**: each use is a PC call (SHL-C11) of a kind only quring creates, for the turn's person and conversation. It is listed only to an app that says it can do it — finding and reading in granted places are one ability, changing and opening files another, the lists of PCF-I2 a third; an app that knows no grants is given no call that finds or reads. The tool waits for the call's end and takes the call back when its turn stops. A tool's own limit of time on one use is never shorter than the call's: what the person answered late is still told. No app linked, or one that says it cannot, is told to the agent at once. The app's [지금 모두 중지] stops them with the rest.
- **See**: SHL-C11 · SHL-C12 · SHL-C14 · RD-I18
- **Why**: the waiting, the single decision, the expiry and the stop are the same for all that is done on a PC.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallWait.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcFileTools.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/ToolHandler.java` · `quvi-desktop/src/main/pcFiles/pcFilesParts.ts` · `quvi-desktop/src/main/relay/pcBlockCalls.ts` · `quvi-desktop/src/main/relay/pcChangeCalls.ts` · `quvi-desktop/src/main/relay/pcFileCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-C3 · A file crosses in parts, with no size limit of its own
- **Applies to**: a read's and a save's content
- **Rule**: it is sent in parts and goes on from where it broke off. A deployment may set the largest size; the first value is none, and the workspace's own limit holds. What a save carries is the workspace file as it stood when the agent asked for the save. A file kept only online is fetched when it is read, never by a find. A file an information-protection program has encrypted is not worked around: the person is told it cannot be read.
- **See**: SHL-C12 · PCF-C5
- **Why**: business files pass the size a single message carries.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-desktop/src/main/relay/pcChangeCalls.ts` · `quvi-desktop/src/main/relay/pcFileCalls.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-C4 · A find answers soon and says what it did not look at
- **Applies to**: a find
- **Rule**: it looks in the granted places only. Every result passes PCF-I4 before it is told. After thirty seconds it ends with what it found and what it has not looked at. The app keeps no index of its own.
- **Why**: a list of all of a person's file names would be one more thing to protect. Thirty seconds is arbitrary.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/pcFind.ts` · `quvi-desktop/src/main/pcFiles/pcFiles.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-C5 · The deployment's settings
- **Applies to**: what a deployment sets, in a conversation, by those PID-I40 admits
- **Rule**: a block (PCF-I2) needs none of them turned on. First values in parentheses — the feature (off; where it is on, nothing is open until a person grants it, PCF-I18) · what a grant starts from: how long (the conversation), what is under a folder (with it) · whether a person may make a grant standing (yes) · how long a standing grant lasts (until withdrawn) · more words, labels and numbers to ask about (none) · files whose text cannot be read (asked, PCF-I6 row 6) · places to block, which may use the PC's variables and name patterns (none) · reading only (off) · system-held PCs only (off) · how many files are changed before asking (ten) · the largest file (none) · how many versions are kept and for how long (no limit) · the file's path in the Audit Log (off) · the names on the app's windows hidden from the agent (off, PCF-I20) · closing the public internet to the sandbox of a conversation that has read (off). Each change makes a Limit Version (BND-I3).
- **See**: PID-I40 · PCF-I2 · PCF-I7 · PCF-I15
- **Also**: a setting that no longer allows a grant ends it. A change of a setting never widens a grant a person has made.
- **Why**: customers differ on each of these, and each works untouched.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/PcFilesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PcFileSettings.java` · `quvi-desktop/src/core/pcFileArgs.ts` · `quvi-desktop/src/main/pcFiles/pcGrants.ts` · `quvi-desktop/src/main/pcFiles/thisPc.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-C6 · What is recorded
- **Applies to**: every action, every grant and its end, and every change of a list
- **Rule**: the Audit Log holds the person, the device, the conversation, the action, the number and sizes of files, whether it was asked, the outcome and the kind of a refusal — no path unless the deployment sets it, and never content. The PC holds, for the person, the path, the time, the fingerprints of the content before and after, and what was refused as blocked. A grant, its end, a block and an unblock are recorded in both, on the server without the place's name, and an action tells the grant it ran by. Of a file PCF-I6 asked for or left out, the server records that it was, not what marked it. A change of the deployment's settings (PCF-C5) is one line naming who and what was set, and no place's name.
- **See**: SHL-C13 · AU-C9 · AU-C11 · BND-I5 · BND-I6 · BND-C1
- **Why**: a reviewer must see that something happened, and the names of a person's files are theirs unless the deployment decides otherwise.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcGrants.java` · `quvi-desktop/src/main/pcFiles/pcFilesParts.ts` · `quvi-desktop/src/main/pcFiles/pcFilesUse.ts` · `quvi-desktop/src/main/pcFiles/pcGrants.ts` · `quvi-desktop/src/main/pcFiles/pcRecord.ts` · `quvi-desktop/src/main/pcFiles/pcTold.ts`
- **Tests**: none
<!-- /generated -->

#### PCF-C7 · The hold is checked on a PC with made-up files only
- **Applies to**: the check of the system's hold (PCF-I7) on one PC, a PC call of kind `pc_hold_check`
- **Rule**: every check is asked in the approval window (SHL-C14), which says what is made, checked and deleted, and is never remembered. The app makes one new folder of made-up files among the PC's temporary files, and starts a program held to part of it that tries the rest. It then has the file helper itself, held to one granted folder and to one granted file of it, read there as it does for a conversation. Held to one folder open for writing, the helper then makes a file there, saves over one, puts the kept version back, and is tried on what a save must leave as it is (PCF-I11): a file another program has open, one changed meanwhile, one marked read-only, and a save that breaks off. Held to two folders open for writing, it moves and renames made-up files and is tried on what a move must leave as it is. The app then puts made-up files in the PC's own recycle bin, as for a delete, and takes them out again; it looks at nothing else there. It makes such a folder in the person's OneDrive only when the person ticks that in the same window; otherwise it tells only whether OneDrive's folder is there. It opens no file, lists no folder and names nothing that stood there before — of the folders above its own it asks only the identity, as PCF-I4 needs — touches no network drive, needs no administrator, and changes no permission or setting. At the end, also after a failure or a stop, it deletes what it made and tells whether that is gone, from the recycle bin too.
- **Also**: a conversation asks for it with `CheckPcFolderHold`, which takes nothing from the agent and does not wait: the outcome, or the refusal, comes to the conversation as the app's notice. Only an app that says it can do the check lists the call. The report holds one line per attempt — kept out, opened, or not known — with the versions of Windows and the app, and no place of the PC. An attempt counts as kept out only when the system refused it and, for a read, the same attempt works without the hold. A PC whose system cannot hold a program is told as that, and nothing is made. Whether saving, moving and deleting work is told each apart, and apart from whether the system holds. No file is opened in a program of the person's. The check needs no feature turned on (PCF-C5) and turns none on.
- **See**: PCF-I7 · PCF-I10 · PCF-I11 · PCF-C5 · SHL-C11 · SHL-C14
- **Why**: whether the system holds a program differs with each PC's version and settings, and only a try on that PC tells it. Trying it on a person's own files would risk the very files the hold is for.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/CheckPcFolderHoldTool.java` · `quvi-desktop/hold/src/bin/try.rs` · `quvi-desktop/hold/src/main.rs` · `quvi-desktop/src/core/pcHoldCheck.ts` · `quvi-desktop/src/main/pcFiles/holdCheck.ts` · `quvi-desktop/src/main/relay/holdCheckCalls.ts`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### PCF-A1 · A path is judged on the PC only, though a remote command is judged twice
- **Applies to**: PCF-I4 beside RD-I2a
- **Rule**: the server keeps no copy of the rules on places.
- **Why**: a command's text is all there is to judge, on either side; where a path leads can only be seen on the PC.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PCF-A2 · Deleting is not asked, though other products ask
- **Applies to**: PCF-I9 row 4
- **Rule**: up to ten files a turn go to the recycle bin without a question.
- **Why**: they come back with one press, from the answer or from the recycle bin; what cannot come back is asked.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PCF-A3 · The sandbox can carry a read file out, and nothing asks
- **Applies to**: PCF-I14 row 1 and PCF-I15
- **Rule**: where a deployment's sandbox reaches the public internet, an agent misled by words in a file can send what it has read to any address with one command. No question stops it, and the confirmations of PCF-I14 do not cover it. What must not leave has to stay out of every grant, or the deployment turns the setting on.
- **Why**: the freedom of the sandbox was chosen over closing this way. It is written down so that nobody takes PCF-I14 for a wall.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PCF-A4 · A PC that cannot hold the helper still has the feature
- **Applies to**: PCF-I7 row 4
- **Rule**: the app's judgement alone is taken as enough there.
- **Why**: many PCs run a Windows that cannot. The helper runs only the app's fixed actions, never a command an agent wrote, so the judgement cannot be stepped around as a rule over commands can.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PCF-A5 · A sensitive file that nothing marks is read unasked
- **Applies to**: PCF-I6 row 7
- **Rule**: the look finds names, labels, marks and forms. A note on a pay talk or a disciplinary report that bears none of them is read like any other file in the granted place, and the window that grants a place says that the look can miss some.
- **Why**: no rule on the PC reads what a text means, and sending it to a model to ask would be the very thing the look is to prevent. The narrow grant is what protects; the look only helps. It is written down so that nobody takes it for a wall.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/pcLook.ts` · `quvi-desktop/static/pc-look.html`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **What of the PC is not a file** — its cameras, screen, mouse, keyboard and command line: `pc_use.md`. A command the person let run reaches files whatever is granted or blocked here (PCU-I7).
- **A server's files over ssh**: `remote_dirs.md`.
- **Files a person attaches to a conversation**: `sandbox.md`.
- **A PC or an app already taken over by someone else**: what then holds is the person's own account.
- **A compromised server**: it can ask for any file in a granted place in the name of its conversation; the grants, the blocked places, the look of PCF-I6, the kept versions and the records on the PC stand against it.
