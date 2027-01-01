# Conversation list — Business Intent

> ID prefix: CVL
> Related: `conversation_model.md` (CNM-I19 — a conversation is shown only to its participants · CNM-I20 — leaving) · `messages.md` (MSG-I9 — the read mark of a room · MSG-I19 — a room closed to agents) · `quring.md` (QRG-I5 — sessions and messages are all there is) · `quring_trigger.md` (PTG-I18 — what the system says about a trigger) · `app_shell.md` (SHL-I6 — the frame's width fork) · `console_chat.md` (CCH-I7 · CCH-I22b · CCH-I24 · CCH-I46 · CCH-I49 · CCH-I49a — the rules this domain carries over)

## 1. Purpose / Why

A person runs several conversations at once, each with its agent working on its own. Opening each one to find out whether it still works, waits on them, or has a new answer does not scale; the list has to say it. This domain owns what the list says about each Session for one person — its state, whether it holds an answer the person has not read, whether the person pinned it — where the read mark and the pin are kept, which Sessions hold something the person has to check, how the list reaches every open screen of the person whichever instance a change happened on, and how the screen draws and orders those rows. The rules are q-play's conversation list (`console_chat.md`), carried over to Session and Workflow.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| idle | No agent Workflow runs in the Session. |
| running | An agent Workflow runs in the Session and does not wait on this person. |
| background | Only background work a Workflow left behind runs in the Session; there is no Workflow to stop. |
| asking | The running Workflow waits on this person's answer to a question or this person's approval of a write confirmation. |
| unread | An agent answer this person can see completed after this person's read mark. |
| read | Not unread. |
| pinned | The person pinned the Session to the top of their list. |
| to check | The Session stands in the person's messages to check (CVL-I15), for one reason: waiting, words or trigger. |

### Actions

| Action | Meaning |
|---|---|
| mark read | Raise the person's read mark of one Session to a time. |
| pin | Keep the Session at the top of the person's list. |
| unpin | Return it to its place by activity. |
| signal | Tell the person's open lists that one Session's row may have changed, or that the read mark moved. |
| list | Give the person's Sessions, newest activity first, a page at a time. |
| draw | Show a row with its state, its unread mark and its section. |
| check | Stand in the person's messages to check, with its reason. |
| tell | Say on the person's open screens that something came: a toast, the tab's title, the browser's notification. |

### Other terms

- **Read mark**: per person × Session, the time up to which the person has read that Session.
- **Answer time**: per person × Session, when the newest agent answer that person can see completed — an answer of a Workflow the whole Session sees, or of one the person started.
- **Messages to check** (확인할 메시지): per person, the Sessions, with an agent or between people, that hold something for them — a wait on their answer or approval, or words they have not read.
- **System's words**: a line the system leaves in a Session about a Conversation Trigger (PTG-I18), with no Workflow behind it.
- **List stream**: the live connection an open screen keeps for its person's list.

## 3. Invariants

#### CVL-I1 · The read mark is the person's own and never goes backwards
- **Applies to**: mark read
- **Rule**: a person marks read only their own mark, and only of a Session they are a participant of; any other Session answers as one that is not there (CNM-I19). The mark never goes backwards: a time at or before the stored one changes nothing, and the answer is the stored mark, which may be later than the time asked. A time ahead of the server's now is read as the server's now; no time is the server's now. Where a DBMS stores times to the second and so has the Session's last words after now, now is the time of those words: what the person sees can always be read. A person's own message in a Session marks it read up to that moment. Words an agent or the app puts in for them (an outside agent's, the app's notice, the words that continue a stopped turn) do not, whether they start a turn or join one, with one exception: words or an answer the default chat sends to another Session in a turn the person's words opened mark that Session read as far as its answers have been told in the default chat, in the order they ended, and stop before the first one that has not; an answer whose news the default chat ended with nothing for the person (SBS-C10) has not been told. In a turn the app opened (news of handed-over work, a Conversation Trigger, going on after a restart) the default chat marks nothing.
- **Why**: however several devices' sends cross, what was read must not turn back into unread; a device with a fast clock saying it read "up to the future" would bury every later answer as read. The person who spoke was looking at that Session; one a trigger spoke for was not, and an answer still unread there must stay so. A person who has the default chat send more instructions has seen the result it told them, so the mark that calls them to it has done its work; an answer it has not told would be buried, so that one keeps its mark, and finishing the Session still finds it (SBS-I14) (decided 2026-12-28).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbWorkflowLog.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionMemberRepository.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I2 · A row is unread while an answer the person can see came after their mark
- **Applies to**: the unread state of a list row
- **Rule**: a row is unread when its answer time is after the person's read mark, or there is an answer time and no read mark. Only the agent's completed answers set the answer time: a person's words — their own or another participant's — never make a row unread, and an answer only the person who started that Workflow sees does not count for anyone else — until that person shares it with the Session after it completed: from the moment of sharing it counts as an answer for every other participant, since to them it is new. The person who shared it is not made unread by their own share. The mark's rule (CVL-I1) is unchanged: a mark at or after the share time reads it. A room people talk in is not a row of this list, and there a person's words do count (MSG-I9).
- **Why**: "something to see" means the agent said something; counting people's words would light every row in a Session of several people; words that name something to see stand in the messages to check instead (CVL-I15). An answer hidden from the person cannot be what they missed. A shared answer is new to those who could not see it before (decided 2026-12-16).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringWorkflowRepository.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SessionStore.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I3 · A row says what its agent is doing
- **Applies to**: the state of a list row
- **Evaluation**: first matching row, top to bottom

| # | Condition | Draw |
|---|---|---|
| 1 | the running Workflow waits on a question or a write confirmation for this person | asking |
| 2 | the running Workflow waits on a question or a write confirmation for another person | running |
| 3 | an agent Workflow runs | running |
| 4 | only background work runs | background |
| 5 | otherwise | idle |

- **See**: CVL-A1 (background) · CVL-A2 (when a Workflow stops counting as running)
- **Why**: working, waiting on the person and finished looked the same. That someone else is being asked says what they are asked about, so the others see only that the agent works.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I4 · The pin is the person's and is kept on the server
- **Applies to**: pin · unpin
- **Rule**: the pin is per person × Session, kept on the server, so it stands on every screen of that person. Pinning a pinned Session or unpinning an unpinned one changes nothing. Only a participant pins; any other Session answers as one that is not there. Leaving a Session takes the person's pin, and deleting a Session takes every pin of it, so a Session the person joins again does not come back pinned. Any Session can be pinned, without limit.
- **Why**: a person who opens many conversations a day loses the one they keep returning to under the newer ones; the list moves by activity, so only a place the person sets holds it still.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionMemberRepository.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I5 · The first page carries what is pinned or not idle
- **Applies to**: list
- **Rule**: the list is the person's Sessions by newest activity, a page at a time. The first page also carries, after its own rows, every Session of the person that is pinned or not idle, and the person's default chat while they have it on, though it falls outside the page, each once; the next page still follows newest activity. A Session the default chat finished (SBS-I14) is in no page and no search until it comes back.
- **Why**: the pinned rows stand first (CVL-I10) and what runs or waits must be seen at first sight, whatever page an old Session would fall on; the rail opens the default chat from the same list.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionRepository.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I6 · What sends a list signal
- **Applies to**: signal
- **Evaluation**: first matching row, top to bottom

| # | Condition | Signal |
|---|---|---|
| 1 | the person's read mark moved forward | read, with the stored mark, to that person |
| 2 | the person asked to mark read and the mark did not move | none |
| 3 | an agent Workflow starts or ends, however it ends — the clean-up of a Workflow whose instance died included | changed, to every person participant |
| 3a | a person shares an answer with the Session after it completed | changed, to every person participant |
| 4 | a question or a write confirmation starts or stops waiting | changed, to every person participant |
| 5 | the title changes, a participant joins or leaves, or a person's message or the system's words are kept | changed, to every person participant — the one who left too |
| 6 | the Session is deleted | changed, to every person participant |
| 7 | the person pins or unpins it and the pin changed | changed, to that person |
| 8 | otherwise | none |

- **See**: CVL-I7 (where a signal reaches)
- **Why**: every change the list and the messages to check draw (CVL-I2, CVL-I3, CVL-I4, CVL-I15) is one of these; a read mark that did not move changes nothing on any screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbWorkflowLog.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I7 · A list signal reaches every open list of the person, on every instance
- **Applies to**: signal
- **Rule**: a signal reaches the person's open lists on the instance where the change happened at once, and on any other instance within the deployment's stream poll interval, the same interval the conversation stream catches up on. A signal may come twice; none is missed. A list stream says nothing on connect — the screen reads the list — and keeps the connection alive with a ping every 15 seconds.
- **Why**: the read mark is on the server to be the same on every device, yet a screen that looks only on reopening leaves reading on the phone as a dot on the PC. Instances share only the database, and the instance that makes a change does not know which serves the person; a repeated signal costs one more read of the list, a missed one a wrong row.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SessionListFeed.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SessionListTail.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I8 · A row is a title and one line of state
- **Applies to**: draw — one row of the list
- **Evaluation**: first matching row, top to bottom

| # | Condition | Draw |
|---|---|---|
| 1 | it is asking | 확인 필요 |
| 2 | it is running or background | a turning spinner, what it does now, and how long it has run |
| 3 | its last Workflow completed | 완료 and when |
| 4 | its last Workflow failed | 실패 and when |
| 5 | its last Workflow was stopped | 중지함 and when |
| 6 | otherwise | when it last moved |

- **Also**: an unread row has a bold title and a dot right after it, unless it is the Session on this screen. A title too long for the row is cut before the dot. The row's buttons and the pin of a pinned row stand in the same place with the dot or without it, and the dot stays while the buttons show. While a row runs, what it does now is read again every few seconds. A card of handed-over work in the default chat (SBS-C5) says its state in the same words.
- **Why**: the list is where a person looks for what was done, not only for what waits, so the state is words rather than a mark to learn.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/WorkLine.tsx` · `quvi-web/frontend/src/shell/WorkPane.tsx`
- **Tests**: none
<!-- /generated -->

#### CVL-I10 · Pinned rows stand first, then the newest activity
- **Applies to**: draw — the order of the list
- **Rule**: pinned rows stand first and the rest after them, each by newest activity, a tie by id. The list has no sections and no heads. The person's default chat is not in it.
- **Why**: a row that changed section under the person's hand was lost from sight; what waits says so in its own row. The default chat is the top row of the rail (SHL-I6).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/shell/useSessions.ts`
- **Tests**: none
<!-- /generated -->

#### CVL-I11 · Two dots say there is something to see
- **Applies to**: draw — the dot of what is not on the screen
- **Rule**:
  - the default chat's row of the rail has a dot while the default chat is unread and is not the Session on this screen;
  - while the default chat is off, the button that opens the work pane has a dot while another Session is unread and is not the Session on this screen. While it is on the button has none, whoever opened the Session: the unread row in the open pane is the only mark (CVL-I8). That holds as well for an answer to what the person asked in a Session themselves, which is not reported to the default chat (SBS-C1);
  - neither has a number. While a card waits on the person in the default chat, its row in the rail says 확인 필요 as well, whatever was read; in a rail folded to a strip of icons the icon says it, with the same mark as a message to check (CVL-I17);
  - the fold button has no mark on a wide window, where a folded rail still draws every icon. On a phone, where the whole rail is put away, it carries the number the app's icon carries (CVL-I18), and with none the default chat's dot.
- **See**: SBS-C1 · CVL-I17
- **Why**: all that needs announcing outside the list is "there is something to see", and one piece of news makes one dot. The default chat looks after the other Sessions, and what needs the person is said there, so a dot that sends them to the work pane asks for what they handed over. A phone has no room for the icons, so the number is what is left of how much came.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/shell/Shell.tsx` · `quvi-web/frontend/src/shell/home.ts` · `quvi-web/frontend/src/shell/useSessions.ts`
- **Tests**: none
<!-- /generated -->

#### CVL-I12 · The screen follows signals without a reload
- **Applies to**: draw — an open list on a signal
- **Rule**: on a read signal the screen sets that row's read mark to the signal's, never lower, and redraws its dot without reading the list; on a changed signal it reads the list again. When the list stream drops it reconnects and reads the list again.
- **Why**: what was read on another device clears here at once; what was missed while disconnected is in the list.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CVL-I13 · A Session work opened in a person's name with no person behind it is in no list
- **Applies to**: a Session that background work opened in a person's name
- **Rule**: it is marked with the work that opened it before its first Workflow starts. It is in no list, page, search or first page of that person or anyone, sends no list signal, is never among the messages to check, and its Workflows are no person's turns: no Conversation Trigger fires on them and no skill reads them (PTG-I5, PTG-C3). It stays the person's: the work that opened it reads its Workflow as that person. A Conversation Trigger's conversation is not such a Session: it is listed like any other (PTG-I2).
- **See**: CVL-I5 · CVL-I6 · PTG-I2
- **Why**: the person did not open it and is not waiting on it; a row they never asked for, a message to check for an answer they never sought, or that answer read back as a question they asked would each tell them something untrue.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbWorkflowLog.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionRepository.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringWorkflowRepository.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I14 · The list is a pane beside the conversation
- **Applies to**: draw — where the list stands
- **Rule**: the list stands in the work pane (SHL-A1), on the screens of a conversation only. It holds every AI session the person takes part in, but for finished ones (SBS-I14): those they opened, those the default chat opened, and those with several people. Its head has the search, a new conversation and the close button; its rows pin, unpin and delete. Until the person opens or closes it, it is closed while the default chat is on and open while it is off; what they choose is kept in this browser. While it is closed the head of the conversation has the button that opens it, but for a Session whose head leads back to the default chat: that head has the way back and the title, and the pane is opened from the default chat. On a phone it starts closed and nothing is kept.
- **Also**: the search is the server's, over the title and the task of every Session in the list, from two characters. While it stands, a row shows where it matched: the word is marked in the title, and a title whose match would be cut off starts just before it. When only the task matched, one more line between the title and the state shows that part of the task. The whole title and task are in the tooltips.
- **See**: SHL-I6 · SBS-I1
- **Why**: a person with a default chat seldom needs the list and one without it starts from there. With hundreds of sessions the list must be searched, not scrolled. A Session opened from the list is one step away from the default chat, which has the button; without a default chat there is no such step, so the button stays.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/shell/WorkPane.tsx` · `quvi-web/frontend/src/shell/workPane.ts`
- **Tests**: none
<!-- /generated -->

#### CVL-I15 · What a person has to check
- **Applies to**: every Session the person takes part in, their default chat and the rooms people talk in (`messages.md`) included
- **Evaluation**: first matching row, top to bottom

| # | Condition | Check |
|---|---|---|
| 1 | the Session is one of CVL-I13 | no |
| 2 | its running Workflow waits on this person's answer to a question or approval of a write, and the card does not stand in their default chat (SBS-C7); or it is the default chat and a card of SBS-C7 stands in it, a question no turn waits on included | waiting — until the card leaves, whatever the person has read |
| 3 | after the person's read mark, in a room the one of MSG-I9, another person spoke in it or shared an answer | words — until the person reads up to it |
| 4 | the person's default chat is off, and after their read mark a Workflow that their Conversation Trigger started completed with an answer, or the system spoke about their trigger (PTG-I18) | trigger — until the person reads up to it |
| 5 | otherwise | no |

- **Also**: a row of a room knows whether the words not yet read tag the person (MSG-I24); reading them ends it. When rows 3 and 4 both hold, the later one is the reason. A Session whose card stands in the default chat may still have a row by row 3. While the default chat is on, what an agent or the system has to tell the person is told there (SBS-C8, PTG-I18), and only people's words are checked elsewhere. Work the person or their default chat asked for that ended is row 5: its result is in the default chat, in the work pane or in the room it was asked in. It is worked out each time from the Sessions themselves; nothing is stored for it, and there is nothing to dismiss, snooze or choose.
- **See**: QRG-I5 · SBS-C1 · SBS-C7 · MSG-I9
- **Why**: a person comes back for two things: what cannot go on without them, and what someone said to them. News of agents in two places left people unsure which to look at. A wait that left the list on being looked at would be forgotten; words that stayed after being read would bury the waits. A copy kept beside the Session would need a read state of its own that can disagree.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringEventRepository.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionRepository.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringWorkflowRepository.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I16 · Messages to check are one row per Session, the same on every instance
- **Applies to**: check
- **Rule**: a Session has one row, at the time of the newest thing in it that is to be checked, newest first, a tie by id. The rows are the person's alone and are given whole. Every instance gives the same rows, and whatever adds, changes or takes out a row sends a list signal (CVL-I6).
- **See**: CVL-I7
- **Why**: a Session with three new messages is one place to go. A row read or answered on one device leaves the others by the signal that already tells the list.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SessionListFeed.java`
- **Tests**: none
<!-- /generated -->

#### CVL-I17 · Where messages to check stand, and how a row leaves
- **Applies to**: draw — the messages to check
- **Rule**:
  - they stand in the rail under 새 앱 만들기, under a line and the small head 확인할 메시지. A row is a mark, the Session's name, a room's as MSG-C1 names it, and 확인 필요 while it is waiting, else 나를 태그함 while unread words there tag the person. The mark is the product's, for a room its people's: the other person's initial in a 1:1, two overlapped circles in one of several. With no row it says 확인할 메시지가 없어요;
  - what waits in the default chat takes no row: the default chat's own place says it (CVL-I11);
  - pressing a row opens its Session. That row keeps its place and is lit while the person looks at the Session, though it has just been read or answered, and goes when they move elsewhere. 확인 필요 goes as soon as the wait ends;
  - a Session the person is looking at gains no row. If it is still to be checked when they leave it, its row appears then, with nothing told;
  - looking is the Session being open in a tab that is visible. While the person looks, what comes is read as it comes (CVL-I2);
  - a room's row has the number of others' words the person has not read, the list of rooms' own number (MSG-C1), from two on and up to 99+; the row alone says one. It has none while the person looks at the room. A row of an AI conversation has no number, and no row has an unread dot or a bold title;
  - a rail folded to a strip of icons keeps each row as its mark alone, the number at its upper right and an exclamation mark at its lower right for 확인 필요. Hovering it, and a screen reader, say the name, 확인 필요 and the number. With no row the strip shows nothing of this part, its line included;
  - in the strip the marks stay in view above the foot however many places stand over them, and scroll among themselves when they are many.
- **See**: SHL-I6 · CVL-I11
- **Why**: a row that vanished under the hand that pressed it left the person unsure what they had opened. Everything in this part is there to be checked, so a mark that says so again on a row adds nothing; the wait is different, since reading does not end it, and so is how much one person said. A folded rail that kept only one dot said neither who nor how many. The marks of AI conversations stay the product's in the strip too: an initial on a square is already an app's, a few rows above.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/useSessionList.ts` · `quvi-web/frontend/src/shell/Shell.tsx` · `quvi-web/frontend/src/shell/useToCheck.ts`
- **Tests**: none
<!-- /generated -->

#### CVL-I18 · What is told when something comes
- **Applies to**: tell — on every open screen of the person
- **Evaluation**: first matching row, top to bottom

| # | Condition | Tell |
|---|---|---|
| 1 | it stood there when the screen first read it | nothing |
| 2 | a row came, or a row became waiting or began to tag the person, or one more card began to wait in the default chat (CVL-I15), and neither that Session nor the one the card comes from is open on this screen | a toast with the Session's name that opens it (SHL-C18) and says so when the person was tagged, and row 3 |
| 3 | as row 2, for a Session open on this screen | the tab's title and the browser's notification, while the person is away from the tab |
| 4 | an agent called the person (SBS-C8) and asked to ring, or the system spoke about their trigger in the default chat (PTG-I18) | as SBS-C9 says, on one screen: a toast where the person is in another conversation, or the tab's title and the browser's notification while they are away from the tab |
| 5 | an answer to the person's own turn completed, and it does not come to the default chat instead (SBS-C1). The answer of a turn a trigger opened is row 6 while the default chat is on: its agent calls when there is something to tell (SBS-C8) | the tab's title and the browser's notification, while the person is away from the tab |
| 6 | otherwise | nothing |

- **Also**: in the person's quiet hours (SBS-C12) rows 2 to 5 tell nothing, except of what a person said in a room. The app's icon carries the number of messages to check, and one more while the default chat waits. The browser's notification is on only where the person turned it on, and says that something came and how many, or that something waits, never a title or words. In the desktop app it is the app's own, and it comes while the window is hidden. The person's phones are told of the same things, whether a screen is open or not (MOB-C7).
- **See**: SBS-C9 · SBS-C12 · MOB-C7
- **Why**: a person in another window waits for two things: to be needed, and for the answer they asked for. The answer makes no toast, because a mark already says it: the default chat's dot for what comes there, and for the rest the unread row in the work pane, with the dot on its button only while the default chat is off (CVL-I11). The computer's own notification list is seen longer and by more people than the screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/personal/appBadge.ts` · `quvi-web/frontend/src/personal/desktopNotify.ts` · `quvi-web/frontend/src/personal/tabTitle.ts` · `quvi-web/frontend/src/shell/useSessions.ts` · `quvi-web/frontend/src/shell/useToCheck.ts`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### CVL-C1 · The list and one Session carry the person's row
- **Applies to**: list · reading one Session
- **Rule**: each row carries, beside its id, title, state and activity time: whether it is unread, the answer time (absent when none), the person's read mark (absent when never read) and whether the person pinned it (absent when not). The first page carries the rows of CVL-I5. Times are epoch milliseconds. Reading one Session carries the same.
- **Why**: the screen draws every row and section from the list alone (CVL-I8, CVL-I10).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/SessionApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java`
- **Tests**: none
<!-- /generated -->

#### CVL-C2 · Mark read answers the stored mark
- **Applies to**: mark read
- **Rule**: input: the Session and optionally a time. Output: the stored read mark after it (CVL-I1). A Session the person is not a participant of answers as one that is not there, the same answer a Session that does not exist gets.
- **Why**: the stored value, not the asked one, is what every screen converges on.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/SessionApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java`
- **Tests**: none
<!-- /generated -->

#### CVL-C3 · Pin and unpin answer the pin now
- **Applies to**: pin · unpin
- **Rule**: input: the Session. Output: whether the person has it pinned now (CVL-I4). A Session the person is not a participant of answers as one that is not there.
- **Why**: the same request twice gives the same answer, so a screen can retry it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/SessionApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java`
- **Tests**: none
<!-- /generated -->

#### CVL-C4 · The list stream
- **Applies to**: the list stream
- **Rule**: one per open screen, for the signed-in person. Each event names its Session and is either changed or read with the stored mark (CVL-I6, CVL-I7). It carries no title, no words, no state — the screen reads those from the list, under the person's own rights.
- **Why**: the list read is the one place that applies who may see what; a signal that carried content would be a second.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/Events.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java`
- **Tests**: none
<!-- /generated -->

#### CVL-C5 · The messages to check
- **Applies to**: reading the messages to check
- **Rule**: for the signed-in person, whole and in order (CVL-I16): each row carries the Session's id and title, its reason — waiting, words or trigger — and the time it stands at, and says so when it is the default chat, with the Session whose card began to wait there last. The rows are not all drawn (CVL-I17). A room's row carries its kind and its name as this person sees it, the other person's id in a 1:1, and how many of others' words the person has not read (MSG-C1). It carries no words. The list stream has no event of its own for it: the screen reads it again on every changed or read event (CVL-C4). An agent of the default chat reads the same rows for its person with `ReadSessions`, except the rooms closed to agents, which it is not told of (MSG-I19), and with a wait that stands in the default chat (SBS-C7) given at the Session it comes from.
- **Why**: one signal for the list and the messages to check keeps the two from telling different stories. The words are read in the Session, under the person's own rights.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/SessionApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/ReadSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### CVL-A1 · background is only shown, and holds nothing back
- **Applies to**: the background state
- **Rule**: a Session is in background while a command a wait is for runs in its sandbox (SWT-I8), or while the orchestrator says that work of its own goes on after its Workflow. To everything else — a new message, a trigger, the news of a wait or of a sub-session — such a Session is idle. An orchestrator's own work is known only to the instance that holds its session, so another instance shows idle; a command a wait is for is known to every one. The person whose turns left the work opens it from the conversation, task by task, and stops one or all of it after a confirm.
- **See**: SWT-I8 · CVL-I3 · CCH-I51 · SBS-I13
- **Why**: the person should see that something is still going on, and the Session can take their next request all the same. Asking every sandbox for its processes at each reading of the list would cost more than the state is worth.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/claude/ClaudeSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### CVL-A2 · Running has no heartbeat of its own
- **Applies to**: the running state
- **Rule**: a row is running while its agent Workflow is recorded as running. A Workflow whose instance stopped beating is recorded as cut off by the instance clean-up, and that ends its running (CVL-I6 row 3); the list keeps no beat of its own.
- **Why**: the Workflow's owning instance already beats and its clean-up already closes what a dead instance left; a second beat per Session would say the same thing twice and could disagree.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringWorkflowRepository.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/WorkflowSweeper.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- When a trigger speaks through the system, and what it says — `quring_trigger.md` (PTG-I18).
- How a room people talk in is read, marked and drawn — `messages.md`. Here it has only its row in the messages to check.
- Who is a participant, and leaving — `conversation_model.md` (CNM-I19, CNM-I20).
- Groups of conversations, repository labels and filters, and q-play's 이전 대화 — quring has none.

## Appendix

### Differs from q-play

| q-play | Here | Why |
|---|---|---|
| Threads, groups, repositories, 이전 대화 | Sessions only; no groups, repository labels or 이전 대화 | quring's conversation is a Session with no thread or repository model |
| background held by a session's background work | also held by a command a wait is for (CVL-A1) | orchestrators without background work of their own leave commands running through a wait |
| running and background beaten every 30 s per person × thread, stale after 90 s | running is the Workflow's recorded state (CVL-A2) | the owning instance's beat and its clean-up already end a dead Workflow |
| asking from questions, confirmation cards, verdict cards and the desktop app's approvals | asking from a question or a write confirmation waiting on this person | the Session's state counts what a Workflow waits on the person for; verdict cards and the desktop app's approvals do not exist here. |
| read mark per person × place (a thread or 이전 대화) | per person × Session | one place per Session |
| the list read again on a signal from the console stream, plus a 20 s poll | a list stream of its own, read again on a changed signal | quring has no console stream; the list stream is the person's |

### Open questions

None.
