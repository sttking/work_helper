# Console chat — Business Intent

> ID prefix: CCH
> Related: `chat_delivery`, `console_push`, `conversation_model`, `web_auth`, `ui_ux`,
>   ADR qp0022

## 1. Purpose / Why

quring's user surface is the web console alone (q-play#487, 2026-09-22 — before that, the Google Chat DM held conversations, cards and notifications, and the console held lists, boards and settings). Words with claude are exchanged on the console's chat screen; cards that ask a person to act and the bot's notices stand on the 알림 screen (ADR qp0157, ADR qp0161), and the chat keeps the conversations. This subsystem owns that screen — every person logged in has one space, and every conversation, card and notification for them comes there. The first step was an experiment (2026-09-18~21) where only people who turned it on under 더보기 "실험실" received on this screen instead of Google Chat; the switch disappeared when Google Chat was removed.

This domain owns eight things — ① determining the person a delivery reaches (the space's owner), ② message storage and the naming rule, ③ the thread model, 이전 대화 included, ④ the contracts of the read, realtime and write APIs the screen uses, ⑤ turning the screen's input into an event the bot understands, and its identity, ⑥ the store for files uploaded on the screen, ⑦ push when the person is not looking at the screen, and the preparation on first open, ⑧ the composer's dictation — a recording written down as text before it is sent. What the bot says and what a card means belong to each domain; the delivery layer, thread routing and legacy card migration belong to `chat_delivery`. The decision narrative and the evidence grades of the numbers are ADR qp0022.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| Owner determination | Asking who owns this space right before delivery. A space with no owner has nowhere to send to (`chat_delivery` I2). |
| Dictation | The composer's microphone. A recording made on the screen is written down as text by a model outside claude, through qap (the company's LLM proxy), and the text lands in the composer to read and send. The recording is not kept. |
| Meeting recording (회의 기록) | The composer's recording of a whole meeting — the microphone plus the sound of a browser tab the person shares — written down a segment at a time while it runs, through dictation's route. When it ends, its transcript and recording become two files attached in the composer (CCH-I50a). |

### Other terms

- **console chat**: this feature and screen — the only place the bot's conversations, cards and notifications reach a person.
- **Channel**: the path by which the bot's messages reach a person. Today it is console chat alone.
- **console chat user**: everyone logged in; no switch or role is checked.
- **Our message**: a message this channel created and stored. The segment after the last dot of the name starts with `web`.
- **Thread id**: in a message name, the segment after `messages/` and before the first dot. A key the bot chose (`pr-…`·`issue-…`·`gw-cycle-…`), an id Google issued, or a top-level message's own id.
- **Top-level message**: a message that arrived with no thread. It is the root of its own reply thread (thread id = message id).
- **이전 대화**: the conversation under the thread id `main` — the person's one conversation before conversations had threads, now one in the list like the others (ADR qp0161, q-play#808). What is written there now is stored under `main`. What was written before q-play#808 was each a root of its own — a top-level message, and the replies under a plain one — and is gathered there by a mark set when it was stored (CCH-I6). That mark lasts only until the retention deadline (CCH-I26) has taken those rows (ADR sgq295).
- **Notice**: a bot message sent outside any conversation — no thread, not in the person's own turn (an error alert, an announcement, a deploy receipt, the result of a screen's action) — and the bot's follow-ups under it or under an inbox card. It is shown on the 알림 screen, never in the chat (CCH-I44).
- **Own turn**: the handling of what a person typed on the chat screen, or of a press on a card in their chat, for as long as the work it started runs. What the bot sends in it answers that conversation.
- **Key thread**: a thread opened under a key the bot chose or an id Google issued — PR work, issue notifications, review cycles, conflict fixes, and threads from the Google Chat era. Not shown in 이전 대화.
- **Card-root reply thread**: a thread where replies attached under a top-level message that carries a card. The root (the card) is a top-level message — in 이전 대화 for one from before q-play#808, on the 알림 screen for an inbox card — and the replies stand only in the thread. It appears in the thread list; no new one is made (CCH-I43).
- **What changed since**: messages created, edited or deleted after a time the screen supplied.
- **Immediate reply**: the text a handler returned straight back as the response to an input. Under the previous webhook, the response was the message.
- **Upload store**: the server directory holding files uploaded on the screen until sent. Every file has an owner.
- **Section**: one of the thread list's runs — 고정 (what the person pinned, CCH-I49a), 나를 기다림 (what waits on the person), 작업 중 (what an agent works on), 지난 대화 (the rest) (CCH-I49).
- **작업 기록 · 결과물**: the conversation's right panel — a turn's to-do list and steps, and what it left (PRs, result files, places) (CCH-I51).
- **PR card**: a PR a conversation names, drawn with its state and CI as GitHub gives them (CCH-I52).
- **Result file**: a file a conversation turn wrote under `outputs/` in its sandbox, attached under the answer as a download chip (CCH-I41).
- **Web space name**: the space name (`dm/<id>`) attached, the first time it is needed, to a person with no space yet. The SoT is `chat_delivery` I8.
- **Skill**: one set of abilities claude runs inside the conversation sandbox (the SoT is the repository's skill directory — ADR qp0028). A name can also be invoked as `/<이름>`, but it is not an app command — the server passes that text through as plain text and claude inside the wall understands it as a skill.

## 3. Invariants

#### CCH-I2 · Deliveries are stored on the owner's screen
- **Applies to**: deliveries
- **Rule**: it is stored on this screen of the person who has the destination space as their own space (the owner), and the delivery returns a message name with the same meaning as before. The determination is made only where deliveries converge; a notification-producing domain does not know the screen. Nothing is sent to a space with no owner (such as the former error notification room); it ends with a warning log.
- **Why**: sessions, thread anchors and history are tied to space names and message names, so only the storage may move to the screen, or work in progress is cut off. The name is returned so a calling domain can store and later edit it — `chat_delivery` I3·I17. ADR nfr6rw.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I3 · Owner determination is cached per space
- **Applies to**: owner determination
- **Rule**: it is cached per space; the preparation that opens the screen (CCH-I37) may have created that person's space, so that space's cache is cleared then. A space created on another slot shows on this slot only after the cache lifetime passes. **30 seconds is an arbitrary value** (ADR qp0022).
- **Why**: to avoid reading the person's record on every delivery. In the transition window two slots are alive and neither can clear the other's cache.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I4 · Our message names carry a marker
- **Applies to**: message names
- **Rule**: the name has the shape `<space>/m/<thread id>.<message id>` and the message id starts with `web`. Edit, card replacement and deletion pick their target by this marker. With the marker, that row is edited; without it (a name from the Google Chat era), or with no row for the name, nothing happens. The screen and the store treat the name as opaque — only the one place that owns the format reads the marker or the thread out of it (`chat_delivery` I25).
- **Why**: progress updates and status card replacements carrying Google Chat era names can still arrive, and an update with no target must not kill a calling domain's work. Those cards are re-sent by the migration — `chat_delivery` I9·I10.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I5 · Only asking cards and notices are roots
- **Applies to**: thread id
- **Rule**: a message that arrived with no thread is its own root (thread id = message id) only if it is a card that asks to act (CCH-I43) or a notice (CCH-I44); the bot's answer to a person's own turn naming no thread is stored in the thread the turn was taken in, and a line written in 이전 대화 is stored under the thread id `main` (nothing new is a root of its own in the chat, q-play#808). A delivery that came with a key takes the key as thread id; one that came with a thread name takes everything after its thread part, `/` included (`chat_delivery` I4).
- **Why**: same shape as the previous "first message" determination (`chat_delivery` I7), so top-level typing read as a root of its own without changing the input-side rule. The thread name ↔ message name prefix conversion (`chat_delivery` I5) still holds both ways.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I6 · The 이전 대화 mark is set at storage
- **Applies to**: stored messages
- **Rule**: it is marked when stored under the thread id `main` (q-play#808), when top-level, or when an undeleted top-level message **with no card** in the same space carries that thread id (a plain question from before q-play#808). A top-level inbox card or notice carries the mark too, but is shown on the 알림 screen and nowhere in the chat (CCH-I43, CCH-I44). Any other message (a conversation, a key thread, a reply under a card root) belongs only to its thread. The mark is read in one place, and goes once CCH-I26 has taken the rows from before q-play#808 (ADR sgq295).
- **Why**: a question typed in 이전 대화 and its answer must read as one flow. Long-running things like PR work and reviews must not cover it, and the Q&A under a card is the same in nature — until 2026-09-23 replies under a card root were also shown there, mixing words typed in a review card thread in with a tag. Rows from before q-play#808 each carry their own id as thread, and domains hold their names as card handles, so they cannot be renamed into `main`. Accumulated rows are aligned by a one-off migration.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I7 · The thread list's content and order
- **Applies to**: thread list
- **Rule**: it is every thread that has messages not shown in 이전 대화 (conversation threads, key threads and card-root reply threads), plus one line for 이전 대화 while it holds any message, ordered by most recent activity within the sections and groups of CCH-I49; 이전 대화 is not pinned to the top (ADR qp0161). It comes a page at a time in that order, a tie by name, and reads the next page when scrolled near its end; the head counts the unread rows not yet read (ADR pj6dmj). A reply thread under a plain-text top-level message from before q-play#808 does not appear in the list. A card root with no replies does not appear either. Row shapes: an unread thread has a dot, a bold title and a dark preview, and a read thread has its title one step lighter; where an agent is working the dot's place holds a turning spinner — on a phone a blue 작업 중 badge with the spinner stands in the time's place instead, since a small mark is lost on a small screen — and a thread waiting on its person carries the 확인 필요 badge (Human needed) and keeps its bold title even once read (CCH-I46) (decided 2026-09-23, ADR qp0022 §2-44 — so read and unread are told apart at a glance; before, only a dot and boldness left a read row looking the same). The label is read from the shape of the key (PR, issue, review, conflict fix — an issue is of the form `이슈 quvi#123`, organization name stripped); if the shape is not a key it uses the first line of the thread's first message — if that is top-level with a card it is a card-root reply thread (kind reply, count and activity including the root), otherwise a Google Chat era thread.
- **Why**: a plain-text question → answer from before q-play#808 is fully shown in 이전 대화, so listing it would duplicate. The Q&A under a card gets long and needs a place of its own, and since 이전 대화 does not show it (CCH-I6) the list is the only place. Google Chat era thread ids are not human-readable. Until 2026-09-23 the most recent 100 card roots were scanned separately — statistics from when replies also stood in what is now 이전 대화, no longer needed.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I7a · [새 대화] opens an empty conversation
- **Applies to**: [새 대화]
- **Rule**: it opens a conversation thread: the screen makes its id (`conv-` + 12 hex) and opens it empty; it exists on the server from its first message, stored in that thread (not in 이전 대화), so it joins the list by CCH-I7. With no thread asked for, the chat opens on such an empty conversation (a phone shows the list first), and the list reads again once the server has stored the first message — not when the answer comes. A conversation thread has its own session and sandbox (CNM-I1); the status line under the composer follows the open thread (`GET /webchat/context?thread=`).
- **Why**: several pieces of work at once, each with its own files and context — which the PR sandbox gave and the one conversation per person did not (ADR qp0072).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I8 · Deletion only marks the row
- **Applies to**: message changes
- **Rule**: deletion only marks the row. Creation, edit and deletion all raise its "last changed time". A deleted message drops out of reads, lists and counts, and appears only by name in "what changed since".
- **Why**: the screen must be able to learn later of a deletion it missed; removing the row would leave "what changed since" unable to state it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I9 · Realtime delivery has no memory
- **Applies to**: realtime delivery
- **Rule**: Messages created while the screen was not connected do not come again by broadcast; the screen takes them through "what changed since" — or, when its connection comes back carrying the id of the last event it saw, as a replay read from the DB before the live events. A broadcast goes only to screens connected to the server that stored the message. The connection is kept alive with an empty signal every 15 seconds — **15 seconds is an arbitrary value** (ADR qp0022).
- **Why**: the SoT is the DB. If the broadcast had memory, the two slots of the transition window would have different memories — a replay read from the DB gives the same answer on either slot. A proxy cuts a quiet connection.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I10 · A read returns only one's own messages
- **Applies to**: reads
- **Rule**: a read returns only the logged-in person's own messages. The target person is not taken from the request. One page is at most 100 entries (default 50), and "what changed since" is at most 500 — **both are arbitrary values** (ADR qp0022).
- **Why**: nobody may read someone else's conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I11 · Typed input becomes an event; clicks go to owners
- **Applies to**: input and clicks
- **Rule**: typed input becomes an event shaped like what the previous webhook sent, handed to the same handler — natural language to the natural-language entry point, a slash to the slash entry point. Card clicks and dialog submissions are not turned into an event: each goes as it is to the one handler that owns its action. It is a command event only when the first word is a known command; any other text starting with `/` (`/api/chat 이 경로가…`) is natural language (2026-09-21 — before that, everything starting with `/` was sent as a command and produced "알 수 없는 명령어").
- **Why**: behavior must be the same even when the surface changes — UX-I2. A click has one owner by its action, so no order among handlers decides where it lands.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I12 · The server fills who sent an event
- **Applies to**: event user and space
- **Rule**: the server fills them from the logged-in person's record (a space is created if there is none). No value in the screen's request body decides "who".
- **Why**: the previous webhook trusted Google's signed token and the payload's user; this screen trusts the web login. Trusting the user in the body would let someone issue commands under another's name.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I13 · Typed input is stored before the handler runs
- **Applies to**: typed input
- **Rule**: what a person typed is stored as a message before it is handed to the handler, and that message's name becomes the event's message name. The handler's immediate reply is stored as a bot message in that message's thread. The one line left when closing a dialog is the same.
- **Why**: the bot picks the thread to answer in from the input message's name. Under the previous webhook the response became the message; here it would vanish on refresh if not stored.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I13a · A turn's start reply is not kept
- **Applies to**: start reply of an orchestrator conversation turn
- **Rule**: it is not kept as a message; other immediate replies are kept per CCH-I13. It is determined by that reply's prefix, and only this screen's input side splits it out.
- **Why**: on Google Chat that reply was the only "received" signal, but this screen has a typing indicator, and the content repeats what was just typed. The conversation domain returns the same reply without knowing the screen — decided 2026-09-18, ADR qp0022.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I13b · Repeating what is on screen is not sent
- **Applies to**: bot messages
- **Rule**: three kinds are not sent: a repetition of what was just typed (the PR start notice, PR natural-language input, the reflection of a conflict resolution instruction), a repetition of the button just pressed (the user id selection, the review card click confirmation, skipping the release note, the confirmation of a conflict auto-fix or re-verification pressed on the screen), and the "received" immediate reply (피드백 반영 중, the review question, spec estimation — same nature as CCH-I13a). Notices that existed only for Google Chat's limits (approaching 500 replies, thread rotation) went with the limits. A repetition message has no sending code at all — nothing splits by channel (q-play#487). **A button that did what was pressed sends nothing more; only a press that did not is told** — a refusal or failure, a question already over, a late click that was not applied, a blank reason, a length exceeded, a button of a retired review card and a backport fix refusal are content not on the screen, so they are sent; the conflict auto-fix, the drift and retest buttons, the backport fix start and a draft cancellation that went as pressed are not (ADR ntc4fl, superseding the 2026-09-22 decision that sent every result). Per CCH-I35, one line comes as the status of the pressed card, and several lines as a message in that card's thread.
- **Why**: what was just typed is the bubble above, the button just pressed is a locked card, and "received" is the typing indicator — all already on screen. Blocking failures too would leave a locked card with no reason; a result that went as pressed is the status card itself, or the work reports when it ends.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I14 · On dev, review card clicks are refused
- **Applies to**: dev profile
- **Rule**: they are not accepted and a reason is returned. Other cards are accepted in dev too.
- **Why**: GitHub writes have no dev branch, so one click means an actual merge — the same guard the previous dev console had.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I16 · A delivery by the bot does not chunk or truncate
- **Applies to**: bot delivery
- **Rule**: bot delivery does not split into chunks, truncate an update's length, or count a thread's messages. Text is stored as Chat format as-is and the screen renders Chat format.
- **Why**: the first three worked around Google Chat's limits and went with them (q-play#487). The format conversion sits in each service in front of delivery and cannot be reversed; changing it is a separate decision — ADR qp0022.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I17 · Only one's own uploads can be attached
- **Applies to**: attachments
- **Rule**: a file in the upload store has an owner, and on send only files the person uploaded themselves can be attached. One file is 100MB (ADR snx6yd), and a message has no cap on how many files it carries (ADR q4n8wd). If a missing or someone else's file is attached, the message is not sent with that attachment merely dropped — the reason is stated and the whole input is refused. The file cap is the one cap of every conversation attachment, sized for data files a conversation loads into the company DB.
- **Why**: nobody may attach another's uploaded file to their own message. A silent drop would look like the symptom "attachments being ignored".

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I18 · The upload store does not filter by format
- **Applies to**: upload store
- **Rule**: the store does not filter by format. An uploaded file becomes an event shaped like a real attachment, and format determination and size refusal are done by the previous attachment consumer. An attachment read reads only resource names the store knows; a store resource name is exactly two segments, owner and file, and anything else is not read. An attachment's content type is the value the browser gave at upload, written beside the file and carried as-is — not re-decided from the host's MIME table at send time (2026-09-22; that table may be empty or not know png, and the image determination looks only at the content type).
- **Why**: a second determination would diverge — the rules of `chat_delivery` I11 must apply as they are. A resource name becomes a path, so a value outside that shape is path manipulation.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I19 · An uploaded file is deleted after 7 days
- **Applies to**: uploaded files
- **Rule**: an uploaded file is deleted after 7 days. Cleanup has no schedule: it runs whenever a new file is received, and not on boot. **7 days was decided 2026-09-18** (ADR qp0022 decision 11b).
- **Why**: the consumer reads an uploaded file when it is sent, and it is read again whenever the screen shows the message's image (CCH-I40) — with one day, every photo would look expired the next day. Under zero-downtime deployment the slot can change between upload and send, so clearing on boot would make the file disappear.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I19a · An alert and 메시지 files can go earlier
- **Applies to**: such files
- **Rule**: an urgent alert's file can be deleted when every recipient has handled it, a 메시지's when it is taken back, a 휘발 메시지's once every recipient opened it (MSG-I6 · MSG-I7). Until then it is read as that alert's or message's file, by those it was sent to (CNM-I19), not through this screen's image path.
- **Why**: a handled alert's captures and logs should not outlive it (ADR zpj5ky), nor a message taken back or opened (ADR m7xq4d).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I20 · A new bot message pushes only when unseen
- **Applies to**: web push
- **Rule**: when a new bot message is stored, if that person has no screen connection at all on that server and no chat screen in front on any server (an open, shown chat says so every 30 s and lets go when it sleeps or is left; ADR qp0152), they are called by web push. What a person typed, immediate replies, edits and deletions do not call. A conversation turn's progress message (CCH-I30a) does not call when created; it calls when it becomes the answer. A message of a triggered conversation does not call either (`triggered_conversations`) — one whose session's seed key starts with `t:`, judged by the thread's seed and not by who typed, so a person's own words in it and the app's answers stay quiet too; it is stored, shown and counted unread as any other, seen when the person opens the chat. Two calls remain as before: an inbox card or a notice (below, and CCH-I29), and a conversation whose key starts with `t:security`, because a security alert exists to notify its recipients. The phone shows "app name — title — body"; the app name (Q-Play) comes from the name of the web app installed on the phone. The title is "what it is about" — the thread title (CCH-I27), else the label read from the key, else for a plain-text question → answer in 이전 대화 from before q-play#808 the first 24 characters of that question's first line, else (a bot message that arrived with no thread, a thread whose key shape is unknown — that label is a machine-issued id) "새 메시지". The body is the message's content — for our own formats (CCH-I29·CCH-I30) its one-line summary, for text the first 120 characters with decoration stripped, and for a card with no text "확인할 카드가 있어요". Attached are the chat screen address that opens that thread and a per-thread group tag. Notifications for the same thread replace the previous one rather than stacking (이전 대화 with 이전 대화). Nothing happens for a person who has not turned on web push, and a push failure does not break the storage — push passes the gate of the personal notification settings (`console_push` I19·I20 — 알림 받기 on/off, 받을 시간대). **24 characters and 120 characters are arbitrary values** (ADR qp0022).
- **Why**: ringing at someone who is looking is noise. A conversation the app opened on its own is not one the person was waiting for, and answer after answer would ring the phone all day with no setting to switch off one by one (ADR p6mz4c). The phone attaches the app name line itself, so repeating it in the title would show it twice. With no content one must open it to know what it is about — it is a conversation the person opened themselves, so the level differs from issue notification push (`console_push` I11). Notifications must not pile up in a thread where progress messages continue. Subscription and delivery rules are `console_push` as-is.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I22 · The screen is open to everyone logged in
- **Applies to**: screen and all API paths
- **Rule**: they are reachable by everyone logged in, and writes require a CSRF token. The rail's "채팅" is visible to everyone, and 더보기 실험실 has "채팅 열기". There is no switch.
- **Why**: the admin-only limit was released 2026-09-21 (ADR qp0022 third pass), and on 2026-09-22 this screen became the only surface when Google Chat was removed (q-play#487). Gate classification: WAU-I16.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I22a · The phone bottom bar has four tabs
- **Applies to**: tabs and rail
- **Rule**: the phone bottom bar is 홈·채팅·배포·더보기 — four tabs (ADR qp0179), 채팅 next to 홈. On the PC rail, "채팅" stands between 홈 and 배포. There is no "내 이력": a person's past conversations are this screen's list (ADR qp0160). "채팅 열기" under 더보기 실험실 also remains.
- **Why**: notifications, cards and conversations all come to the chat — it cannot sit behind two presses through 더보기, so it goes in the middle where the thumb reaches. Six tabs would narrow each at phone width and change the skeleton (SHL-I6). Decided 2026-09-18 — ADR qp0022; four tabs came after 내 이슈 and 내 PR joined 홈.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I22b · The 채팅 entry shows an unread dot
- **Applies to**: the phone 채팅 tab and the PC rail's 채팅, the dot
- **Rule**: they show a dot with no number when there are unread bot messages. The dot comes from the server's read state (CCH-I24); words I sent are not counted. Every screen outside the chat screen asks once when it opens; the chat screen does not ask (it handles the read mark directly). If the ask fails, the screen comes up as usual without the dot.
- **Why**: the read mark is on the server so the dot goes out on every device — before, it was per browser, so reading on the phone left the dot on the PC. A dot, not a count, because all that needs announcing is "there is something to see".

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I23 · Chat tables come by manual migration
- **Applies to**: the message, read and thread-title tables
- **Rule**: they are created only by manual migration, and boot fails if they are not applied. Time columns are epoch milliseconds. The read mark and the title have exactly one row per person × thread (a unique constraint).
- **Why**: quring-agent's own DB uses no schema tool and only verifies at boot. Epoch milliseconds is the unit the screen asks with as "after this time", so no timezone conversion intervenes.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I24 · The server read state never goes backwards
- **Applies to**: read state
- **Rule**: one row per person × place (a thread, 이전 대화 included); the value is the time of the last message read there. It never goes backwards, and a value ahead of the server's current time is clamped to the server time. A word I sent from the screen raises the place it stood in to read up to that time — 이전 대화 if shown there, and its own thread if a reply in a thread (it can be both). A read mark changes only the logged-in person's own. If two devices send the first read for the same place at once and collide, the value written first is returned. Only when the value actually moved forward is a read event (place, read time) sent to every open screen of that person — a backwards or same value produces none.
- **Why**: however mixed up several devices' sends are, what was read must not turn back into unread. What was read on the phone used to stay in the PC's dot and unread count until a refresh (2026-09-23) — the read mark is on the server to be "the same on any device", yet the screen looked at it only on reopening. A device with a fast clock saying "I read up to the future" would bury every later message as read. The person who spoke was looking at that place.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I25 · Search finds only one's own shown messages
- **Applies to**: search
- **Rule**: it finds only the text of the logged-in person's own undeleted messages that the chat shows — not card content, nor a notice or an inbox card in 이전 대화, which are on the 알림 screen (ADR qp0161, ADR qp0157). Fewer than two characters is not searched; results are most recent first, a page at a time — at most 50 a page (default 30), with "결과 더 보기" at the end reading the next page —, wildcard characters in the query are searched literally, and case is ignored. **50 and 30 are arbitrary values** (ADR qp0022; paged since ADR mmdx5n).
- **Why**: searching card JSON would turn up machine text such as button parameters. A hit opens in the chat, so one the chat does not show would open to nothing — a card left in 이전 대화 after its conversation was deleted turned up this way (q-play#1376). A single character matches almost every message, and passing a wildcard through would return everything for `%`.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I26 · A message is deleted after 90 days
- **Applies to**: retention
- **Rule**: a message is deleted 90 days after creation, once a day at 04:20 (KST), only on a slot where the scheduler is on. The row is deleted, not marked; only this screen's record goes — the utterance history, PRs and issues are untouched. Read rows and title rows are not deleted. **90 days was decided 2026-09-18 and 04:20 is an arbitrary value** (ADR qp0022); both are constants, changed by a commit (ADR k3v9ce). A failed deletion runs again the next day.
- **Why**: the table must not grow forever. The two slots of the transition window have no reason to run the same deletion in overlap. Read and title rows are one line per thread, so small.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I27 · Threads get a short title; people rename
- **Applies to**: thread titles
- **Rule**: a key thread and a card-root reply thread get a short title claude wrote from the first four messages of that thread (the first 600 characters of each). A title never changes by itself, only when the person renames the thread, and none is written for 이전 대화, whose name is fixed. Title writing starts when a bot message is stored and there is no title, and the same thread is never written twice at once. Until a title arrives, or while writing fails, the label read from the key is shown; a failure is announced to nobody and retried on that thread's next bot message. The title is told to lead with the issue or PR number and to leave out people's names, customer names, secret values and addresses. A written title beats the label in the thread list, search results and push body (CCH-I20). This call follows the claude call rules (take and pass a slot account and attach the fault check — `claude_agent_harness` I16·I18) and passes the common configured model. **28 characters (the instructed length), four messages, 600 characters and a 90-second response wait are arbitrary values** (ADR qp0022). **The person renames a thread** with the pencil in its list row (이전 대화 too — it is one conversation among the others, q-play#808): the name they type — its first line, at most 36 characters, the length at which claude's title is cut too — replaces claude's title, or stands first so claude writes none, and the list, the search results, the push and every open screen take it at once. The same pencil shows what the thread is: its kind and key, the time of its first message, its last activity, its message count, the session its next turn continues (short id and start — CNM-I1) and where it points outside (CCH-I33) (2026-09-30). To an admin the conversation menu (⋯), not the pencil, opens a sheet of its own, "Claude model · account", for that one conversation: the models its account allows and the accounts it may move to, each change being the account management page's own `session-model` / `reassign` call naming the conversation by its whole session id, which `GET /webchat/thread-info` hands only an admin (ADR n4t7xk, ADR eu4ntg). Its id is not shown there: the conversation menu (⋯) copies the conversation's whole address, which carries it (ADR p3uw8k).
- **Why**: a label read from the key does not say what is going on, and the list and push are where a person reads. If the name changes by itself, it cannot be found again — but with many threads open, the name a person gives is what tells them apart best. For a plain-text question the question is the title, and calling claude once more per question would share the same account quota as the actual work. A title appears on a phone's lock screen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I28 · A conversation opened from the web goes to chat
- **Applies to**: web-opened conversations (starting work on an issue, receiving an issue explanation)
- **Rule**: on success it sends the person to the chat screen and announces it in one line. The word for "where it comes to me" in screen wording is "채팅". On failure it stays on the previous screen.
- **Why**: the thread just opened appears on this screen — pressing "시작하기" must not lead somewhere with nothing there.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I29 · Progress carries text and structure
- **Applies to**: progress of a multi-step job
- **Rule**: it is sent carrying both text and structure, and the screen renders the structure, never re-reading the text to guess it. The structure is: what the person asked (which may be absent), a one-line state, the target's identifier, the session hash, a one-line notice, the steps (name; waiting, running, done, failed; the side note; the measured ratio), and the place to open when it is finished. A bar stands only on a step that has a measured ratio. The text is stored together with the structure, and search (CCH-I25), the list preview and the thread title (CCH-I27) read the text — except that the list preview uses the identifier and the one-line state when there is a structure. If the same message is edited with text only, the structure that was attached is detached. A structure of a kind the screen does not know is rendered as text. On an edit the screen keeps the skeleton and changes only values. What goes out in this format: document report generation, opening a dojo, the gateway's conflict auto-fix, backport fix verification and re-verification against the latest base, ship, and snapshot tag creation. Ship and tag, once two messages (start, finish), are now one edited message. A step moves at a point the code knows, never guessed by re-reading the text.
- **Why**: the bot drew progress in characters to suit the previous Google Chat; this screen has no reason to follow that shape. Re-reading the text would make the screen quietly diverge whenever the text's shape changes. A bar estimated from time becomes a lie. A leftover old structure hides the new text. Redrawing the whole every few seconds would restart the spinner and make the bar jump.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I30 · The tool list is structured and folded
- **Applies to**: tool list
- **Rule**: it is also sent carrying both text and structure (CCH-I29), and console chat shows that structure folded — only the heading, the tool count, the failure count and the last tool's single line are visible, and pressing it expands everything. Each tool carries a name, a target and a state (before the result, success, failure), determined as the text's success and failure marks are. A tool line opens onto what the call was given and the head of what it gave back, as plain text rather than markdown, each cut at 20 lines or 2,000 characters with the whole result's size; for an MCP tool only the size, never the result (ADR qp0169). The turn history keeps only name, target and state. The expansion is kept while that message is on the screen, and on an edit the existing lines change only their state and only new lines are appended.
- **Why**: dozens of tool lines push the conversation away. The message is edited every few seconds, so closing it on every edit would make it unreadable.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I30a · A conversation turn is one message, in the order claude worked
- **Applies to**: a conversation turn's message
- **Rule**: When the person shows tool use (the default), the turn's first tool call or first words create one message carrying what claude has done so far, in order — the words written between calls, and each call on its own line with its state (a press opens it as in CCH-I30) — marked as still working; a sub-agent's calls are not lines of their own but hang, folded, under the Agent call that started them (its latest call showing while it runs), and a sub-agent's words are not shown. While the turn works, each agent the main agent started also has a card of its own, side by side between the lines and the draft: what it was asked to do (or that it has no description), whether it is running, ended, failed or stopped and whether it runs in the background (as the agent session reports it, else as its call stands), the call it is on or made last (or that it made none), its call count, and how long it ran as the agent session measured at its last report, never counted on the screen; the cards go when the turn ends, and among the lines an agent's call reads as an agent, not as a tool, with the same state — except that one in the foreground whose call has returned is shown as its call stands, and one last reported running when the turn ended is shown as neither running nor done, marked as still running then. Of what the agent session reports, only state, background flag, time, call count and last tool's name are kept, time and call count never going back; an agent with no description is shown as having none, never with its instructions in its place. An agent's line opens, as any call's, onto its instructions and what it gave back; once an agent in the foreground has ended well, what it gave back is its final report and is shown as such — the report alone, without the wrapping the agent session puts round it, cut and kept as any call's result (CCH-I30). An agent in the background gave back only that it started: that is never shown as its report, and its line says the chat keeps none. Where the agent session said nothing of an agent, what it gave back is shown as any call's (ADR k4r8tz (10)). When the answer is ready, that same message becomes the answer — the words and calls before the last call stay above, the answer (the words after the last call) is its body, it is not marked edited, and only then is the thread titled and the person called (CCH-I20). A turn with no tool call is the answer alone. While claude writes, the text so far is sent to open screens as a draft of that message at most every 250 ms (**arbitrary**), stored nowhere; when a block of words is finished it becomes one of the lines, and a screen that misses drafts sees the stored progress until the answer arrives. From a turn's first fleet read on (`fleet_status`, `fleet_telemetry` — `claude_agent_harness` I19), and from the first word of every later turn of a conversation that has read the fleet (ADR 6u0tla), its words are shown only once checked for machine names: a clause that could still name a machine waits until it can be judged and is shown if every machine it names is one the conversation's fleet reads returned so far, and after a clause that names one they did not, no more words are shown until the turn ends. A turn of a conversation that has not read the fleet streams as above, unchanged. A turn whose answer names a machine the conversation's fleet reads did not return is not answered with it: claude is told, in the same session, which names those are, and writes the answer again; the rewrite is the answer, streamed and sent as written, and the rejected answer and the words between tool calls that named such a machine are not kept (ADR k3nq7w). A later turn that read nothing itself is sent back so only when its words also claim a machine the conversation did read. A question card is asked as written, and a turn the app cannot send back (a watch's) goes out as written. A failed turn answers in the same place with the failure. A cancelled turn keeps its lines and ends with "중단됨". When tool use is not shown, nothing appears until the answer, which is a new message. A message from before 2026-09-30 carries no order and is drawn as its tools folded under "사용한 도구" above the answer.
- **Why**: before q-play#620 the progress message stayed "작업 중" forever and the answer came as a second message; the answer is the news, so the call and title belong to it. The team sees how an agent works here, so a turn reads like Claude Code's transcript, and the words between calls were being thrown away — ADR qp0184. With several agents at once, the folded calls did not tell how many there were, what each was for or on, or how long each had gone; a card per agent tells it without interleaving them, and an agent in the background has already returned its call, so only the agent session can say where it stands.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I31 · Long pasted text becomes a marker until it is sent
- **Applies to**: long text pasted into the composer
- **Rule**: Text pasted over 10 lines or 800 characters is replaced by a marker at the pasted position, and on send the marker turns back into the actual text in place and goes as one message. If the marker is in the middle of a sentence and the text is multi-line, line breaks are placed before and after. The marker is one lump — deleting right behind it deletes all of it, and text whose marker is not in the message at send is discarded. Until the send, a marker that left the text and came back (cut and pasted elsewhere, an undo) still turns back into its text. The chip below is a handle for the same text: pressing the name expands the marker into text in place, and pressing remove takes the whole marker out. The marker and the text are not kept in browser storage, so they disappear on refresh. The server does not know this distinction — what it receives is one lump of text. There is no long-text input command (`/long`) — this composer has no length limit (q-play#487). **10 lines and 800 characters are arbitrary values** (ADR qp0022).
- **Why**: dozens of log lines covering the composer lose the words one meant to write above them. Text always attached at the end cannot be pointed at while speaking. A half-deleted marker would remain as characters and be sent as-is. The previous long-text input command was a way around Google Chat's composer length limit.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I32 · A long message I sent is folded on the screen
- **Applies to**: a long message the person sent
- **Rule**: Over 14 lines or 1,200 characters, only the first 5 and last 3 lines are shown and the middle is folded into one line. Pressing that line shows everything and it can be folded again. The bot's text is not folded. Text with few lines but many characters keeps the first 400 characters and the last 200. The stored text is unchanged and folding is the screen's business. **14 lines, 1,200 characters, 5 lines, 3 lines, 400 characters and 200 characters are arbitrary values** (ADR qp0022).
- **Why**: pasted logs and code push the conversation away. The bot's answer is text received to be read.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I33 · What stands under a thread's title
- **Applies to**: a thread's head
- **Rule**: Under the title stand the conversation's repositories (CCH-I45), 작업 중 while an agent works there (CCH-I46), and chips opening the outside places the thread points at — a PR work thread has the GitHub PR (when it is open), a review or conflict-fix thread has the GitHub PR, and an issue thread has the GitHub issue. The screen re-asks when it opens the thread and when its progress (CCH-I29) changes state. Nothing stands for 이전 대화 or for a thread of unknown kind. Beside them [결과물] opens the right panel (CCH-I51) with how many results it holds, ⋯ holds 이름 바꾸기·정보 (the setup opens from the composer's setup button, CCH-I40a), and a 휴지통 beside ⋯ deletes the conversation (CCH-I38) (ADR v6kq2p, ADR vdpswm).
- **Why**: addresses used to be repeated in every message because the only place to open them was a message; a bare 삭제 at the head put the one action that cannot be undone where the eye lands first, so the 휴지통 is an icon in the grey of the icons beside it, red only under the pointer — and not in the menu, because deleting a finished conversation to free its container is one of the most frequent presses on the screen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I34 · A result message carries a 요약 structure the screen renders
- **Applies to**: a bot result or summary message
- **Rule**: It is sent carrying a "요약" structure together with text, and the screen renders that structure — a one-line state, key-values, a row list (state, name, side note, address), a body, a folded log, and the place to open. Any piece may be empty and the screen renders only what is there. The body is markdown (CCH-I36), rendered as such; a body stored before without the mark is the bot's old dialect. The log goes out folded; pressing expands it. A row's address becomes a link only for http(s). It can be carried on a message that has a card (buttons) too — the structure in the text position, the card below it. A repetition of what was just typed is not carried. What the text cut (외 n건) need not be cut in the structure. Where it applies: PR work results, the batch merge summary, artifact lists (documents, captures), failure logs (conflict fix, backport fix, re-verification), review confirmation and merge outcomes, the morning deadline summary, the issue registration card and error notice, snapshot, release note, delivery request and base push notifications, and the dojo opening result. The six kinds of issue notifications go to the 알림 screen (q-play#468).
- **Why**: result messages assemble the same material into plain text separately, and the screen cannot recover it from the text. A long log pushes the conversation away (CCH-I30).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I36 · What claude wrote reaches the screen as markdown
- **Applies to**: claude's text and the bot's own sentences, on the screen
- **Rule**: What claude wrote reaches the screen as the original markdown: a conversation answer as a "마크다운" structure (with its text); the answer of issue explanation and PR plan/apply/background analysis, and an issue comment's body, as a summary's body marked as markdown. The screen renders that original as tables, headings, lists, quotes, bold, code and links. The bubble's "복사" gives the original markdown, not the rendered table. A question the person typed carries the same 복사, giving the text as typed — selecting a bubble's text on a phone is the hard part. **A fenced code block is coloured by the language it names (none named, no colouring and no guessing), shows that name and carries a 복사 of its own that gives the block's text; `$…$` and `$$…$$` are drawn as formulas, except that a span whose closing `$` is followed by a digit stays the characters it is (a price); and a ```mermaid block is drawn as a diagram once the drawing library has arrived, and stays its code — with a one-line notice — when the source does not draw.** A formula that does not parse is shown as its text. The diagram's picture is the one thing on the screen that a library hands over as markup: it is built at the library's strict level from the fenced text alone, never from HTML in the message (ADR k7qd2m). The text beside it is the same original, read by search, the preview and the push; nothing converts it to the old Google Chat format any more. **The bot's own sentences are markdown too: a bot message without a card, a summary's body and a notice on the 알림 screen are written in markdown and carry a mark saying so, and a value put into such a sentence from outside (a title, a branch, an error, a name, a comment) is escaped so it is drawn as the characters it is, never as markup. A text without the mark — one stored before the bot moved to markdown, the text beside a card, and what a person typed — is the bot's old dialect (`*bold*`, `_italic_`, `~strike~`, `<address|label>`, "• " lines) and is converted to markdown on the screen before rendering.** Search, the list preview, thread titles, a notice's headline and the push strip the decoration of either format. Rendering is a pure function on the screen side: the input is fully escaped first, only the tags the rules produce survive, links are only http(s), and the result is built as screen elements, never as HTML. If the screen does not know this kind or marker, it renders the text.
- **Why**: seeing an answer's table as a monospace block wraps lines on a phone and throws off the CJK width correction. If 복사 gave the screen table, the table would break where it is pasted (an issue, a document), so the original is given — decided 2026-09-22. The conversion to Google Chat's format outlived Google Chat itself and cost every answer outside the conversation its tables. The bot's own sentences followed once Google Chat was gone, since two formats meant a conversion on every screen; stored rows are not rewritten, so the mark tells the two apart — ADR y3wm3k.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I37 · Opening the screen creates the space and stores no greeting
- **Applies to**: opening the chat screen
- **Rule**: Opening the chat screen creates that person's space if they have none. No greeting message is stored: an empty new conversation (CCH-I7a) says what to type instead — plain questions first, then naming a repository and version for code, through to `/clear` and `/help` — behind the (i) beside its "새 대화" (`ui_ux` I4a). No conversation stores one, the 튜토리얼 included: its guide is drawn over the screens, not posted.
- **Why**: a first empty screen does not tell what to type — Google Chat gave that notice in the first DM. Until 2026-09-30 it was a bot message at the top level on first opening; with the chat opening on an empty new conversation it would have sat in 이전 대화 where nobody looks — ADR qp0161.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I38 · Any thread can be deleted by the person
- **Applies to**: deleting threads
- **Rule**: A thread is deleted through the 휴지통 at the thread's head (CCH-I33), through the 휴지통 a list row shows while it is hovered or focused (not while rows are being picked, nor on a screen without hover), or on a phone through the [삭제] a row slid left stands over — sliding deletes nothing, starts only on a clearly sideways move away from the screen's left edge, and one row is open at a time. Each asks first, with the conversation's name and the warning that its work space goes with it and cannot come back (ADR vdpswm). **Deleting leaves a deletion mark (CCH-I8) on every message of that thread that is not shown in 이전 대화 — for 이전 대화 itself, on every message shown there except notices and inbox cards, which are the 알림 screen's (q-play#808) — and the rows are removed by the retention deadline (CCH-I26).** Deleting another thread leaves its root card where it is; read and title rows remain. Deleting also ends that thread's conversation, as `/clear` does: a turn running there is stopped first (so it ends quietly, not as an error line in the deleted thread), its session is closed, and its sandbox — container and volume — is removed; it cannot be undone (decided 2026-09-30: a deleted conversation's container must go). Work that is not the conversation's own is not stopped (a PR session, a review, issue notifications): if the bot sends the next message to a deleted thread, it stands in the list again, as a new conversation. The fact of the deletion goes to every open screen of that person as a thread-gone event, so it drops out of the list immediately, and a screen that was viewing that thread goes to an empty new conversation (the list on a phone). **Several threads can be deleted at once ([여러 개 고르기] in the list head's ⋯ menu puts a box on each row; [전체 선택] picks the threads the list has read so far, not the pages not yet read): each is deleted exactly as above, one after another, and one that fails does not stop the rest and stays picked. It asks once before ("대화 N개를 지울까요?" with the same warning), and there is no cap on how many.** (decided 2026-10-01, ADR mnkwkh.)
- **Why**: finished PR, review and card reply threads keep piling up in the list — decided 2026-09-23. Deleting rows immediately would leave "what changed since" unable to state the deletion (CCH-I8), and the thread id anchors a work session, so clearing the record leaves the session as it is.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I39 · Unprompted bot messages have kinds a person turns off individually
- **Applies to**: unprompted bot messages
- **Rule**: The delivery point attaches a kind, and a person turns those kinds off individually on the 알림 screen. A kind that is off is not created for that person — nothing is left in the chat and there is no push. There are four groups of kinds (내 일 · 역할 · 관리자 · 골라 받기), and the rows of the 역할 and 관리자 groups are visible only on the screen of a person who has that role. The review request card cannot be turned off. If everyone who would receive a kind has turned it off, it is not blocked and only a warning log remains. A bot message with no kind, such as a command's answer, cannot be turned off.
- **Why**: for one admin's "에러 알림이 메인을 덮는다", a global toggle would turn the other admins off too, and "알림 받기", which only turns off push, did not stop the messages from piling up (q-play#514). The basis of the role determination was made the same as the delivery point so that "the rows visible = the kinds actually received". Turning off the review card would leave an assignment made with no card sent. Not blocking even when everyone is off, and the 7-day counts, are in ADR qp0037.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I39a · 골라 받기 kinds are off until a person turns them on
- **Applies to**: the 골라 받기 kinds
- **Rule**: A kind in the 골라 받기 group is off for everyone until that person turns it on, and its recipients are exactly the people who turned it on; every other kind is on until turned off. Any signed-in person sees the 골라 받기 rows. The two directions are stored apart, so a kind cannot be turned on through the list that turns others off, nor the reverse.
- **Why**: fleet alerts are wanted only by whoever chose them — a default-on kind would ring every person for every node's disk; decided 2026-10-01, ADR xes1wp.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I40 · An image attachment is a thumbnail that opens the original
- **Applies to**: a message's image attachment
- **Rule**: It is shown as a thumbnail; pressing it opens the original in a new tab. What is served is the uploader's own file, in JPEG, PNG, GIF or WebP only. Everything else (expired, someone else's, another format) is the same 404. A non-image file, and the attachment of an old message stored without an id, are a name-and-size chip as before, and an image that could not be fetched because the retention deadline (CCH-I19) has passed becomes a chip + "만료됨".
- **Why**: a request to see the uploaded photo again (q-play#557). SVG is excluded because a script inside it runs when it is opened on the same origin. The response does not tell existence from non-existence. A thumbnail renders the original small — no separate reduced copy was decided 2026-09-28; a phone downloads the full original. (ADR rthnqg)

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I35 · A one-line reply during a button press attaches as status
- **Applies to**: a reply during a button press
- **Rule**: A one-line reply is not a new message; it attaches as the status under the pressed card. One line means text with no line break and 160 characters or fewer. It attaches only when the pressed card is our message in this space, and when it does, that card becomes "something changed" and the screen updates. Multi-line replies, long text and results that arrive later asynchronously are messages as before. The status color is decided by the conventional symbol at the head of the reply (✅·❌·⚠️), and information if there is none. **160 characters is an arbitrary value** (ADR qp0022).
- **Why**: on the previous Google Chat a click left no trace, so the result came as new text; here the pressed card is right there.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I40a · The composer's tool row shows what the next turn will carry
- **Applies to**: the composer's tool row
- **Rule**: The composer's tool row shows in chips what the next turn will carry (ADR v6kq2p): the memory it carries (CCH-I45), the other MCP servers the turn would attach (internal quvi, preview, fleet, the infrastructure request, filebox, the access gateway's tools — GWS 도구 and 회사 DB each by its own name — the person's own registered servers, a quvi-data's two surfaces among them, ADR a1sr86) as one item — up to three by name, more by their count, each named in the item's tooltip — flagged with how many did not connect at the last turn's end (failed or needing authentication) or connected and gave no tools, the effort when it is not the default, and the skill count — and how full the conversation's context window was when its last turn ended (a ring and a percentage at the row's end, amber from 80%, display only — `/context` typed in the composer gives its breakdown; absent until a turn has said) — and the background work running in the conversation's sandbox now, counted by kind (셸 · 에이전트 · 워크플로 · 모니터 · MCP 작업, any other kind as 기타, the counts summing to the whole; absent when none runs). It is read from `GET /webchat/context`, which assembles nothing (the turn still decides); only the background work is asked of the running session. It refreshes on open, when a turn ends, when an answer lands in the conversation (including a turn the session started on its own, CCH-I42b), when a dialog closes and when the tab comes back. The setup is one button of chips, which opens the whole setup sheet wherever it is pressed, at the section it was last left on (저장소 at first) — nothing opens a part alone, nothing else opens the sheet. The MCP servers, the background work and the effort stand apart from it at the row's right, outlined, and the background chip opens the right panel's 백그라운드 tab (CCH-I51). The MCP item reads "연결 중…" from a sent message until its turn shows a step or an answer and while its 모두 다시 연결 runs, is amber while a server failed, waits for a sign-in or gave no tools, and pressed opens the conversation's servers in place — each with its state, its tool count and what the server said when it refused its tool list, a reason that names a branch command with [main 으로 옮기기] and [Branch 고르기…], and 모두 다시 연결 (CCH-I45c) — without opening the setup (ADR q8r2mz). The same read carries the slash commands the MCP servers gave the conversation's session in its last turn (an MCP prompt, `/mcp__<server>__<prompt>`, e.g. a quvi 큐비봇's `/mcp__quvibot-<label>__branch`), and the `/` menu offers them as a group of their own after the skills, as a first word only. They are known from the turn after the one that attached their server — the session says them at a turn's end — the latest list, since a remote server connects after the session opens — and nothing asks a server for them. What the last turn said is kept with the conversation, so after a deploy any slot offers them without a new turn, and a turn a deploy handed over is kept by the slot that saw it end (ADR k7m2rp); a turn that did not say leaves the list as it was, and one that said there are none empties it. How each MCP server stood comes the same way: the session asks its SDK at a turn's end and says it in the same place (status, why it failed, tools, `[]` for none), known from the next turn and kept with the conversation like the commands, with when it was read; a server's failure, or its having no tools, shows on the item until a later turn or the setup's 다시 읽기 (CCH-I45c) says otherwise (ADR m3tl8q). Only what a turn said is kept; the servers' connections stay in the conversation's sandbox. They go out as plain text like a skill word (CCH-I11), and the session runs them. The effort item opens nothing — nothing changes a session's effort (CNM-I1b). For a conversation with a setup (CCH-I45) the button shows what it picked instead, a chip per section that holds something — its repositories and the MCP servers it picked (fleet attaches regardless, the infrastructure request whenever quartermaster is connected, preview with the repository it runs), its memory and the skills it carries (the picked ones, then the ones the last turn placed from its repositories still picked) — each chip the section's icon and its value: the name when it holds one, the count when several. First come the warnings, an amber chip each: a server that did not connect, needs authentication (a registered OAuth server whose consent is missing, `mcp_server`) or gave no tools when last read. The network through the PC (CCH-I53) is a brand-coloured chip, only while it is on, and with nothing picked the button is one "대화 설정" chip; a ⚙ closes it otherwise. The chips that do not fit collapse from the end into +N as the row's width changes — never a warning, never the first. Pointed at or focused, the button shows every section in full — its icon, its name, all its values (the skills by where they came from) — and that it opens the setup; the same words describe it to a screen reader (ADR gqbx5q). A conversation without a setup keeps a chip each, drawn the same way and wrapping onto further lines rather than hiding — its MCP servers, its memory (opening 내 컨텍스트 관리), its skill count (opening the `/` list) and "대화 설정", which opens the setup. The GitHub account is not on it: it is part of the login and shows beside logout (WAU-I17a).
- **Why**: what was attached showed only after a turn, in its tool list, so a missing credential cost a wasted turn. One button, not a chip per section: every chip opened the whole setup anyway, and section names on every chip crowded a narrow composer. The background work: ADR qxqxj4, its tab ADR b7tq4k.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I41 · Files a turn writes under outputs/ become download chips
- **Applies to**: a turn's files under `outputs/`
- **Rule**: A file the conversation turn writes under `outputs/` in its sandbox is that turn's result: when the turn ends, the files created or changed during it are attached under the answer as download chips, in path order. Only the person whose sandbox it is can download one, always as a download (never shown on the app's origin) — a document or image file's chip also offers 열기, opening it on the canvas (`canvas`, ADR e3mh8r), and an HTML file's chip offers 열기, which runs it as a page in the browser (`canvas` I10, ADR m3xq7t) — and only while the sandbox still holds it with the size and modification time the chip recorded — anything else (changed, deleted, the sandbox gone with the session, someone else's, outside `outputs/`, not a regular file) is the same 404. A file over 20MB is a chip with "너무 큼" and no download. Past 10 chips, or past 100MB of downloadable chips, in one turn, the remaining files are not attached and their names are appended to the answer as "싣지 못함". What counts as a file is what the sandbox lists as a regular file without following links. There is no separate store and no retention of its own: the files live in the session's sandbox, so a chip works until `/clear` or the sandbox's removal. A cancelled turn, and a turn answered with the failure reply, attach nothing. **20MB, 10 and 100MB were decided 2026-09-28** (ADR qp0049).
- **Why**: a turn could only return text, while what a sandbox makes is usually a file (q-play#603). The sandbox's working directory holds the session's earlier turns too, so a before/after comparison — not the directory's contents — says what this turn made, and the chip's size and time keep an old chip from serving what a later turn wrote. The file is taken out of the sandbox as a tar by a command that resolves the path inside the container, so nothing the sandbox shapes can make the app read a host file. An HTML result opened on the app's origin would reach the login session.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I42 · A conversation turn can stop on a question
- **Applies to**: a turn where claude asks with `AskUserQuestion`
- **Rule**: The turn's message is the question (several: how many there are); a card under it carries every option once, as a tile with its label over its description, and under each question's tiles a field of its own for an answer not among them. One single-choice question: picking a tile is the answer. Otherwise each question is labelled over its tiles (checkboxes where several may be chosen). [답하기] sends them all, each question on its own — what was written in a question's field is that question's answer and outweighs its tiles, so one question may be written and another picked; it is on the card even for the one question that answers on the pick, as the way to send what was written. The turn goes on with the answers when the person presses one. A plain message is new words and answers no question: the turn takes it in and the card stays open (AGH-I26). Each written field has a microphone of its own, and what is said there goes into that field alone (AGH-I28). Only the session's owner can answer, only the question still waiting, and only once; the card then shows the answer. The question waits in the running session until the session's sandbox stops for idleness; an answer given after that reaches the conversation as a message. While the conversation waits on its person (CCH-I46), what it waits for stands over the composer, between the messages and the box, and folds to one line: the card of its latest question — or of the latest confirmation, firewall request, verdict or held card that waits there, the card the conversation was opened from and shows among them — and, for an approval only the desktop app gives, a line saying so; in the conversation the card keeps its words and a pointer down to the dock. Once done, the card stands in its place again (ADR v6kq2p, ADR h7nw2q, ADR wd5abh). A question left empty in the form is answered "(no answer)". A written answer reaches the model marked as written rather than picked, and the card shows it as written. Several questions in one call are one card; a second question while one waits is refused, and the model asks again after the answer.
- **Why**: options written as markdown were read and retyped, with no tie between question and answer (q-play#618). The call waits in the live session and gets the answers in the same run — ADR qp0058, ADR qp0154. The tool promises an "Other" per question; a plain message answered every question with one text, so one could not be written while another was picked — hence the field per question, 2026-10-11, ADR qp0058. With several cards open one plain message answered all of them, so a plain message no longer answers any (ADR n7c4wq).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I42a · A message sent during a turn joins that turn
- **Applies to**: a message sent during a turn
- **Rule**: It is not refused: it joins that turn at claude's next tool boundary, and the turn's one answer is the answer to it too. The turn's answer is recorded against every question of the session still open when it ended, except one whose message is still waiting for a place in the turn pool: that message has not reached the session, so it gets its own turn and answer (`conversation_model` Turn answer). The answer appears under the first question.
- **Why**: the terminal takes a message typed during a turn the same way; refusing it with "이전 답을 아직 만드는 중이에요" made the person wait and retype — ADR qp0154.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I42b · Background work goes on after the answer and reports as a turn
- **Applies to**: work a turn leaves running in the background (a shell command, subagents)
- **Rule**: It goes on after the turn's answer, and when it ends and claude carries on by itself, that carrying on appears in the conversation as a turn of its own: its tools as they run, then its answer, in the thread the conversation last spoke in. While such work runs, the conversation's sandbox is not replaced and its account slot does not move, its session is not reopened for changed instructions or effort (AGH-C5), and the work runs on the live turn credentials the session already has: kept and extended, not replaced by a later turn's, for as long as the app slot that issued them holds them; the first turn after the work is over puts its own on. An MCP call that waits on a person's answer to its server's question (an elicitation) keeps them the same way — the turn that stops on that question hands its own to the watch instead of revoking them, background work or not, and the turn the answer resumes keeps them on — until that turn ends; a turn that stops on `AskUserQuestion` with no background work left revokes its own, and the answer brings new ones. A turn claude carries on with while nobody watches is kept and shown when the app next attaches.
- **Why**: the terminal carries on this way; before, the answer never appeared, and the next message could replace the sandbox and end the work — ADR qp0182. Replacing the credentials cuts a running subagent off its MCP tools for good — ADR m7c4kq. The same swap ends an MCP call that holds its connection for a person's answer `Not connected`, and its retry meets a revoked token (q-play#1916). A turn claude carries on with while nobody streams it runs on them too, and is handed to the watch without a swap — ADR mpx842.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I42c · Only a silent turn is stopped; a deploy hands a turn over
- **Applies to**: turn length, and a deploy retiring a slot
- **Rule**: A conversation turn may work for hours; only a silent one is stopped — a turn whose stream says nothing for 15 minutes, and its answer says so. A turn under way when a deploy retires its slot goes on; after 10 minutes the new version takes it over — the message so far ends with "새 버전으로 넘겨 이어서 작업해요 — 답은 이어서 와요" and carries the result files made so far, and the rest of the turn and its answer follow in a new message. The answer is recorded against the question the person asked.
- **Why**: an agent works for hours on its own, and a deploy must neither cut that work nor wait for it — ADR v7k2qd.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I43 · A card whose buttons all call work actions is an inbox card
- **Applies to**: where a bot card is shown
- **Rule**: A bot card whose buttons all call work actions (a review decision, a deploy request, an error to acknowledge, an issue assignment) is an inbox card: it is shown on the 알림 screen and never in the chat, nor counted by the chat's unread dot. It is marked when stored and stays marked; settling it into a status card makes it done. A review request card leaves the 알림 screen once the conversation the app opens on it has opened: it is that conversation's alone — not in 처리할 것, the count or 처리한 것, settled or not — and stays an inbox card only when none opens (ADR r2vq8n). A card in a conversation (a question asked back, connecting an MCP server, a document step) calls other actions and stays in the chat. The card's own thread holds the bot's follow-ups under it, which are notices shown under it on the 알림 screen (CCH-I44). No conversation is made under a card or a notice: nothing on the 알림 screen leads into the thread under it, and talking about a card is the conversation its [대화하기] opens (`console_push` I29b) — a review request card's the app opens as it arrives (`triggered_conversations` I19, ADR twc76v) — work waiting on the person's words (a conflict fix's question) takes them there (ADR 7kq2vd). A press on the 알림 screen goes through the same card click as here. No link to another screen stands beside its buttons — the card's own buttons and its [대화하기] are the way to act on it (ADR jhel78). (ADR qp0157, ADR qp0161)
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I44 · A bot message with no thread is a notice unless sent in the person's own turn
- **Applies to**: every bot message stored for a person
- **Rule**: a bot message with no thread is a notice unless it is sent in that person's own turn, and one its sending site marked as sent unasked (a kind, CCH-I39) is a notice even then; the same holds for a bot message under a notice or under an inbox card (CCH-I43) — the bot's own follow-up there (a review moved to the CTO, a review rejected) is a notice, shown under that card, while a line the bot sends there in the person's own turn — work a [대화하기] conversation drives, still keyed on the card — is stored in that conversation.
  A notice is shown on the 알림 screen — newest first, the unread ones marked — and nowhere in the chat: not in 이전 대화, the thread list, the unread dot or the search.
  It is marked when stored and stays marked, whatever its card becomes. It calls like an inbox card: unless the 알림 screen is in front, and the push opens that screen.
  The 알림 screen marks the notices it showed as read when it is left, by time; the rail's 알림 count includes the unread ones among those the list stands on its own — a follow-up under a card is seen under its card and not counted (ADR k2n7vb).
  A card on a notice is pressed there through the same card click, and what that press sends with no thread is a notice again; a press in the chat is the person's own turn.
  No new conversation is made under a card or a notice (CCH-I43, ADR 7kq2vd); an older one is a conversation of its own (CNM-I1).
- **Why**: the chat is where a person talks with the agent; the 알림 screen and each work screen are where the bot tells them things — ADR qp0161. Deciding at storage from whose turn it is, not by a flag at the hundred-odd send sites, keeps a new send site right by default.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I45 · A conversation picks what it works with
- **Applies to**: a conversation's setup and the pickers that draw it
- **Rule**: a conversation picks what it works with: repositories, MCP (internal quvi, filebox, the access gateway's tools — GWS 도구, and DB, which holds the DBs a conversation writes to (today one, 회사 DB), each with what the person can write there beside it (`access_tools` I21) — each a pick of its own on a server where its own switch is on (`access_tools`) — docmill while it is switched on, and any of the person's own registered MCP servers — a quvi-data's two surfaces among them, each its own server with its own consent, `mcp_server`), memory (any number of docs), skills, and the network through the PC (CCH-I53). A conversation's remote servers are not part of it: they are changed during the conversation (CCH-I53, `remote_dirs` RD-I8).
  The pickers are one layout wherever drawn: a list of sections on the left — 저장소 · MCP · 메모리 · 스킬, then 고급 (PC 경유 네트워크, Agent Merge 차단, 자동 메모리) — each with how many it holds, and the chosen section on the right, its hint behind an (i) beside its title.
  The setup sheet is a dialog with the presets and × in its head and, at its foot, the pick in one line (repositories, MCP, PC 경유) with [취소] [적용]; [새 대화] shows the same sections where its messages will be, the presets above them, and applies as it is picked — filled from the person's default preset (empty when none is saved).
  A preset is a setup saved under a name unique to the person, any number of them, one of them the default (★); they are one control, "프리셋" and the preset the pick was filled from — ★ when it is the default, a dot once the pick has changed from it, whether it is as saved or changed in its tooltip — and [저장], which saves a changed pick over its preset, or names a new one when the pick is no preset's (the first one included).
  The control opens the list — ★ first, then the most recently used (a conversation's setup applied that equals it), found by name once there are two — where a preset fills the pickers, and under it: put the pick back, save it as a new preset under a typed name (asked before replacing one of the same name), make an empty preset under a typed name (not one already taken) that fills the pickers to be saved over, and the preset's rename, ★ and removal (★ only when it is the last).
  내 컨텍스트 관리 (`/context`) makes and keeps what a conversation can carry (its memory, skills and MCP servers) and picks none of it.
  The first message stores the pick on the conversation before it is sent.
  A turn under a setup clones the picked repositories into the workspace as the speaker (unless there; a clone already there is first brought up to its default branch when the turn before left it there — on that branch fast-forward only, or detached at the remote tip it had — and otherwise left as it is: a change to a tracked file, another branch, a commit of its own, a detached HEAD elsewhere, or an unreachable remote — ADR f7kq2d; any clone is set to negotiate before pushing, so a push sends what changed, not the whole tree — ADR ot0aob) and imports their `CLAUDE.md`, attaches only the picked MCP (fleet always, the preview only when one of the preview's repositories is picked — a plain stack, today homepage, never quvi), carries only the picked docs in their order — as many as fit in one process argument (128KB, the way the docs reach the sandbox), the rest named in the system prompt — and places only the picked skills (the app's own, the shared ones and the person's own — `skill_store`), plus every skill in a picked repository's root `.claude/skills/` (a name already placed is kept — the picked skill first, then the first-picked repository's) — each a link to the clone's directory, not a copy, so the skill claude runs is the repository's file and a change claude makes to it is a change in the clone, seen in its diff and carried as a pull request, never a draft to save (`skill_store` I7) — and what it placed from the repositories is kept on the conversation for the status line (CCH-I40a) until the next turn places them again.
  A saved pick — a preset's and a conversation's own — is drawn without what the person can no longer pick (a `quvi` or `quvi:<id>` entry a setup still holds, or an `mcp:<id>` of a server that is gone or not the person's — a turn and the status line ignore it and a save naming it is refused; a memory gone, a skill no longer here), so what the panel holds is what applying and saving accept.
  The status line changes it; the next turn carries the change.
  A session without a setup carries everything as before — filebox and the access gateway's tools (both picks), which were never part of that, only when picked.
- **Why**: not stated. Grounds: ADR qp0162, the repositories' skills ADR qp0180, as links ADR l68ck0 and showing them ADR aaben1, the preview ADR qp0185 and ADR ep1qb9, a quvi-data's servers as registered servers ADR a1sr86, filebox ADR vjcn49, the access gateway's tools ADR 19p7dx and the DB pick beside them ADR l6ti6g and ADR 1n7dqb, the presets ADR k3p8vw and their card ADR s1z9fy and its ＋ and one row ADR h4w9nc and where they are kept ADR m7tq2d, 컨텍스트 관리 ADR pvj837 and its page ADR rwa2s8, what can no longer be picked ADR 141iy6.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I45a · A person's auto memory outlives the conversation
- **Applies to**: Claude's per-person auto memory files
- **Rule**: Claude's auto memory (the files it writes to remember a person's corrections and preferences) is stored per person: before a turn the person's files are laid into the conversation's sandbox, in the session's own state and not the account slot's, and when the turn ends what it made, changed or removed is stored back — a file the person changed or deleted on the console meanwhile keeps the person's version, and a sandbox that cannot be read back changes nothing.
  A message joining a running turn leaves both to that turn. The same person's conversations in Chat and on the console share it; no one else's sees it.
  The setup can turn it off for a conversation (a session without a setup has it on); off, or not laid this turn, the session has no memory and the system prompt says so, so Claude does not promise to remember.
  The person reads, edits, adds and deletes the files in 내 컨텍스트 관리 (its 자동 메모리 파일 section), each opened as a document, with no limit on size or number; the section marks what the next conversation will have: Claude Code loads only the first 200 lines of `MEMORY.md`, and within them up to the last line break inside 25,000 characters (whole lines, measured), so the index shows how much loads and where the cut falls; a file the loaded part names is marked as read on demand with its line, and one named only past the cut, or not named, is marked as unused; deleted files are one folded row until pressed.
  Every change is kept, unpruned — when, by Claude or the person, in which conversation, the content before and after; a change of Claude's is timed by the moment its turn's stream showed the write into the memory directory succeed, or, so marked, by the turn's end when none did.
  A turn that changed memory carries the changes under its answer, each openable and undoable; an undo is refused once the file changed again since, and any kept version can be laid back.
- **Why**: a correction given in one conversation was gone in the next while Claude said it had remembered it; then, a person could not tell when a memory was made or what it held. ADR qp0178, ADR szx74h, ADR ln4w8q; what the next conversation loads, ADR m8k2vq.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I45b · Agent Merge 차단 is a setup switch, off unless turned on
- **Applies to**: a conversation's Agent Merge 차단 switch
- **Rule**: the setup can turn on Agent Merge 차단 for a conversation; a session without a setup has it off. On, the GitHub relay refuses that conversation's merges and its writes to a repository's default branch, and the system prompt tells the agent so.
  Pinned to the turn like the rest of the setup, a change takes effect from the next turn; presets and triggers carry it like any pick.
- **Why**: an unattended conversation, such as a scheduled security watch, should propose changes as pull requests and leave the merge to a person, while a person's own conversation keeps merging when asked — so it is the conversation's choice, not the app's. ADR mgbk7q.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I45c · The setup's MCP section draws every server and its tools
- **Applies to**: the MCP section of a conversation's setup
- **Rule**: the setup's MCP section draws, under each picked row, every server that pick attaches as it stood when last read — its state and tool count, a server that connected and gave no tools shown as such — and the servers that attach whatever is picked in a group of their own; a server opens to its tools, each a box that turns the tool off for this conversation. Over a running conversation, [다시 읽기] reconnects every server now and draws them again, with when they were read.
  The turned-off tools are part of the setup (by the name the agent knows a tool: `mcp__<server>__<tool>`), carried by presets and triggers like any pick; the session takes them when it opens, so a change reaches the agent from the next turn, once no background work runs.
  다시 읽기 is refused, with why, while a turn or background work runs (a credentials swap cuts it) and when the sandbox has no live session (the next turn connects every server); a change it finds in a server's tools reaches the agent from the next turn.
  The prompt tells the agent which server this turn attaches failed, waited for a sign-in or gave no tools when last read — never why one failed to connect, but what a connected server said when it refused its tool list, which the app reads itself because the SDK keeps no reason (ADR q8r2mz).
  Nothing is written into the conversation when a server's tools change.
- **Why**: a server that connected and gave no tools read as connected, and a server's tools were not drawn, so a person and an agent took an empty list for a lost connection (2026-11-24, quvi#7743); every agent product compared — Claude Code, Claude, ChatGPT, Cursor — draws each server with its tools, reconnects on demand and turns single tools off, and none writes a line in the conversation. ADR m3tl8q

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I46 · A conversation's row says what its agent is doing
- **Applies to**: the thread-list row state: running, background, asking
- **Rule**: a row says what its conversation's agent is doing: `running` while a turn works in that thread — the conversation's own turn, the turn its session starts on its own when background work ends (CCH-I42b), or background work that reports into a thread (a conflict fix's edit turn) — `background` while only background work a conversation turn left runs in its session (CCH-I42b), and `asking` while it waits on its person — a question it asked (CCH-I42), a work or access tool's confirmation card still waiting inside its 24 hours, a firewall request card with its button, a security review's verdict card still asking, a card held in the conversation with its work — in its thread, or the card it was opened from and shows, wherever that card is stored (a review request card stands in a thread of its own) — or a call the desktop app asks the person to approve; `asking` wins, then `running`.
  Only an open conversation session's thread counts; a wait that lives only in the desktop app (the step-up, the PC network's window, an OTP) does not. None is a notice.
  The row shows a spinner for running and background, the badge 확인 필요 (Human needed) for asking, and the blue dot for an unread answer; who asks whether a conversation works (a gate step, the limit resume) reads where a turn or background work runs, whatever waits on the person; the composer's [중지] shows for running alone, since background has no turn to stop.
  A CI fix's conversation already in a list keeps its label "CI 수정 #N"; none is opened any more (ADR h8ct2w).
  Running and background are kept per person × thread in the database, beaten every 30 s by the slot running the turn or watching the session and removed when the last of them on that slot ends — a slot that hands the watch to another leaves its beat to go stale; a beat older than 90 s is not running (both values arbitrary).
  A change is a `chat` signal on the console stream — a relay call made, decided or expired sends one too — so the list on either slot catches up through `/since` at once, and the 20 s poll corrects a missed one; `/since` also names, per waiting thread, what it waits on (a question, cards, an approval in the app) for the dock (CCH-I42).
- **Why**: working, waiting on the person, and finished looked the same — as did a turn stopped on a card rather than a question, a PR conversation whose review card stands outside its thread, and a turn that left tests running in the background; a background attempt's tool lines stood among the notices. (ADR qp0166, ADR ra4w2k, ADR h7nw2q, ADR wd5abh.)

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I47 · A card is stored and sent in our own shape
- **Applies to**: every stored card, including old Google Chat-shaped ones
- **Rule**: a card is stored and sent in our own shape ("The card"). A card stored earlier in Google Chat's shape is read into it wherever a stored card is read, and rewritten once into what that gives. It draws the same, and its buttons send the same click.
  Reading follows what the screen drew from Google's shape, not Google's documentation: a dropdown option sends its value or nothing, any other option its value or else its text; a radio starts on the selected option's own value; what the screen never drew is not carried.
- **Why**: every card sent before carried Google's shape and some still waited on a person. Once every release read both, the 816 left were rewritten, and the reading goes in the next release — ADR f6kc2w, ADR hbm8e8.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I48 · `@` in the composer offers the roster's matching people
- **Applies to**: the composer's `@` candidates and the tag a pick inserts
- **Rule**: in the composer, `@` followed by part of a name, an email or a GitHub login offers the roster's matching 재직자 — a name, an email id or a login containing it, in any case; an exact one first, then a name containing it or an email or login starting with it, then one with it only in the middle; at most 8 — and a pick puts the person's GitHub login (`@login `) in the text, or `@이름 ` for someone without one.
  The text goes out as typed; nothing else marks a tag, and the conversation reads the login against its roster file.
  `@` inside a word (an email) offers nothing; a slash candidate list takes the place first.
  ↑/↓ move the highlight round the list (so does the pointer), Tab or Enter picks the highlighted one, Enter on a finished `@login` sends, Escape closes; Tab never moves focus out of the box while the list shows, even mid-한글-syllable.
  The 알림 screen's reply box offers the same, by the same rules (`console_push` I29c), and the 긴급 알림's recipient picker finds people by the same rules.
- **Why**: people ask the conversation to tag colleagues on GitHub, and a GitHub comment needs the login whatever was typed — decided 2026-10-01.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I49 · The thread list stands in sections and groups
- **Applies to**: the thread list and a conversation's place in it
- **Rule**: the thread list stands in sections and groups: 나를 기다림 — a thread waiting on its person (CCH-I46) or holding an answer not yet read, and the open thread the screen keeps where it stood once it had one, until another thread opens; 작업 중 — a thread an agent works in (running or background, CCH-I46); 지난 대화 — the rest. Asking outranks running and running outranks unread (CCH-I46's order). A group stands whole in the most urgent section any of its threads is in.
  In a section, groups and loose threads by their newest thread; in a group, threads by theirs; a tie by name — the server's order and the screen's, held to one fixture. A section's head stands only when something waits or runs, and 나를 기다림 and 작업 중 say how many rows they hold.
  A thread's repositories do not place it; they are a label on its row (up to two) and on its group's head (its threads' repositories), and a filter over the list — a chip per repository the person's threads are about, the most recently active first, and 저장소 없이 — narrows it to one repository's threads (none: those about no repository); every read offers every repository, so a filter takes no choice away, and the open thread stays open whatever its repositories.
  An issue, PR or review thread is about the repository of its key and is placed in a group by its key — the issue it names, the issues its PR resolves — with no claude. A conversation is about the repositories its setup picked, as the setup stands when the list is read; claude names only the issue or PR it is the work of, which puts it in that issue's group — a PR quring-agent knows stands for the first issue it resolves — in the call that titles it and, while it has no group, again after each turn in which the person has spoken since — never once grouped. What claude says is kept only as far as it can be believed: an issue or PR inside the organization that the person already groups or the conversation itself wrote; anything else leaves the thread where it was.
  The person groups picked threads (⋯ → [그룹 만들기], or ⋯ → [여러 개 고르기] → [그룹으로…]), renames, dissolves (its threads stay, loose) and merges groups, and moves threads — on a PC by dragging (onto a group's head or one of its threads: into it; onto a section's head: out of any group; onto a loose thread: a new group of the two; a group's head onto another's: a merge), on a phone by the [여러 개 고르기] bar.
  A conversation the app opens about one repository that has a group of its own — daquv-core/quvi's in QUVI, daquv-core/q-play's in Q-Play, by one map — is put in that group as it opens, whatever opened it: a review request card, a step about a PR, a step's own, Main CI, a UI proposal, a conflict fix, an issue conversation; the app's earlier placements in PR Review or Auto Pipeline of a conversation whose setup's first repository has one are moved there hourly by the active slot, and an emptied group goes. About any other repository, a conversation a pipeline step opened is put in the person's group Auto Pipeline as it opens (`triggered_conversations` I8), and one a review request card or a step about a PR — a review gate step — opened, in their group PR Review (`triggered_conversations` I19, I19a); a group named Peer Review from before stays as it is.
  What the person placed is never moved by a key or by claude, and an issue group they dissolved is not made again. Merging groups is the person's alone; nothing suggests it.
  A group of only closed issues shows 닫힘 (from GitHub's issue events; a reopen clears it); folding a group, archiving it to the 보관함 at the list's end (it returns when one of its threads has new activity), and a rule that folds or archives closed groups by themselves are the person's, kept in this browser. A folded group's head keeps a dot while one of its threads waits on the person. A group no thread stands in goes.
  The list's head has one button, ＋ 새 대화; 그룹 만들기 and 여러 개 고르기 are in its ⋯ menu.
- **Why**: with a conversation per piece of work the list grew flat and one piece of work — its issue thread, PR thread, conversations — stood apart; groups hold it together — ADR g7c2qx. A conversation's repositories are picked when it starts, by the person or the trigger that starts it, so claude's guess at them could only agree or be wrong — ADR r4wq8n. A person comes back to the list for what waits on them and what still works, and a row read under the click stays put — ADR rtm6wf; the repository is the second question, which a label and a filter answer — shelves by repository put the second newest thread after a whole other shelf and drew a thread about two repositories on a shelf of its own — ADR v6kq2p; the app's own conversations are many, and the CTO reads them by repository — ADR iq4g7r.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I49a · The person pins a conversation to the top of their list
- **Applies to**: a pinned conversation and the 고정 section
- **Rule**: the person pins a conversation to the top of their list, and it stands there until they unpin it (q-play#1845).
  A pinned thread stands in 고정, a section above 나를 기다림, whatever it asks of the person — its row still shows its dot, spinner or badge (CCH-I7) — ordered among the pinned by newest activity, a tie by name. It stands there loose: out of its group's run though still in the group, so it does not draw its group into a more urgent section.
  Any thread can be pinned, 이전 대화 too, without limit.
  The pin is the person's, kept on the server, so it stands on every screen they open, and each pin or unpin tells their open screens to read the list again.
  A row's pin, beside its 휴지통 and shown the same way (on hover or focus, not where there is no hover), and the head's ⋯ menu (CCH-I33) pin and unpin; deleting a thread takes its pin, so a thread the bot brings back later does not come back pinned (CCH-I38).
- **Why**: a person who opens a dozen conversations a day loses the one they keep returning to under the newer ones; sections move by activity, so only a place the person sets holds it still — as a messenger pins a chat room.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I50 · Dictation puts text in the composer and sends only when chosen
- **Applies to**: the composer's dictation
- **Rule**: dictation puts text in the composer and sends it only when the person chose to. A recording made on the screen is written down by a Gemini model through qap, and the text goes into the composer at the caret — where it stood when the recording started, or where the person moved it meanwhile; a selection is not replaced — and the person sends it as typed text.
  The recording bar's 보내기 is the one other way: it ends the recording as 끝내기 does, waits for the whole text, then sends what the composer holds through the composer's own send, with its checks; a recording that does not become text sends nothing, and a kept recording's 다시 시도 gives a draft (ADR h7sm2q).
  A recording discarded while it runs is dropped, nothing written down.
  The recording is not stored, attached or logged, and goes nowhere but the app server → qap → the model; each call leaves one numbers-only timing line — how it ended, the model, the recording's seconds, bytes, times and token counts — with no person, text or audio (ADR dg50ar decision 9).
  The microphone shows only where this server holds a qap key; the key travels in a request header, never a URL.
  One recording runs at most 120 seconds and one call carries at most 10 MB — both arbitrary (ADR dg50ar).
  A refusal by qap itself (`X-QAP-Reject`) is this server's configuration fault: it goes to the error notice and the person is told the feature cannot be used now; a blocked, cut or empty answer fails that one recording.
  The screen waits at most 10 seconds from sending — the seconds waited against the limit and 취소 show meanwhile — and a recording that did not become text (the wait ran out, 취소, or a failure) is kept in the open screen to hear, retry or drop, the text field usable under it; nothing heard is not kept, and leaving the screen or a new recording drops it (ADR w4n8tq).
  Each try again of the same recording waits 5 seconds longer than the one before, at most 30 — 10, 15, 20, 25, 30 — on the screen and in the server's call alike; the screen says which try it is and the server caps the limit itself (ADR f9d78k).
  Unless the person turned 자동 재시도 off in 설정 (on until then), a try that the wait or the server ended is followed at once by the next, until the 30-second try has failed; 취소 is never followed (ADR but8cz).
- **Why**: claude takes no audio and the slot accounts are logins, not API keys, so writing speech down needs a credential outside the harness; keeping it to one route on the app server, outside every sandbox, and making the result text the person sends — read first by default, or sent as heard by their choice — holds the harness's rule that only a conversation turn talks to a model — ADR dg50ar, ADR h7sm2q. It is the app's one call to an LLM other than claude; `claude_agent_harness` §1's zero external credentials holds for claude's calls.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I50a · A meeting recording is kept whole and written down in segments
- **Applies to**: the composer's meeting recording (회의 기록)
- **Rule**: a meeting recording keeps the whole meeting as one recording and writes it down a segment at a time; nothing leaves the page until the person sends it.
  It starts only from the person's press, with the microphone alone or with a tab's sound picked in the browser's share window; a browser or app that gives no tab sound records the microphone alone and says so.
  While it runs, a bar above the box shows that it records, how long against its maximum, what it records, and what is written down so far, newest last; dictation waits meanwhile, and closing the page asks first.
  Each segment goes through dictation's route as one recording, with dictation's waits and tries again until the longest wait has failed (CCH-I50); a segment that does not become text is marked in the transcript as missing, and the recording still holds it.
  끝내기, or reaching the maximum, stops both recorders, waits for the segments still being written down, and attaches two files in the composer — the transcript as text (when it started, how long, what was recorded, a line saying it is a machine's hearing, then each segment's start and text) and the recording — with a draft that asks the conversation for minutes; nothing is sent until the person sends it.
  A recording over the attachment cap (CCH-I17) is offered for download from the page instead of attached. 버리기 asks first and keeps nothing.
  Segments are not stored, attached or logged beyond dictation's timing line (CCH-I50); the attached files are uploads like any other.
  The recording runs at most 3 hours (decided 2026-12-03) and is written down in 30-second segments (arbitrary) (ADR m7rk4q).
- **Why**: minutes are only as good as the recording they can be checked against, and a meeting is too long for one call — so the whole recording is kept for the person, and the text comes in pieces small enough for dictation's route and caps; the conversation writes the minutes where the gateway's decision puts them, from what the person sent — an issue of the project's repository, with the recording kept as a restricted file of filebox — ADR m7rk4q.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I51 · A conversation's right panel holds what claude did and left
- **Applies to**: a conversation's right panel
- **Rule**: a conversation's right panel holds what claude did and left, apart from the answers.
  작업 기록: a turn's to-do list as claude last wrote it with TodoWrite (done, running and waiting items, how many are done; a turn that wrote none shows the last one before it) and every step it took (CCH-I30's lines, ADR qp0184) — the latest turn's, unless an answer's line pointed at another, with a way back to the latest.
  결과물: every PR the conversation names, once each — from the head's places (CCH-I33) and the answers alike — as PR cards (CCH-I52), the result files its turns wrote (CCH-I41), and other places it points at.
  백그라운드 — a tab only while background work runs in the conversation's sandbox or while it is the open tab: a card per task, with its kind, what it is, its subagent or workflow, how long it has run, its tokens and tool calls, its last tool and the session's summary of it, each as far as the SDK said it; an agent's card opens onto its prompt, a shell's onto its last output lines. Each card stops its task after asking, saying what is lost by kind; with two or more, the tab stops them all after a confirm. Work an older sandbox image runs is named by its count, with no details and no stop here. An ended task is not kept.
  캔버스 — what the agent showed for the person to look at and point at, a tab while it holds something or is the open tab.
  파일 — find a file by its name or a word in every file of the working directory, and read it.
  The tab reads the status line's read (CCH-I40a) when it opens, on its ↻ and after a stop.
  In an answer the turn's steps are one line that opens the panel on that answer: the call running now while the turn works; once it ended, how many calls it made, files it changed and calls failed.
  From 900px, where the list as drawn, the panel's 340px and the conversation's 420px fit, the panel is a column beside the conversation, open unless the person closed it, 340px wide until the person drags its left edge wider — as far as the conversation keeps 420px — a double click putting it back; both kept in this browser (ADR vcrsr9, ADR xa2w3b); with less room it covers the messages from the right when opened — an answer's line or the head's [결과물] — and a press outside closes it, the question (CCH-I42) and the composer staying usable under it; below 900px it is a screen of its own after the conversation, and the phone's back goes back to it.
  The turn's message carries its to-do list; the tool-call history keeps none of it, as with a call's input and output (ADR qp0169).
- **Why**: a turn's tool lines came before its answer and pushed it down; the work and results are now a press away without the answer moving — ADR v6kq2p. 백그라운드 tab: background work kept a conversation on a limited account with no way to end it — ADR b7tq4k.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I52 · A PR a conversation names stands as a PR card
- **Applies to**: every PR a conversation names, in an answer and in 결과물
- **Rule**: a PR a conversation names stands as a PR card — in the answer that names it (up to three per answer, arbitrary) and in 결과물 (CCH-I51): the PR's repository and number at once, then its title, its state (열림 · 초안 · 머지됨 · 닫힘) and its CI as GitHub gives them to the person who looks — passing; failing, naming each failing check with a link to its run; running, with how many checks still run; none. A failure anywhere fails the whole even while other checks run.
  One read of a PR's state and its head commit's checks (`GET /webchat/pr-status`) is kept 30 s per person × PR; the card re-reads every 30 s while CI runs and the tab is shown, and stops once CI settles. A PR the person cannot see reads "PR 을 찾지 못했어요".
  The card stands before the read returns; nothing in the conversation waits on GitHub.
- **Why**: what a person acts on in a PR the conversation opened is whether CI failed, not how many lines changed; quring-agent handles no CI events from GitHub's webhook, so freshness comes from re-reading while CI runs, at ~0.5–0.8 s a read (measured 2026-10-18) — ADR v6kq2p.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-I53 · The chat screen has no control for remote servers or the network through the PC
- **Applies to**: a conversation's remote servers and its network through the PC
- **Rule**: neither stands on the screen — not in the composer, the model chip's menu, the chat head or a window — for any participant.
  A remote server is attached and taken off by asking the agent, and the maker confirms on the card the remote servers MCP Server raises (`remote_dirs` RD-I8, RD-C9); what is attached is asked of the agent too.
  Inside the desktop app that card has [둘러보기], which opens the app's own picker: it lists the servers, browses one's directories through the app and adds the choice to the conversation itself (RD-I13).
  The network through the PC is what the person's default chat gives a session (`app_shell` SHL-C10).
  What does not work because the desktop app is not linked is said in words by the agent, from the refusal it was given.
  A remote call shows its verdict and status (바로 실행, 앱에서 승인 기다리는 중, 승인됨, 거절됨, …) and, if it ran at once, 물어봤어야 해요; never an approval, which is the app's.
- **See**: RD-I8 · RD-C9 · SHL-C10
- **Why**: the screen holds as little as it can. A remote server is an MCP Server's matter like any other, and whose network a session's work needs is known to the one that hands the work over, so a person never has to find either before asking for the work (ADR wpdbe7). The page never lists a customer's directory and never approves a call — ADR rd7pcn, RD-I13.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirsMcp.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/EditSessionsTool.java` · `quvi-desktop/src/main/remotePicker.ts` · `quvi-web/frontend/src/session/chat/ModelPicker.tsx`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### CCH-C1 · The screen (`GET /webchat`)

- **Applies to**: `GET /webchat`, the chat screen and its composer
- **Rule**: gives the chat screen to a logged-in person. On opening, it prepares that person's space and the first greeting (CCH-I37). With the optional parameter `thread` it opens that thread (the address a push carries). The screen receives, as the composer's slash candidates, the chat command list and `/help` (UX-I21), the tails of commands moved to the console that remain in the chat only because they are conversational state (`/log stop`·`/install-test grade|close|abort` — 2026-09-22; other arguments are screen links), two of the conversation session's own commands, `/compact` and `/context` (not taken by the app — they go to the session as plain text, which answers them; a picked few, not every command the session knows), and the skill list (name and one-line description, read once at boot from the head of each skill file in the skill directory). Candidates are two-stage — while the first word is typed, command and skill candidates (both matching: split under "명령" and "스킬" headings; one matching: that one alone, no heading), and once a command is complete and its first argument is typed after a space, that command's first-argument candidates (fixed words are completed by selection, placeholders are a notice line). From the second argument on, none; skills have no argument candidates. Past the first word, a `/` after a space offers skills alone — not commands, because a command runs only as the first word (CCH-I11), while a skill named anywhere in the message runs — and a pick replaces what was typed with the skill's name (Tab or Enter picks, Enter on a finished name sends, Escape closes; a `/` inside a word or path offers nothing — decided 2026-10-01). `/help` answers with the same list as text (2026-09-21) and appends a "스킬" section if there is at least one skill (none: no section). On the phone conversation screen, the document does not scroll and the height shrinks only by the keyboard when up — it does not follow toolbar changes (2026-09-22, q-play#377). On a phone the composer's buttons are thumb-sized, the send button is an arrow, and while there is nothing to send the microphone (CCH-I50) stands in the send button's place; once there is, it stays beside it so the person can go on speaking. While a recording runs, the recording bar — discard, the time against the maximum, the voice's level across the bar's width (ADR w4n8tq), finish, and send where the composer's send button stands (ADR h7sm2q) — stands in the composer's box in place of the text and the tool row, on every screen (2026-10-18); finish has the focus, so ending it from the keyboard gives a draft; on a phone the bar's buttons are thumb-sized and, below 400px, the time drops its maximum. The screen has three widths: from 900px the list and the conversation, and the right panel (CCH-I51) beside them where the room allows and covering the messages where not; below, one screen at a time — the list, the conversation, its 작업 기록 — and back goes back one. The list draws at the width the person dragged it to (240–560px) only as far as the conversation keeps 420px, never under 240px; the dragged width is kept for when the room comes back. A new conversation's setup fills the height its messages leave (260–720px), and its sections stand as a row of tabs on top where its own width is at most 528px — the 560px conversation column less padding — as the setup sheet's and a trigger's do by theirs (ADR xa2w3b). From 900px the list can be folded away: the conversation takes its column, a button at the start of the conversation's head brings the list back, the fold is kept in this browser, the search shortcut brings a folded list back with focus in its search box; a phone has no fold (ADR vcrsr9). The composer's placeholder says what it takes: "Q-Play 에게 말하기 · / 명령 · @ 사람".
- **Why**: the phone conversation's document does not scroll so that the browser toolbar does not collapse; the other layout choices are in the cited ADRs.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C2 · Thread list (`GET /webchat/threads`)

- **Applies to**: `GET /webchat/threads`
- **Rule**: output: per thread, the id, the label (the thread title if any — CCH-I27), the short identifier (the PR name or `#번호`, telling which thread it is even after a title is attached; empty if the shape is unknown), the read time (CCH-I24 — unread if the last activity time is after it), the kind (이전 대화, conversation, PR, issue, review, other, card reply), the last activity time, the first line of the last message (a card waiting on the person through an agent tool reads as `HITL(<tool>)` — `HITL(AskUserQuestion)` — naming what stopped the turn, decided 2026-09-30; any other card with no text, "카드"), the count, and the state (`running` · `background` · `asking` (waiting on the person) · none — CCH-I46). The order is CCH-I7. Input: `cursor` (a page's `next`; none = the top), `limit` (default 30, at most 200), `open` (the thread the screen has open), `keep` (the open thread the screen keeps at the top — CCH-I49). Besides the rows: whether more follow, `next` (a position in the order of CCH-I49), the total row count, the count of unread rows after the page, and the open thread's row when the page lacks it (ADR pj6dmj). Per thread also its repositories (`shelves`, empty for none), its group (CCH-I49) and whether the person pinned it (CCH-I49a); with the page, every repository the person's threads are about, most recently active first (`repos`, an empty name for none); input `repo` narrows the list to one repository's threads (`-`: those about none); and the person's groups holding a listed thread — id, name, issues, when the last of them closed (none while any is open), the repositories of its threads, how many threads it holds (ADR g7c2qx).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C3 · Pin (`POST /webchat/thread-pin`, a row's pin or the head's ⋯ menu)

- **Applies to**: `POST /webchat/thread-pin`
- **Rule**: input: the thread and whether to pin it (anything but yes unpins). Output: what it is now. Pinning a pinned thread or unpinning an unpinned one changes nothing. Each tells that person's open screens to read the list again (CCH-I49a).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C4 · Groups (`POST /webchat/group-create` · `group-move` · `group-rename` · `group-dissolve` · `group-merge`)

- **Applies to**: `POST /webchat/group-create`, `group-move`, `group-rename`, `group-dissolve`, `group-merge`
- **Rule**: the person's changes to the list's groups (CCH-I49). Make: a name and the picked threads (blank names, and none picked, refused). Move: threads and a group, or none for out of any. Rename: a group and a name. Dissolve: a group. Merge: the group kept and the group that goes into it. Only the person's own standing groups are touched; anything else fails with a line saying to read the list again. Each change tells that person's open screens to read the list again.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C6 · Thread info (`GET /webchat/thread-info`, the thread's pencil)

- **Applies to**: `GET /webchat/thread-info`
- **Rule**: input: the thread. Output: when it started, its session (a short id and start time), and that session's sandbox: `running` with its last activity and when it stops if idle, `stopped` with when it stopped and when it is removed with its volume, or `none` (the next message makes it) — the clock the reaper keeps (idle 2 h, stopped 7 d — ADR qp0048). The screen shows it as 작업 공간.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C7 · Start state (`GET /webchat/bootstrap`)

- **Applies to**: `GET /webchat/bootstrap`
- **Rule**: output: who is here (email, display name), the CSRF header name and token to send with a POST, the slash candidates (commands, skills, every known command word), the people `@` offers (name, email, GitHub login or none — CCH-I48; empty when the roster is unreadable), and whether this server writes recordings down (CCH-I50) — with how many seconds one recording may run, how many the screen waits for its text on the first try, how many more on each retry, and the most any try waits (ADR f9d78k), whether this person's screen retries by itself (ADR but8cz), and how long one meeting may record and how long each segment is (CCH-I50a; absent from an older server, which hides 회의 기록) — or none, which hides the microphone and 회의 기록. Needs a login, like every `/webchat/*` read.
- **Why**: a front end needs them before its first call and never reads a rendered page (q-play#621).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C8 · The chat page (`GET /webchat`)

- **Applies to**: `GET /webchat`, the page's frame and island; `GET /webchat/next`
- **Rule**: the console's frame (rail, top bar, tab bar) around the chat, a React island (q-play#621): the page carries no state, and the island (`/app/assets/webchat.js` and `.css`) reads everything through the calls in this list. `GET /webchat/next`, where the island stood beside the old screen, redirects here with its `thread`.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C9 · One page of messages (`GET /webchat/messages`)

- **Applies to**: `GET /webchat/messages`
- **Rule**: input: the thread (`main` — 이전 대화 — by default), things before this time (optional), the count (optional). Output: a set of messages in ascending time order and whether there are more. A message has the name, thread id, whether it is top-level, whether it is shown in 이전 대화, the sender side (bot/person), text, card, attachment summary, creation time and edit time; a top-level message also has the reply count. A message with a progress structure comes with it (CCH-I29) — likewise in "what changed since", realtime and search.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C10 · What changed since (`GET /webchat/since`)

- **Applies to**: `GET /webchat/since`
- **Rule**: input: a time. Output: messages created or edited after it, the names of messages deleted after it, all of that person's read times per place (CCH-I24 — not filtered by time; read rows have no changed-at and are one line per thread, so small), every thread of that person that has a state now (CCH-I46 — a thread not named has none), and the server's current time. The screen uses the returned server time as the basis of its next ask and renders a message once however often it comes.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C11 · Realtime (`GET /webchat/stream`, SSE)

- **Applies to**: `GET /webchat/stream`
- **Rule**: output: creation, edit and deletion events, title events, read events, thread-gone events (CCH-I38), and placed events (a thread placed or groups changed — the list reads again, CCH-I49). Each event has a native kind (`message.created` · `message.updated` · `message.draft` · `message.deleted` · `thread.titled` · `read` · `thread.gone` · `thread.placed`; a draft is the whole message with its view replaced by the answer being written, marked `draft`, stored nowhere — CCH-I30a), the legacy type it replaces (`CREATE` · `UPDATE` · `DELETE` · `THREAD` · `READ` · `THREAD_GONE` · `THREAD_PLACED`, kept while an older screen may be open), and an id — the server's time for the event, strictly increasing on one server — sent as the SSE id. A connection sending `Last-Event-ID` first receives, from storage, the messages changed since 2 seconds before that id as edits, the deletions and every read mark, then the live events; the replay is capped like "what changed since" and may repeat what the screen has (**2 seconds is an arbitrary value**). Creation and edit carry the whole message — with its created, last-edited and last-changed times; the last-changed time moves its row in the thread list, the clock the list sorts by (CCH-I8), since an answer replacing a progress message clears the edit time — deletion only the name and the thread id, a title event only the thread id and the new title, a read event only the place and the read time, and a thread-gone event only the thread id — title, read and thread-gone events are not messages and go only to screens connected to the server where it happened (others see it on the next list read or in "what changed since"). When a message is stored, edited or deleted on either server, an open chat screen reads "what changed since" at once, through the console's live stream (`console_push` I28), whichever server holds its connection; a draft, stored nowhere, reaches only screens on the server writing it (ADR qp0152). On a read event the screen clears that place's dot and unread count without a refresh (the value never goes backwards). Past events are not re-sent, except the replay above (CCH-I9). If the connection drops, the screen asks "what changed since" and then reconnects; even while connected it asks every 20 seconds — **20 seconds is an arbitrary value** (ADR qp0022). The response carries `X-Accel-Buffering: no`, telling the proxy not to buffer it.
- **Why**: production sits behind a proxy that buffers responses before emitting them, and this response, sending small pieces over a long time, would not reach the screen until the buffer filled.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C12 · Send (`POST /webchat/send`)

- **Applies to**: `POST /webchat/send`
- **Rule**: input: the text, the thread (required — every conversation is a thread, q-play#808; `main` while 이전 대화 is open), the ids of the files already uploaded. A send naming no thread is refused, and so is one where both text and attachments are empty (an input with attachments only is accepted). Order: store the person's message → synthesize the event → handler → store the immediate reply (CCH-I13). If it starts with a slash it is a slash event, otherwise a natural-language event. Output: whether it succeeded and, if the handler answered to open a dialog, that dialog card. The bot's answer does not come in this response — it comes through realtime and "what changed since".
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C13 · Stop request (`POST /webchat/stop`, the composer's [요청 중지] button or Esc)

- **Applies to**: `POST /webchat/stop`
- **Rule**: input: the place (a thread id — `main` for 이전 대화). Output: it interrupts the claude turn running in that place (a conversation turn; a question it waits on is withdrawn) and leaves "⏹ 중단됨…" as a bot message in that place (as the old `/stop` did). The session stays and takes the next message. Pressed while the turn is accepted but not yet at the session (slot copying, sandbox startup), it reserves the cancellation so the start is skipped, with the same answer (measured 2026-09-23). A turn another app slot streams (a deploy between turn and stop) is interrupted too. If there is truly nothing running, "진행 중인 작업이 없습니다".
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C14 · The card

- **Applies to**: a message's card and the dialog a click opens
- **Rule**: a message's card, and the dialog a click opens, have one shape, ours (ADR hbm8e8): an optional title and subtitle over sections; a section is an optional heading (card text) over blocks, and is drawn with a rule above it. A block is a paragraph of card text; a list row (a small label over card text, a note under it, and one button of its own at the side); a row of buttons; a text field (one line or several; the field named `pw` is masked, and so is a secret one — one line, never prefilled, kept from the browser's autofill and empty again when its card is drawn again, a write card's typed block, `work_tools` I18); a choice (radio, checkbox, switch or dropdown, each option a label and the value it sends, optionally selected and optionally described — described options on a card are drawn as tiles, and a choice may say that picking an option is the answer at once); a date, time or date-and-time field; a divider; a picture (https, a path of this site or an inline image, optionally a link). A button opens an http(s) address, puts its text in the input, or sends its action and params with the form's values. One button per card is the lead, drawn blue: the first of the button rows, or one marked primary — never one marked plain, a row's own button, or one whose label reads as refusal, disposal, deletion, closing or cancelling. A block the screen does not draw is named under the card. A card may carry a mark — what kind of card it is — which the screen puts on it unseen, for its own guides to find it by instead of its words, which are in the reader's language (q-play#2105). A button may carry text for the chat's input instead of an address or action: pressing sends nothing and the card stays pressable — the person sends it, or changes it first; an older screen draws it as a button whose press sends an empty action, which the click refuses as a button it cannot handle.
- **Why**: a mark is read instead of a card's words because the words are in the reader's language.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C15 · Card click and dialog submission (`POST /webchat/click`)

- **Applies to**: `POST /webchat/click`
- **Rule**: input: the action (the button's action; the button parameters carry it again as `qplayAction`, and an older screen sends it only as that parameter, read as the same), the button parameters, the input values of the form on the card or of the dialog (a string, a list of strings for checkboxes — nothing chosen as a single empty value — or `{msSinceEpoch}` for a date/time), whether it is a dialog submission, and the message name and thread of the pressed card. Every card action has exactly one handler, chosen by the action alone; it gets exactly that input, plus the person's space and the full name of the card's thread (none for a top-level card), which the server fills (CCH-I12). A dialog's first open carries no form values — that is how a handler tells a first click from a submission. Output: whether it succeeded, the dialog card to open, and the line left on closing. A click whose action no handler owns — or that names none — is answered as a failure. After a successful click the screen locks the card — for a decision card answered by a button row, the whole card; for a list card with a button per row, only the button pressed. A decision card's lock is released when the server swaps that message's card; a click that opens a dialog and a failed click do not lock.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C16 · Upload (`POST /webchat/upload`)

- **Applies to**: `POST /webchat/upload`
- **Rule**: input: one file. Output: the file id, name, format and size. An empty file and one over 100MB are refused. The screen holds the id and attaches it on send. The attachment of a sent message keeps the id, name, format and size.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C17 · Dictation (`POST /webchat/transcribe`)

- **Applies to**: `POST /webchat/transcribe`
- **Rule**: input: one recording (the browser recorder's `audio/webm`, codec parameter dropped and container named to the model), and optionally which try of it this is, which sets only how long the call may take, capped at 30 seconds (CCH-I50). Output: the text heard, trimmed — empty when nothing was heard. Refused in the route's own failure shape: an empty recording, one over 10 MB (stopped while reading, before it is held whole), a server without the key ("cannot be used on this server"), a refusal by qap ("cannot be used now", with the error notice — CCH-I50), and a recording the model did not write down ("could not write it down" — the screen keeps it to retry, CCH-I50). The recording is read once and dropped; nothing is stored.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C18 · Stopping background work (`POST /webchat/background/stop`, the 백그라운드 tab's 멈추기 and 모두 멈추기)

- **Applies to**: `POST /webchat/background/stop`
- **Rule**: input: the place (a thread id), one or more task ids. Output: which were stopped, which were not live background work, and which the session failed to stop; or failed + a reason when no conversation is there, its sandbox does not answer, or its sandbox image predates this (CCH-I51). Only the person's own conversation, found as the status line finds it.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C19 · A shell task's output (`GET /webchat/background/output`)

- **Applies to**: `GET /webchat/background/output`
- **Rule**: input: the place, the task id. Output: whether its output file was found, its last lines, and whether earlier ones were left out; failed + a reason as for a stop (CCH-I51).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C20 · Viewing an image (`GET /webchat/file/{id}`)

- **Applies to**: `GET /webchat/file/{id}`
- **Rule**: input: a file id. Output: that file's bytes (the format at upload, inline). Only one's own viewable images; all else is 404 (CCH-I40).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C21 · Downloading a result file (`GET /webchat/output`)

- **Applies to**: `GET /webchat/output`, and the result chip in a message's attachment list
- **Rule**: input: the session, the path under `outputs/`, the size and the modification time from the chip. Output: that file's bytes as a download (`application/octet-stream`, attachment, `nosniff`, not cached). All else is 404 (CCH-I41). A result chip in a message's attachment list carries the kind `output`, name, session, path, size, modification time and, over the file cap, "too large"; it is added to the answer after the answer is sent, as a change.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C22 · The shape of a failure response

- **Applies to**: every `/webchat` write API
- **Rule**: write APIs answer a handling failure not as an HTTP error but as "failed + one human-readable line of reason". The wording is written as the way that works (`ui_glossary`).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C23 · The display of a slash command

- **Applies to**: the composer's text, the candidate list's command names and the bubble of the words sent
- **Rule**: while typing in the composer, in the command names in the candidate list, and in the bubble of the words I sent — in all three places, if the first word is a command the app knows, that word alone is in the brand color (2026-09-21). "Known command" includes skill words — a setup's own skills in a conversation with a setup (CCH-I40a), the `/` candidates likewise, otherwise the app's — and the MCP servers' commands the last turn had (CCH-I40a), except that skill words are not part of the server's slash determination (CCH-I11) and go out as plain-text events (§5). The composer places, above the textarea, a layer redrawing the text in the same font with the same line breaks, and makes the textarea characters transparent only when there is a command — weight and font unchanged. A `/…` that went as plain text (CCH-I11) is not colored — display and determination look at the same command list, but only the display side also knows skill words.
- **Why**: a changed character width would misalign the following text.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C24 · Ghost text in the composer

- **Applies to**: the composer while the first word being typed is a `/` and the candidate list shows
- **Rule**: the rest of the highlighted candidate — the one Tab fills, the first fillable one until ↑/↓ move the highlight — stands faint after the typed text, inside the box, when that candidate begins with what is typed (any case). A candidate found by a word inside its name, a placeholder, a finished word and anything past the first word get none. Tab fills the candidate exactly as a pick from the list does; the ghost changes nothing about the keys or the list.
- **Why**: the list says what exists, the ghost says what Tab will do — the person reads the completion where they are typing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C25 · The arrival motion and "입력 중"

- **Applies to**: the conversation's message list and the composer's "입력 중" indicator
- **Rule**: only a message that just arrived or was just sent appears rising from below, and if the person was at the bottom (within 24px of the end) the screen follows it down smoothly. Scrolled up, the screen stays put and a button above the composer takes them back to the end and resumes following — "새 메시지 ↓" once something new has arrived since, "맨 아래로 ↓" otherwise; sending my words, opening a thread and leaving "the conversation at that time" start at the end, and loading older messages keeps the place being read (**24px is an arbitrary value** — ADR qp0022 §2-45, 2026-09-30). No motion when reading past text or moving between threads. From sending my words until the bot's first reaction (a new message or a progress update) arrives in that place, a three-dot "입력 중" is shown — turned on before sending. **It is the screen's guess, not a state the server announces**, so with no reaction it turns itself off after 30 seconds (**30 seconds is an arbitrary value** — ADR qp0022). The exception is the tool list (CCH-I30), the front part of the answer: it does not turn off; while tools run the 30 seconds is re-measured on every update, and once all tools are finished (the answer is being written) 120 seconds is measured (**120 seconds is an arbitrary value** — ADR qp0022 §2-37). It is not shown for a command that opens a dialog or a failed send. Where reduced motion is configured, all motion stops.
- **Why**: "입력 중" is turned on before sending because an immediate reply is broadcast while the server handles the request and reaches the screen before the response; turning it on after the response would leave an already-arrived answer unable to turn it off (2026-09-21).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C26 · Day dividers

- **Applies to**: the open place's message list
- **Rule**: in the open place, a line carrying the date stands above the first stored message and wherever the calendar day changes between one stored message and the next; the day is the person's own (the zone the bubbles' times use — ADR u26hzw), and the line reads `2026년 10월 18일 (일)`. A pending bubble of mine and "입력 중" belong to no day and get none. Each bubble keeps its own time (ADR nyphx8).
- **Why**: without them a conversation running for days reads as one evening; the bubble's time says the hour, not the day.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C27 · Raising the read mark (`POST /webchat/read`)

- **Applies to**: `POST /webchat/read`
- **Rule**: input: the place (`main` — 이전 대화 — by default), the time of the last message read. Output: the stored read time (possibly greater than the value sent — CCH-I24). No time: refused. When to raise it (batching the sends, re-reading the list when the tab comes back) is the screen's business. What was read on another device or tab arrives through the read event (realtime) and the read times in "what changed since"; what was missed while the screen slept (tab invisible, connection dropped) is reconciled by re-reading the list on return.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C28 · Is there anything unread (`GET /webchat/unread`)

- **Applies to**: `GET /webchat/unread`
- **Rule**: Output: a single true/false — true if, in 이전 대화 or any other thread, some place has its last bot message's time after the read time. The dot on the bottom bar and the rail uses it (CCH-I22b).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C29 · Thread deletion (`POST /webchat/thread-delete`, the 휴지통 at the thread's head or on a list row, or a phone row's [삭제])

- **Applies to**: `POST /webchat/thread-delete`
- **Rule**: input: the thread id. Output: the number marked deleted. `main` deletes 이전 대화 (CCH-I38). The screen asks once before pressing (saying that it disappears only from the screen and does not stop work in progress), then closes that thread and re-reads the list. Other open screens reach the same result through the per-message deletion events and the thread-gone event (realtime); a screen that missed realtime re-reads the list on receiving the deletion list in "what changed since" (CCH-I38).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C30 · Several threads' deletion (`POST /webchat/thread-delete-many`, [삭제] on the list's [선택] bar)

- **Applies to**: `POST /webchat/thread-delete-many`
- **Rule**: input: the thread ids (a blank is skipped — never read as `main`, unlike a single delete; repeats count once). Each is deleted as a single delete does, in order. Output: the threads deleted, the number marked deleted, and the threads that failed. The screen asks once before pressing, drops the deleted threads from the list, says how many went, and keeps the failed ones picked (CCH-I38).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C31 · The places a thread header opens (`GET /webchat/thread-link`)

- **Applies to**: `GET /webchat/thread-link`
- **Rule**: input: the thread. Output: a button list (name and address), or an empty list if there is none (CCH-I33).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C32 · Search (`GET /webchat/search`)

- **Applies to**: `GET /webchat/search`
- **Rule**: input: the query, the count (optional), where the page starts (`offset`, optional — the last page's `next`). Output: `next` (where the next page starts, null after the last) and, per result, the message, that thread's name (이전 대화's name for its messages, otherwise the title or the label), the place to open (`main` if the message is shown in 이전 대화, otherwise that thread), and a 40-character excerpt around the query. The rules are CCH-I25. **40 characters is an arbitrary value** (ADR qp0022).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C33 · The screen dropping its connection

- **Applies to**: the chat screen's realtime connection and auxiliary polling while the tab is hidden
- **Rule**: the screen drops the realtime connection and the auxiliary polling once the tab has been hidden 15 seconds, and on becoming visible reconnects and fills the gap with "what changed since" — **15 seconds is an arbitrary value**.
- **Why**: a hidden tab holding the connection would make the server think the person is looking, and the push of CCH-I20 would not go out.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C34 · The composer's box

- **Applies to**: the composer on the chat screen
- **Rule**: the composer is one bordered box: at its head, when the realtime connection is lost, one line saying the connection is gone, the browser is reopening it by itself, and messages may arrive late meanwhile (the auxiliary polling keeps bringing them, later than the stream would); then the attachment and paste chips; the text; and under the text, inside the same box, the tool row — attach, the setup button and the other chips of what the next turn carries and the context ring (CCH-I40a), a small connection dot, the microphone (CCH-I50) before send (on a phone in the send button's place while there is nothing to send, as §4 "The screen" says) — amber until the stream first opens, green while it is open, red once it has been lost; the lost dot and the notice show together — and, at the row's end, one slot that holds either send or stop: stop while a turn runs in the place and there is nothing to send, send otherwise — so a message typed during a turn still goes (CCH-I42a), on a touch screen too, where the button is the only way to send. Enter, Shift+Enter, Esc, the candidates, `@`, the pastes and the files keep their rules.
- **Why**: input and tools drawn apart read as two things; a dot alone does not say what to do, and a notice outside the box is far from the typing it concerns.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C35 · The tab's title while away

- **Applies to**: the browser tab's title on the chat screen
- **Rule**: when a bot message arrives in any of the person's places (a notice has no place — CCH-I44) while they are away — the tab hidden, or the window without focus — the title is prefixed with the count of such arrivals, `(2) …`; a message the screen already showed when they left is not an arrival, and one that comes twice (the stream and "what changed since" overlap) counts once. The original title comes back the moment the tab is visible and the window focused, and the count starts over at the next leaving. No notification permission is asked.
- **Why**: an answer that lands while the person reads elsewhere is otherwise seen only on return.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C36 · Text rendering

- **Applies to**: how the chat screen draws message text and card text
- **Rule**: the screen reads message text as markdown when it carries the markdown mark and as the bot's old dialect otherwise (CCH-I36) — a code block's language name, a formula and a diagram block render the same whichever way the text came, and card text as the card's small HTML — bold, italic, underline, strike, a colour, a link and a line break — keeping only those tags. Other server and user strings, a card's titles, labels, options and button names among them, are inserted as characters only.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C37 · Configuration

- **Applies to**: the environment variables, constants and stores this subsystem reads
- **Rule**: dictation's three (CCH-I50) — qap's address (`QPLAY_QAP_URL`, default the company proxy), the virtual key (`QPLAY_QAP_GEMINI_KEY`; empty, or not a qap virtual key `qap_…` = the feature is off and the microphone hidden) and the model (`QPLAY_STT_MODEL`, default `gemini-3.8-flash`, one the key allows; a dedicated transcription model gets its own request, ADR dg50ar decision 3); recording and byte caps are constants (ADR dg50ar). Otherwise none of its own: the retention days (CCH-I26) are a constant; the upload store is `webchat-uploads` under the app's home (ADR k3v9ce). The upload route stops reading at the store cap (100MB, CCH-I17), before the file is held whole; a larger file gets the store's own refusal. The request cap in front is the edge's and the box's nginx (control-plane's), which must let a 102 MiB body through on this route — the headroom over the file cap is for the multipart headers.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-C38 · Muting by kind

- **Applies to**: the "채팅으로 받는 메시지" section of the 알림 screen (q-play#514)
- **Rule**: input: the kind name, on/off. Side effect: the muted kind names are stored comma-joined in that person's settings row, and from then on that kind's delivery point drops that person from the recipients (the gate). The screen lays out, by group, only the kinds matching that person's role, with a 7-day count per row (counted from the kind marker on stored messages; issue notifications from the 알림 screen's table) and a switch, with "끌 수 없음" for kinds that cannot be turned off. It reads and writes only the logged-in person's own.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### CCH-A1 · There is one screen in dev too
- **Applies to**: the console chat screen on the dev profile
- **Rule**: the previous dev console (a dev-only page) disappeared along with Google Chat (q-play#487). Dev verification goes through the same `/webchat`; only review card clicks are blocked in dev (CCH-I14).
- **Why**: the dev console was the consumer of the dev delivery bypass, which went with Google Chat.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A2 · A delivery to a space with no owner is silently an empty result
- **Applies to**: a delivery addressed to a space that has no owner
- **Rule**: the delivery does not fail (`chat_delivery` I2). Admin notifications go to each person's own space.
- **Why**: there is nobody to render it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A3 · An update or deletion carrying a Google Chat era name does nothing
- **Applies to**: an update or deletion whose message name is from the Google Chat era
- **Rule**: it is split by the name (CCH-I4) and does nothing. If that card is still waiting for an answer, the migration re-sent it under a new name (`chat_delivery` I10).
- **Why**: not stated.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A4 · PR threads opened in the Google Chat era continue
- **Applies to**: a PR thread opened in the Google Chat era, and a reply written on this screen to it
- **Rule**: the bot's follow-ups come under that thread name, so the id Google issued stays as the thread id, and a reply written here reaches the same thread (label: first line of the first message — CCH-I7) and is answered with the PR workspace's retirement notice. That thread's past messages on the Google side are not on this screen.
- **Why**: the bot's follow-ups come under that thread name.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A5 · A notification sent under a key piles into the thread whose id is that key
- **Applies to**: a notification always sent under a key, such as an issue notification
- **Rule**: it piles into the thread whose id is that key on this screen. Even if Google Chat had a thread with the same key, that side's past messages are not on this screen.
- **Why**: not stated.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A6 · During the transition window, another slot's messages do not arrive in realtime
- **Applies to**: messages created by another slot during the transition window; the "away" determination in the same window
- **Rule**: the auxiliary polling fills the gap. In the same window the "away" determination is also per slot, so a push can ring for a message created by another slot even while the person is looking at the screen (CCH-I9·CCH-I20).
- **Why**: not stated.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A7 · There is no thread rotation
- **Applies to**: the reply count of a thread
- **Rule**: there is no thread rotation. The limit, the count and the rotation disappeared together (q-play#487).
- **Why**: the per-thread reply limit was Google Chat's.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A8 · Two formats of text are rendered, and the stored text is not rewritten
- **Applies to**: the text of stored messages as the screen renders it
- **Rule**: a text with the markdown mark is markdown; one without is the bot's old dialect, where a single asterisk is bold, and it is converted on the screen. The text beside a card stays in the old dialect until the cards move (q-play#620).
- **Why**: rewriting stored rows would change what a person saw and could not be undone; the conversion for old rows is one function on the screen — ADR y3wm3k.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A9 · The domain returns the same immediate reply and this screen does not keep it
- **Applies to**: the immediate reply of the orchestrator conversation turn start (CCH-I13a)
- **Rule**: what that domain returns is exactly as before; only this screen's input side does not keep it.
- **Why**: not stated.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A10 · A skill word is colored but is not a command
- **Applies to**: a `/<skill>` word typed in the composer, such as `/my-work`
- **Rule**: it brings the brand color in the composer, the candidates and the bubble, but the server hands that text on as a natural-language event, because it is not in the command list (CCH-I11). claude inside the wall understands a `/<skill>` anywhere in the message as running a skill (`claude_agent_harness` I19). "It looks like a command but is not handled as one" is intended.
- **Why**: making skills app commands would create server code per skill.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A11 · Thread titles arrive late
- **Applies to**: the title of a new thread
- **Rule**: a new thread is shown for the first few seconds with the label read from the key, then changes to the title. Some never get one — those where the writing failed and no bot message came afterwards (CCH-I27).
- **Why**: not stated.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A12 · No title is written for 이전 대화
- **Applies to**: the title of 이전 대화 and of a reply thread whose root is a card
- **Rule**: its name is fixed (no title is written for 이전 대화), and a push from a plain-text question there from before q-play#808 uses that question's first line. A reply thread whose root is a card does get a title even though the card is shown in 이전 대화.
- **Why**: a reply thread whose root is a card is a thread that appears in the list.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A13 · A title longer than the instructed length may be stored
- **Applies to**: the length of a stored thread title
- **Rule**: 28 characters is the length claude is instructed to use, and a title is truncated only when over by more than eight.
- **Why**: cutting a title with an ellipsis for being one or two characters over would spoil it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A14 · Past the retention deadline, a thread disappears from its front
- **Applies to**: a thread that has run past the retention deadline
- **Rule**: deletion is per message (CCH-I26) — a thread that ran for more than 90 days keeps only its later part, and the title and read mark remain. This is a row deletion, not the marking of CCH-I8, so it does not reach an open screen as "what changed since" — it drops out on the next read. Placement in 이전 대화 is fixed at storage time (CCH-I6), so deleting the root does not move a reply.
- **Why**: not stated.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A15 · There is one "채팅" in screen wording
- **Applies to**: the word "Chat" / "채팅" in screen wording, documents and code
- **Rule**: a card going to someone else also goes to that person's chat, so nothing splits "Chat" from "채팅" (CCH-I28). `Chat` in documents and code remains only where it means the format of the text (Chat format).
- **Why**: a card going to someone else also goes to that person's chat.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A16 · The six kinds of issue notifications go to the 알림 screen, not this one
- **Applies to**: the six kinds of issue notifications (q-play#468), and what comes to this screen
- **Rule**: what comes to this screen is conversations, cards and other bot messages, and the away call (CCH-I20) passes the gate of the personal notification settings — channel selection (the former "여기서만 받기" in `console_push`) disappeared with Google Chat.
- **Why**: channel selection disappeared along with Google Chat.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A17 · There is no 배포 on the phone bottom bar
- **Applies to**: the phone bottom bar and the PC rail
- **Rule**: the phone bottom bar gave the middle position to 채팅 and 배포 went down to the top of 더보기 "내 것" (CCH-I22a). The PC rail has both.
- **Why**: the rail is not short of room.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A18 · The 채팅 tab's marker is a dot, not a number
- **Applies to**: the marker on the 채팅 tab, unlike the other tabs
- **Rule**: the 이슈 and PR tabs announce a count; 채팅 only "there is something to see" (CCH-I22b). The dot counts only what the bot sent, so it does not appear right after speaking from another device.
- **Why**: not stated.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A19 · A conversation opened from a web screen goes to the chat
- **Applies to**: a conversation opened from a web screen
- **Rule**: it goes to the chat, not staying on that screen. The thread-opening service is the card path's, and it sends the person straight to where they will receive it (CCH-I28).
- **Why**: the service that opens the thread is the same as the card path.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A20 · This screen does not re-check the room/group space gate
- **Applies to**: the space of an event synthesized from this screen's input
- **Rule**: the room/group space gate is not re-checked here; a synthesized event's space is always a DM (CCH-I12).
- **Why**: the server always fills the space of a synthesized event as a DM.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A21 · That most bot messages have no kind marker is normal
- **Applies to**: the kind marker on bot messages
- **Rule**: a kind is attached only to the kinds of "things that come unprompted" (CCH-I39). The answer to a command, a button reply, and the rejection and conflict of one's own PR have no kind and cannot be turned off — that is not an omission.
- **Why**: they are things that must reach the person (ADR qp0037 §2-6).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A22 · That the count of a muted kind is not 0 is normal
- **Applies to**: the 7-day count of a muted kind
- **Rule**: the count records what was received, not the current setting — what was received before turning off remains within the window. Messages from before the column existed have no kind and are uncounted.
- **Why**: the count records what was received, not the current setting.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A23 · A result chip can stop working while its message stays
- **Applies to**: a result chip under an answer (CCH-I41)
- **Rule**: the files live in the session's sandbox; writing the same name again in a later turn, deleting the file, or ending the session (`/clear`, the sandbox removed after `stopped-ttl`) makes the chip 404.
- **Why**: keeping a copy per turn would have been a store of its own (ADR qp0049).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A24 · Dictated text is a draft, not a message, unless the person pressed 보내기
- **Applies to**: the result of the composer's dictation
- **Rule**: the microphone's result lands in the composer; nothing is sent or stored until the person presses send (CCH-I50), and a deleted transcript leaves no trace. 보내기 on the recording bar is that press made in advance: the text goes as heard, through the same send, and a misheard sentence is corrected in the next turn. The one call to a model other than claude happens before the turn, on the app server, with a key no sandbox holds.
- **Why**: ADR h7sm2q.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A25 · A meeting recording is kept, where a dictation is not
- **Applies to**: a meeting recording, against a dictation
- **Rule**: dictation drops its recording once it is text (CCH-I50); a meeting recording attaches its recording beside the transcript. It is still the person's upload, sent by their press and going nowhere before (CCH-I50a).
- **Why**: minutes are checked against the recording and a transcript mishears (ADR m7rk4q).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A26 · A meeting recording takes a tab's sound in the browser, not in the desktop app
- **Applies to**: a meeting recording started in the desktop app
- **Rule**: this recording asks the app for no sound of other programs, so there it records the microphone alone and says so; the person opens the console in a browser to take a call's sound. The voice's record of a meeting is another thing: on the person's press the app gives it the PC's sound, and pictures of the one window the person picks (QAP-C32).
- **Why**: when this recording was made the app's main window refused every capture (ADR m7rk4q). The app now answers the voice's own two requests and no others (ADR w8r3mz).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A27 · The microphone is absent, not disabled, where the server cannot write recordings down
- **Applies to**: the composer's microphone button
- **Rule**: a box without the qap key, or a browser without a recorder, shows no button at all; a server that has the key and loses qap shows the button and answers "cannot be used now" per press (CCH-I50).
- **Why**: not stated.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A28 · Result chips arrive a moment after the answer
- **Applies to**: the result chips under an answer (CCH-I41)
- **Rule**: the answer is sent first and the chips attach as a change, so an open screen shows the text, then the chips.
- **Why**: the chips are attached as a change after the answer is sent.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A29 · The title counts only while the screen is awake
- **Applies to**: the count in the browser title
- **Rule**: hidden past 15 seconds the screen sleeps (§4 "The screen dropping its connection") and nothing arrives until it wakes, so what came in that time is not counted — it is read on return, with the person looking, and the phone was called by push meanwhile (CCH-I20). It serves the first seconds hidden and a visible but unfocused window. A small or absent count after a long absence is not a miss.
- **Why**: the screen sleeps when hidden past 15 seconds and nothing arrives until it wakes.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CCH-A30 · Stop gives way to send once something is written
- **Applies to**: the composer's stop/send slot during a turn
- **Rule**: during a turn the slot shows stop; typing a word swaps it for send, and stop is Esc (or clearing the text) until sending (CCH-I42a).
- **Why**: two buttons would be the old layout; a slot that held stop alone would leave a touch screen, where Enter breaks the line, with no way to send during a turn.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **The delivery layer, the thread name ↔ message name rule, first-message normalization, attachment formats and counts, legacy card migration, admin notification, announcement fan-out**: `chat_delivery`. This spec owns only the screen side where a delivery is stored (owner determination, storage, the name marker) and what follows.
- **Web push subscription, delivery and dead subscription cleanup**: `console_push`. This spec owns only when and with what to call (CCH-I20).
- **Which operation stands on which surface**: `ui_ux`. **The screen's skeleton and tokens**: `app_shell`. The wording of screen strings: `ui_glossary`. Visual parts: `console_components`.
- **The login gate, roles, session lifetime, CSRF**: `web_auth`.
- **The persistence of sessions, turns and anchors**: `conversation_model`. This channel's message store serves the screen and is not the SoT of conversation history (the turn record, `conversation_model`).
- **Zero-downtime deployment slots and the transition window**: the deployment runtime's.
- **The meaning of each card and slash**: the spec of the domain that sends the card or owns the slash, e.g. `error_notification`.
- **The removal of Google Chat**: decided (q-play#487, 2026-09-22; narrative in ADR qp0022). Revising the surface placement criteria is `ui_ux`.
- **The conversation sandbox, its working directory and what is mounted into it**: `claude_agent_harness`.
- **qap itself — the virtual key's allowlists, its cap, its trace, which model it reaches and how**: qap's own documentation (daquv-core/qap). This spec owns only how a recording leaves the screen and how its text comes back (CCH-I50). This spec owns only how the files the turn leaves under `outputs/` reach the person (CCH-I41).

## Appendix

### Open questions

- CCH-I40 / CCH-I40a: two rules carried the number I40 (the image attachment and the composer's tool row), so an earlier `I40` citation outside this spec may mean either. decide: read an old bare `I40` by context / name one of the two as the original I40.
