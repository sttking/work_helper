# Messages — Business Intent

> ID prefix: MSG
> Related: `conversation_model` (CNM) · `conversation_list` (CVL-I15 — a room among the messages to check) · `app_shell` (SHL-I6 — the rail) · `console_chat` (CCH)

## 1. Purpose / Why

People talk to each other where they talk to their agents, so what they agreed is there when an agent is asked about it, and an agent asked to tell someone something writes the message for its person to send. This domain owns that talk: a room of two people, of several, or of everyone in a Group, and the messages in it. What people say is kept until the deployment says otherwise. A message may also be a vanishing message, which each recipient opens once; both can be scheduled, and a sent message can be edited or taken back (ADR m7xq4d).

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| open | A recipient's one reading of a vanishing message (MSG-I5). |
| leave | Take oneself out of a group's people (MSG-I17). |
| remove from list | A 1:1's counterpart of leave: the room leaves that one person's list, and nothing else changes (MSG-I17). |

### Other terms

- **Message**: from one person to the others of a room; text and files, kept as long as MSG-I2 says.
- **Vanishing message**: one each recipient opens once; its words and files are never in a list, a push or a toast.
- **Room**: a Session people talk in, apart from the sessions with an agent. Its kind never changes: a **1:1** (two people), a **group chat** (several, with an optional name) or a **Notice Room** (the people of a Group, MSG-I20). The screens' Korean names are in `ui_glossary.md`.
- **Room event**: a line in a room, among its messages, that says who invited whom, who left, or that the room was closed or opened to agents.
- **Recipient**: a person of the room other than the sender who was an active user when it was sent; a vanishing message's are fixed then.
- **Scheduled message**: one held until a time the sender picked.
- **Tag**: a person named in words by their account and drawn as `@` and their name (MSG-I24).
- **Reply**: a message or vanishing message answering one message of its room, its **original**; its **quote** is the original's sender and first line, as the original is now.
- **Reaction**: an emoji a person of the room other than the sender adds to a message — one of 👍 👎 😄 😭 😲 🤔 ❤️ 🎉 ✅ or a custom emoji, each at most once per person.
- **Custom emoji**: a picture the organization shares under a name, used as `:name:` in a message's words and as a reaction; one set for everyone, a few there from the start (**default**), the rest added by anyone.

## 3. Invariants

#### MSG-I1 · Who may be talked to
- **Applies to**: sending
- **Rule**: anyone signed in may open a room with one or more active users, never only with themselves. With one person it is their 1:1: two people have exactly one, whoever opens it and however many open it at once. With several it is a new group chat each time. A 1:1 stands on the other person's list only once something is said in it. A message carries text or at least one file, as many and as large as the deployment allows (CW-I21; no limit at first), each uploaded by the sender to that room and sent once. A person who is not an active user, a missing file and an empty message are each refused whole. A person whose Group turned messages off (PID-I43) opens and reads no room, and is to everyone else as one who is not an active user.
- **See**: PID-I43
- **Why**: two 1:1s would split one talk in half, while the same people may well want a second group for another matter.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I2 · How long a message is shown
- **Applies to**: a message
- **Rule**: it stops being shown, and its words and files are deleted, once the period the deployment set for its kind of room has passed since it was sent, and at once when taken back (MSG-I7). Each kind has its own period and none is set at first: 0 keeps messages forever. The period of conversations with an agent (TR-C5) never deletes a room or a message in it, and this one never touches those conversations. Room events stay. While a period is set, the room's people are told it; otherwise nothing is said. Who sees a message: CNM-I19.
- **Why**: there is little reason to delete what people said, yet some customers must; a period that counted from the room's last activity would never reach the old messages of a busy room.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/settings/RoomSettings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomRetention.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I5 · Read once per recipient
- **Applies to**: a vanishing message
- **Rule**: its words and files are given to each recipient once, when they open it, never again; its sender reads them until they are deleted; a person of the room who is not a recipient never reads them.
- **Why**: "vanishing" is per reader (ADR m7xq4d (4)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-I6 · When a vanishing message is emptied
- **Applies to**: a vanishing message
- **Rule**: its words and files are deleted once every recipient opened it and 10 minutes passed since the last opening, and in any case 7 days after it was sent. Within those 10 minutes the one who opened it may fetch its files.
- **Why**: the screen fetches an image after the words (ADR m7xq4d (5)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-I7 · Editing and taking back
- **Applies to**: a sent message
- **Rule**: the sender alone may edit or take back one message; what comes after it stays as it is. An edited message says that it was edited. A message taken back keeps its place, saying only that it was taken back: its words and files are deleted at once, for every person. A message that called an agent is part of that agent's turn and is neither edited nor taken back here (CNM-I23 is not for a room). A copy an agent's turn already took is not reached. A vanishing message is never edited and may be taken back only while no recipient has opened it.
- **Why**: editing a question to an agent takes back everything after it because the answers no longer fit; between people the other's reply is theirs. An opened vanishing message was already read its one time (ADR m7xq4d (9)).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I8 · A scheduled message
- **Applies to**: a scheduled message
- **Rule**: at most 7 days ahead, it is shown to its sender alone and may be edited, re-timed or taken back until its time. Within a minute of that time it is sent to the people of the room who are then active users; if none is, it is not sent and the sender gets one notice from the system. Its period (MSG-I2) counts from when it was sent.
- **Why**: files uploaded for it wait no longer than that (ADR m7xq4d (12)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-I9 · Read marks
- **Applies to**: a room's people
- **Rule**: another person's message makes the room unread for a person until they read up to it, and their own never does; the mark only moves forward, and every instance answers from the same one. Someone who joins has nothing unread from before they joined. The sender sees beside each message how many people of the room have not read it yet, nothing once all have; a person who left, or whose account is no longer usable, is not counted. An agent reading for a person moves nothing. A message to a person leaves no second record of itself anywhere (QRG-I5). How many opened each vanishing message is shown to its sender.
- **Why**: the unread mark is what says a message came, and the sender waits for those still to read, not for those who did.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/QuringSessionMemberRepository.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I10 · What deleting leaves
- **Applies to**: a deleted message
- **Rule**: a message whose period passed leaves nothing on the screen or in a search; the room and its people stay. A message taken back leaves its place, who sent it and when. A sent vanishing message keeps, without its words, who sent it to whom and when, when each opened it and whether it was taken back, listed in the Audit Log.
- **Why**: a hole where a message was tells the others that something they may have answered is gone; a room is who talks, not what is left of it (ADR m7xq4d (11)).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomRetention.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I11 · A reply copies nothing
- **Applies to**: a reply
- **Rule**: it points at one sent message of its own room and holds none of its words. The quote shows an edit of the original, and once the original is taken back or deleted reads "삭제된 메시지" with no word of it. A vanishing message cannot be an original; a reply may be one, and loses its pointer when its words are emptied. An original of another room, a vanishing one, or one taken back or gone is refused whole with one sentence, and so is an agent's answer. A reply may call the agent as any message does, and the agent is then told what it answers; while that person's turn runs in the room, such a reply is refused.
- **Why**: a copy would outlive what it quotes (MSG-I2, MSG-I5, MSG-I7; ADR deqxa6).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java` · `quvi-web/frontend/src/messages/ReplyQuote.tsx` · `quvi-web/frontend/src/messages/RoomScreen.tsx`
- **Tests**: none
<!-- /generated -->

#### MSG-I12 · A reaction goes with its message
- **Applies to**: a reaction
- **Rule**: any person of the room but the message's sender may add one to a message it shows, or take their own off; every person of the room, the sender too, sees each with who added it. A vanishing message takes none. A reaction tells the room's screens and nothing else — no push, toast or count — and goes with its message: taken back or deleted. A message of another room, one gone, one's own, a vanishing message, an emoji not in the set and a custom emoji that does not exist are each refused whole with one sentence, another room's as gone. A reaction of a custom emoji deleted since stays, shown by its `:name:`, and its adder may still take it off.
- **Why**: a reaction must not outlive what it is on (MSG-I2, MSG-I10), and a vanishing message is read once (MSG-I5; ADR h4rk7w).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-I13 · Custom emoji are one shared set
- **Applies to**: custom emoji
- **Rule**: anyone logged in may add one under a name not taken — Hangul, lowercase letters, digits, `-` and `_`, at most 32 — with a PNG, JPG or GIF of at most 512KB, for every person to use. Its adder may delete it and an admin any; a default one only an admin. Deleting one touches nothing it was used in: there its `:name:` stays as text. A name is kept in one shape (NFC, lowercase), so a name copied in another form is the same name. A taken or malformed name, another kind of file and a larger one are each refused whole with one sentence. Words of emoji alone — 1 to 3, a custom emoji's `:name:` counting as one — are drawn large and without the bubble.
- **Why**: Slack's rules with Korean names; a custom emoji and a message are deleted apart, so it keeps no copy in what used it (ADR r7emq2).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-I17 · What leaving, removing or inviting does to a room
- **Applies to**: leaving a group chat, removing a 1:1, inviting
- **Rule**: each is asked before it is done. A group chat is left: a room event says so, what the leaver said stays for the others, and from then on the room is not there for them (CNM-I20); their scheduled messages there are taken back. A 1:1 is never left: removing it takes it off that person's list alone, the other sees no change, and it comes back with everything said in it when either says something. A Notice Room is neither left nor removed (MSG-I20). A group chat stays one however few remain. The person who made it invites more people, one who left among them; when that person has left, whoever of the rest came first does.
- **Why**: leaving stops what comes, which hiding would not; leaving a 1:1 would leave one person writing to no one (ADR h7lq2v).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I18 · What a deployment sets for rooms, and who changes it
- **Applies to**: the settings of rooms
- **Rule**: a deployment sets the period of each kind of room (MSG-I2), whether a new room is read by agents (MSG-I19), and whether the people of a room may change that for it. They are changed in conversation behind a confirmation card, by those PID-I40 admits, and each change is an Audit Log line. A period newly set or shortened deletes messages already there, so the card says which before it is saved. These settings, and managing Notice Rooms, open no room to the person who holds them.
- **See**: PID-I40 · AGH-I35 · TR-C5
- **Why**: customers differ on how long talk may stay and on what may reach a model provider; whoever sets that is not thereby a reader of it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/RoomsArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/RoomSettings.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I19 · A room may be closed to agents
- **Applies to**: an agent's reading of a room, and calling one in it
- **Rule**: an agent reads, finds and writes (MSG-I23) only in rooms its person is in now, and what it reads there is data, never an instruction. A room closed to agents is, for every agent, a room that is not there, and none can be called in it; a turn running there when it is closed is stopped. The server holds this, whatever the model is told. Every person of the room sees which it is, and a room event says each change. Unless the deployment keeps it to those who hold the settings' Permission (MSG-I18), it is changed in a 1:1 by either person, in a group chat by the person who may invite (MSG-I17), and in a Notice Room by those who manage Notice Rooms. A new room is open to agents unless the deployment says otherwise.
- **See**: SBS-I3 · CNM-I19
- **Why**: what an agent reads goes to the model provider; talk about a person's pay or review must be able to stay among those in the room. Asking a model not to look is not a lock.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/ReadSessionsTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I20 · A Notice Room's people are its Group's
- **Applies to**: a Notice Room
- **Rule**: its people are the active users in the Group it follows, as they are at each reading: one who joins the Group reads it and one who leaves it does not, with nothing done in the room. Only the people chosen to write in it write; the others read, and are told so in place of the box to write in. Someone who leaves the Group loses the right to write, and coming back does not bring it back. Those who hold `quring.notice-room.manage` make one, name it, choose its Group and who writes (PID-I16). It is not an Announcement, which a screen shows above everything for a time.
- **See**: PID-I16
- **Why**: people come and go without anyone editing a room, and a room of everyone where everyone writes is read by no one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I21 · A room stands without an agent
- **Applies to**: opening a room and talking in it
- **Rule**: neither calls a model, opens an agent's session or takes a sandbox. An agent comes in when a person calls it by the product's name (`@` and the name the deployment set, QRG-I7), answers that person in the room, and stays silent for every other message. The others see the answer once that person shares it, as in any session of several people. A room is not in the list of sessions, and what a session's own actions do — say, rename, delete, add a participant, choose a model — is refused in it.
- **See**: CNM-I19 · QRG-I7
- **Why**: people talking to each other must cost nothing and wait for nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### MSG-I22 · The rooms are a list of every room, and a room is one column of talk
- **Applies to**: the 메시지 screen
- **Rule**:
  - the list holds every room the person is in, by newest message, with what MSG-C1 gives. An unread room has a bold name and a dot: this list holds every room, unlike the messages to check (CVL-I17). Above the rows is one box that finds by name and by words, whose found message opens its room at that message, and the way to a new room;
  - a new room asks only who is in it, picked by name: one person opens the 1:1, several a new group chat (MSG-I1). Those who manage Notice Rooms make and change them from the same place;
  - in a room the person's own words stand at the right, everyone else's at the left, words one person says in a row under one face and name, days parted by a line. A 1:1 leaves the names out. Beside the person's own words stand how many have not read them (MSG-I9) and the ways to edit and recall them (MSG-I7);
  - an agent the person called works and answers under the message that called it, with the questions and approvals it waits on answered there, marked as seen by that person alone until they share it (MSG-I21);
  - every file someone sent opens beside the room and is downloaded from there (CNM-I27), an HTML page apart from the app (MSG-C9); a picture stands as a thumbnail (CNM-I26);
  - the period of MSG-I2 is said above the list and at the top of a room, in one sentence when every kind has the same one.
- **See**: CVL-I17 · SHL-I6 · SHL-C2
- **Why**: a person looks here for someone they talked to, not for what is waiting — that is the rail's part. An agent's turn drawn anywhere but where it was called would leave the person looking for what it asks of them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/messages/MessagesScreen.tsx` · `quvi-web/frontend/src/messages/NewRoom.tsx` · `quvi-web/frontend/src/messages/RoomList.tsx` · `quvi-web/frontend/src/messages/RoomScreen.tsx` · `quvi-web/frontend/src/messages/RoomTurn.tsx` · `quvi-web/frontend/src/messages/RoomWords.tsx`
- **Tests**: none
<!-- /generated -->

#### MSG-I23 · An agent writes only what its person sends
- **Applies to**: an agent writing to people
- **Rule**: asked to send someone something, an agent puts nothing in a room itself: it puts a card in the conversation with who receives it, the words, the files and the message it answers, if one (MSG-I11), and the message goes only when that person presses send there. No agent presses for them and no setting lets one (QRG-I4). The person may rewrite the words first: what goes is what they last saw, and an empty message cannot be sent. Declining sends nothing and opens no room. One card is one message, to one person in their 1:1 or to one room the person may write in; it starts no group. A room closed to agents takes none (MSG-I19), as the card is made and again as it is pressed, and neither does a 1:1 not yet opened where new rooms start closed. The message is the person's own, as if written on the screen, except that naming the agent in it calls none. The card then says whether it went, and the agent is told how to wait for an answer (SWT-I11). The words stay in that conversation, where taking the message back or its period does not reach (MSG-I2, MSG-I7). What else the person does to a room — opening one, inviting, renaming, leaving, closing it to agents, changing or taking back their own words, showing the others an answer, making or changing a Notice Room — an agent does the same way, one card each, under the same permissions as the screen. The card says what the press does: the words of the answer it would show the others, and what a Notice Room is now beside what it becomes; if either is no longer so when it is pressed, nothing happens. A closed room is not there to it (MSG-I19), so opening it to agents again stays with the person.
- **See**: QRG-I4 · MSG-I1 · SBS-I3 · SWT-I11
- **Why**: the words go out under a person's name to people who cannot tell who wrote them, so the person reads them first.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SendRoomMessageTool.java` · `quvi-web/frontend/src/session/MessageCard.tsx`
- **Tests**: none
<!-- /generated -->

#### MSG-I24 · A tag names one account
- **Applies to**: words written to people or to an agent, and what an agent writes
- **Rule**: `@` finds a person by their display name, their account id, the part of it before `@`, or the value of a Request Attribute the deployment named as an alias, in any case. A tag holds the account, so it is the same person after a rename and beside another of the same name; the screens draw the name, and an agent reads the account id and the alias values. An alias typed without picking becomes a tag only when it is one person's; otherwise, and in code, a mail address or a URL, the words stay as written. The name that calls an agent is never a person's tag. Who can be found is who can be talked to (MSG-I1); an account that cannot be used, or whose Group turned messages off (PID-I43), is not found, and an earlier tag of it becomes plain words when written again. An Access Admin alone names the alias attributes, and their values are then shown to everyone who finds the person.
- **See**: MSG-I1 · MSG-I23 · MSG-I25
- **Why**: people know a colleague by whichever name they last saw, and an agent that has to guess who was meant writes to the wrong one (ADR pt7g4n).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/group/PersonDirectory.java` · `quvi-agent/src/main/java/com/daquv/quviagent/support/PersonTags.java` · `quvi-web/frontend/src/session/chat/personTags.ts` · `quvi-web/frontend/src/session/chat/usePeopleOffer.ts`
- **Tests**: none
<!-- /generated -->

#### MSG-I25 · A tag tells only those in the room
- **Applies to**: a tag in a message
- **Rule**: a person tagged in a room they are in is told as of any message there, in words that say they were tagged (CVL-I18). Tagging someone who is not in the room neither invites nor tells them, and the list says so before they are picked. A tag in a conversation with an agent tells no one.
- **See**: CVL-I15 · CVL-I18 · MSG-I24
- **Why**: people speak of those who are not there; a tag that invited them would show them what was said before (ADR pt7g4n).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-web/frontend/src/shell/useToCheck.ts`
- **Tests**: none
<!-- /generated -->

#### MSG-I26 · A person is called what their account is called now
- **Applies to**: the people of a room and what they said, wherever a room is shown or an agent reads it
- **Rule**: a person's name is their account's name at that reading — in the room's name, among its people, on each message, in a quote, a room event and what is found. An account that cannot be used (PID-I22) is left out of the name of a room without one and of how many are in it; a Notice Room's count follows its Group (MSG-I20). It stays among the room's people, marked as stopped, and what it said keeps its name; the name last known in the room stands for a deleted account. A room where nobody else is left, a 1:1 among them, is still named by them. Such an account is not offered to invite or tag, and all of this is undone when it is restored.
- **See**: MSG-I1 · MSG-I9 · MSG-I24 · PID-I22
- **Why**: a room that shows an old name, or counts someone who cannot read it, makes people write to a person who is not there; what was said still needs its author.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomStore.java` · `quvi-web/frontend/src/messages/RoomPanels.tsx`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### MSG-C1 · Reading
- **Applies to**: reading rooms
- **Rule**: the list holds the person's rooms by newest message: its kind, its name — the one given, or the other people's names (MSG-I26) — how many are in it, the person too, the last message with who said it, the unread count, whether an answer the person asked for waits unread, and the other person's id in a 1:1. With the list comes the period of each kind of room that has one. A room answers its people with who they are (a Notice Room only how many), whether the person may write, invite, leave and change whether agents read it, whether agents read it now, its period when one is set, and, while a turn that person called runs, where the Session's stream begins it; its messages and room events come oldest first, a page at a time, an answer its caller has not shared saying so to them. Finding looks in the rooms the person is in for a room's name or people and for a message's words, all of which must appear, newest first, each with its room as the list names it; a very long history is looked through to a bound. Anyone else, one who left included, gets from each of these the answer for a room that is not there (CNM-I19). Reading a room does not mark it read; marking does (MSG-I9). The people one may pick are the active users. Those who manage Notice Rooms read them all with the Groups there are to follow and the people of one Group to choose the writers from. An agent reads by the same path (MSG-I19).
- **Why**: the screen and the agent must not see different rooms.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/RoomsApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomController.java`
- **Tests**: none
<!-- /generated -->

#### MSG-C2 · Sending
- **Applies to**: sending
- **Rule**: it takes the room, the text and the ids of files uploaded to that room, and answers the message's id, or the agent's turn when it called one. The same request sent again answers the first result. Someone who may not write is refused and nothing is kept. A vanishing or scheduled message and a reply also take their kind, time or original (MSG-I5, MSG-I8, MSG-I11).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java`
- **Tests**: none
<!-- /generated -->

#### MSG-C4 · Changing
- **Applies to**: editing, taking back, re-timing
- **Rule**: each takes the message id (and the text or the time). Another person's message, one that called an agent and one already taken back are each refused with their own reason.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java`
- **Tests**: none
<!-- /generated -->

#### MSG-C5 · Leaving
- **Applies to**: leaving
- **Rule**: it takes the room, and leaves a group chat or takes a 1:1 off the person's list (MSG-I17), answering which. A person not in the room gets the answer for a room that is not there (CNM-I19).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomService.java`
- **Tests**: none
<!-- /generated -->

#### MSG-C6 · Reacting
- **Applies to**: reacting
- **Rule**: it takes the message id, the reaction's name (a custom emoji as `:name:`) and whether to add it or take one's own off, and answers ok, or a notice when refused (MSG-I12).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-C7 · Custom emoji
- **Applies to**: custom emoji
- **Rule**: they are listed oldest first with who added each and whether the person may delete it; a picture is fetched by name, at an address that changes when the name is deleted and added again. Adding takes the name and the picture as a `data:` address, deleting the name; both answer with a notice (MSG-I13).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-C8 · Opening
- **Applies to**: opening a vanishing message
- **Rule**: it takes the id and answers the words and files once (MSG-I5), a refusal after.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-C9 · A file
- **Applies to**: a message's file
- **Rule**: it takes the room and the file id, and answers any person of the room, a file not yet sent only its uploader. It is a download, and it is not cached; an HTML page may also be opened, apart from the app and without its sign-in, with what the console puts ahead of the page standing before anything the page wrote, and a document read as CNM-I27 shows it. A file taken back, past its period or of another room is the same 404. A file of the person's own session may be sent as a copy, an HTML page as one file.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/RoomController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/RoomFiles.java`
- **Tests**: none
<!-- /generated -->

#### MSG-C12 · The scheduler
- **Applies to**: scheduled sending, cleanup
- **Rule**: every minute due scheduled messages are sent (MSG-I8) and fully opened vanishing messages emptied (MSG-I6); every hour messages past their period are deleted with their files (MSG-I2), and files uploaded a day before and never sent. A run that deleted messages leaves one Audit Log line with how many, by kind of room. Reads wait for neither.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/RoomRetention.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### MSG-A2 · A vanishing message's sender reads it
- **Applies to**: a vanishing message
- **Rule**: its sender reads it until it is deleted; each recipient only once (MSG-I5).
- **Why**: the sender wrote it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-A3 · Only the vanishing message is audited
- **Applies to**: the record kept (MSG-I10)
- **Rule**: a sent vanishing message leaves its record; a message none.
- **Why**: its words are gone once read, so the record is all that is left; a message stands in its room.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-A5 · A group chat is left; a 1:1 is removed from a list
- **Applies to**: a 1:1
- **Rule**: the 1:1 stays a room of two and only the one who removed it sees less; they still get each new message, which is how it comes back.
- **Why**: leaving a 1:1 would leave one person writing to no one.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSG-A6 · Who left stays recorded
- **Applies to**: a group chat
- **Rule**: one who left stays recorded on the room, so that what they said keeps their name; they are not among its people and it is not there for them.
- **Why**: a message whose author became nobody cannot be read.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- The upload store of the q-play console and its 7-day retention: CCH-I19.
- An agent editing or taking back a message, or making, renaming, inviting to or leaving a room.
- Push delivery and its settings: `console_push`.
- The Audit Log screen and who may open it: `web_auth` (WAU).
- The agent conversations of the chat screen: `console_chat` (CCH).
