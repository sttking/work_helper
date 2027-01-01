# m7rk4q. A meeting is recorded in the composer, written down in segments, and handed to the conversation as two files — Decision Record

⚠️ **Partially superseded by ADR [w8r3mz](w8r3mz-the-voice-writes-a-meeting-down-in-pieces-and-the-agent-makes-the-minutes.md)** (2026-12-29) — §2 item 8 and the alternative "System audio in the desktop app" of §3: the app now gives the voice's record of a meeting the sound of the PC, and pictures of the one window the person picks, each on a press. Everything else holds.

> Date: 2026-12-03
> Affects: [`../spec/console_chat.md`](../spec/console_chat.md) (I50a) · `web/src/chat/meeting.ts` · `web/src/chat/composer.tsx` ·
> `web/src/chat/texts.ts` · `web/src/chat/chat.css` · `contracts/src/chat.ts` · `server/src/config/stt.properties.ts` ·
> `server/src/controllers/web-chat.controller.ts` · `server/drizzle/0172_meeting_minutes_skill.sql` · issue #1640

## 0. Summary / TL;DR

- **회의 기록** in the composer records a whole meeting.
  - It takes the microphone, and the sound of a browser tab the person shares, for a video call.
  - It writes the meeting down every 30 seconds through dictation's route while it runs, and shows the text above the box.
- **At the end, two files are attached.** The transcript and the whole recording go into the composer with a draft that calls
  the `meeting-minutes` skill. Nothing is sent until the person sends it.
- **The skill writes the minutes where k28wt3 puts them.** The minutes are the body of a meeting issue in
  `daquv-core/projects`. The files go to filebox `restricted/`. The meeting record's `minutes_ref` points at the issue.
- **The numbers:**
  - one meeting records for at most **3 hours** (decided 2026-12-03);
  - a segment is **30 seconds** (arbitrary);
  - the recording runs at 32 kbps (arbitrary).
- **Notice to the people in the meeting** is the bar on the screen only (decided 2026-12-03).
- **Tab sound comes from the browser's share window.** The desktop app's permissions are not widened (decided 2026-12-03).

## 1. Context

- k28wt3 settled where a meeting's minutes and recording go. Today the recording and the transcript come from outside
  q-play, and someone has to remember to record.
- Dictation (I50) writes one recording of up to 120 seconds, waits at most 30 seconds for it, and keeps nothing. A
  meeting is an hour or two. Measured on daquv-core/projects#825, one meeting ran 1 hour 46 minutes.
- Transcripts mishear. daquv-core/projects#981 names a code it got wrong. So the minutes need the recording beside them.
- The chat's attachment cap is 100 MB (snx6yd). The desktop app's main window refuses screen capture (`native_apps.md` I14).

## 2. Decision

1. **Two recorders on one stream.**
   - Stream: the microphone, plus a shared tab's audio when the person asks, mixed with Web Audio.
   - The archive recorder keeps the whole meeting at 32 kbps. Three hours is about 43 MB, under the 100 MB cap.
   - The segment recorder is restarted every 30 seconds, and each cut is one dictation call.
2. **A segment is a dictation.** It uses the same route, the same caps, and the same waits and tries (w4n8tq, f9d78k).
   - A segment tries again until the 30-second try has failed, as auto-retry does (but8cz). This happens whatever the
     person's dictation setting is: a segment has nobody to press 다시 시도.
   - A segment that still fails is marked missing in the transcript. The recording keeps it.
   - The server adds nothing but the two limits in the start state.
3. **30 seconds a segment** (arbitrary).
   - Shorter would show text sooner, but each call would carry less context, and a sentence is cut more often.
   - Longer would leave the bar empty for minutes.
   - It stays well within dictation's 120 seconds and 10 MB.
4. **At most 3 hours** (decided 2026-12-03). When it is reached, the meeting ends as if 끝내기 were pressed.
5. **The end is the person's send.** 끝내기 waits for the segments still being written down, then attaches:
   - the transcript (`회의전사-YYYYMMDD-HHmm.txt`);
   - the recording (`회의녹음-…`).

   It puts a draft naming `/meeting-minutes` in the box. A recording over 100 MB is not attached; the page offers it to
   download. The draft can be edited or not sent at all.
6. **The skill is shared, seeded as a migration** (`meeting-minutes`, revision 1, like docmill's in 0052). It:
   - confirms which meeting it was;
   - finds the customer's related issues;
   - shows a draft in the shape of the existing minutes;
   - writes only after confirmation: filebox `restricted/`, the meeting issue, a link comment on each related issue, and
     `meeting_record_insert` with `minutes_ref`.
7. **Notice is the screen's bar** (decided 2026-12-03). The screen does not ask whether the attendees were told.
8. **Tab sound only in a browser** (decided 2026-12-03).
   - The app gets no `display-capture` and no system audio. There it records the microphone alone and says so.
   - A shared tab's video is never recorded. It stops with the meeting.
9. **Leaving the page** asks first while a meeting records. 버리기 asks too, and keeps nothing.

## 3. Alternatives

- **One recording sent at the end.**
  - A 90-minute file is far beyond dictation's 10 MB and 30-second wait.
  - Nothing would show while the meeting runs.
- **Streaming speech-to-text.** It would be a new wire to qap and a new kind of call. Segments reuse a route that is
  already measured and capped.
- **Keep the recording on the server while it runs.** That would be a new store with its own retention. Here the page
  holds it until the person sends it, and then it is an upload like any other.
- **System audio in the desktop app.** It would widen I14, which needs a release and its own record. Tab sharing in the
  browser covers a call held in a browser.
- **A confirmation that the attendees were told.** Not wanted (decided 2026-12-03).
- **The conversation writing the minutes on its own after the meeting.** That would be a turn the person did not start.
  The draft keeps the send theirs.

## 4. Consequences

- **The page holds the meeting while it records.**
  - A crash or a closed laptop loses it.
  - Closing the page asks first. Nothing else can keep it.
- **A meeting costs one dictation call every 30 seconds.** Two hours is about 240 calls through qap, each leaving a timing
  line (I50).
- **In the desktop app the other side of a video call is recorded only as far as it leaks into the microphone.** To take
  it, open the console in a browser.
- **The minutes still need a person.** The skill writes after confirmation, and only where the person's GitHub
  connection allows. Without filebox in the conversation's setup, the files are not uploaded and the skill says so.
