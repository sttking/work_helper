# w8r3mz. The voice writes a meeting down in pieces, and the agent makes the minutes — Decision Record

> Date: 2026-12-29
> Decision: Recording a meeting is a state of the voice. The microphone's sound goes in pieces to the dictation model, the words into the
>   conversation, and at the end the agent drafts the minutes from them by its skills.
> Rejected: a screen for recording meetings — a second thing that listens; the realtime model hearing the whole meeting — it bills the talk
>   so far again at each turn, moves its connection every ten minutes and is made to answer; keeping the sound — a voice is more sensitive
>   than its words, and nobody has asked for it yet
> Affects: `../spec/quvi_app.md` (QAP-C32, QAP-C34) · `../spec/console_chat.md` (CCH-A26)

## 1. Context

People want minutes of their meetings, and the voice already hears a room well. q-play recorded meetings on a screen of its own and kept the
sound to check misheard words.

## 2. Decision

- **A microphone of its own.** The meeting does not hang on the voice's connection: that may end, be moved or be turned off.
- **One after the other.** A piece that fails holds the later ones up, so the record is in order, and none is dropped silently. One that
  goes on failing while a later one is written down is marked as missing, so that it does not take the rest of the meeting along.
- **No long silence in a piece, and written down as it was said.** Cut only after 15 seconds, a piece held the end of one person's turn, a silence and
  the beginning of the next one's. `gemini-transcribe-1` then left out one side of the silence without a sign: in made-up meetings played
  on a test server whole answers were gone, a deadline among them. The same sentences came through whole when each was a piece of its own.
  But a piece that begins with two people speaking at once loses one of them, while with speech before it in the piece both were written
  down in four of five tries. So a silence longer than 0.7 seconds is shortened to that, and the next words stay with those before. Two
  made-up meetings played with such short pauses came through with nothing missing but the sentence that a piece began with.
  Its `SMART` mode, which dictation keeps, resolves what it takes for a correction, and can make one date of two.
- **Asked once.** For two who speak at once each piece was given to the model a second time, in `SMART`, and a sentence only that text had
  stood beside the words. That doubled the price of a meeting. Once silences were shortened it brought nothing: of nine sentences spoken
  over another one, played on a test server, the verbatim text had five and the tidied one added none.
- **What sounded and has no words is marked.** The model gives no sign of what it leaves out, so the page compares how long a piece sounded
  with how much was written. A noisy room gets marks that hide nothing; a lost deadline without a mark is worse.
- **The page remembers where, not what.** The browser keeps the ids of the rows the words stand in, and no words.
- **The PC's sound beside the microphone, not a bot in the call.** One way holds for every program a call may be in, and nobody has to let a
  guest in. The desktop app answers the page's own request to capture with the system's sound and a picture of the page itself, so that no
  leave to record the screen is asked for. Two streams tell the two sides apart, which one mixed stream could not.
- **Pictures of what turned, not a video.** Words such as "this figure here" need what was on the screen, and that is a few dozen pictures an
  hour. A video would hold the sound and the faces too, is hundreds of megabytes, and no agent reads it as it is.
- **The desktop app gives its console page a capture, which m7rk4q had left refused.** Most calls are in a program and not in a browser's tab,
  and there neither the others' words nor the shared page could be had. It gives the PC's sound, or one window picked from the app's own menu,
  each on a press, to the console's top page alone, and never a whole screen.
- **Asked for in the chat, it begins with one press on the agent's card.** The server can open no microphone, so the approval goes back as a word to
  the pages, and only the one that remembers the press on that very card acts on it. A token that any page could take up, or a mark on the
  card that a page reads when it is drawn, would open a second tab, or one loaded anew an hour later.
- **Begun by a button too, and then without a sound.** Asking for it aloud, and the voice saying that it is written down, both break into a
  meeting that has begun. That sentence was there so that the room knows. A button that says nothing leaves this to the person, so the
  panel asks them to tell the others and gives them a notice for the call's chat. Whether they did is not known to the product.
- **The company's way stands in a skill.** The product hands over a file and the person's own words on what it is for.

## 3. Why

By the published prices of December 2026 an hour of sound costs about 0.19 US dollars with the dictation model. The realtime model takes
0.30 for hearing it once, before the repeated billing of what it has heard.

## 4. Consequences

- **`quvi_app.md`** — QAP-C32 is new, and so is QAP-C34, by which QAP-C30 no longer calls the logo and the key the only press.
- **`console_chat.md`** — CCH-A26 no longer says that the app refuses every capture.
- **What is lost without the sound.** A misheard name or figure cannot be listened to again. The agent is told so and lists what is unclear
  as things to check.

## 5. Intended asymmetries / exceptions

- Less than a second of sound that comes back without words is not marked: a cough and a cup are as long. A short "yes" can be lost so.
- Words the text lacks in a piece whose other words are many are not noticed. Word timestamps would show them, and telling the speakers
  apart might keep both of two who speak at once; they are not used, since
  the route through the deployment's own relay has not been seen to take them.
- Two who speak at once: one of them can be lost without a mark, most often at the very beginning of a piece, as can a sentence that begins after four seconds of
  silence, when the piece has been given away.
- A silence in dictation is not shortened. The person reads what was written there before it goes anywhere.
- The voice's name is heard late in a meeting, up to a piece's length and its writing; a press is answered at once.
- Words said to the voice with the button stand twice: in the talk with the voice, and in the record of the room.

## Appendix

### Changelog
- **2026-12-29** — Written.
- **2026-12-29** — Cut at every pause, written down verbatim, and marks for what sounded without words.
- **2026-12-29** — Begun from the chat by one press on the agent's card.
- **2026-12-29** — Asked for a tidied text too, for those who speak at once.
- **2026-12-29** — Silences shortened in place of a cut at every pause.
- **2026-12-29** — No longer asked for a tidied text.
- **2026-12-31** — Begun by a button too, without a sound.
