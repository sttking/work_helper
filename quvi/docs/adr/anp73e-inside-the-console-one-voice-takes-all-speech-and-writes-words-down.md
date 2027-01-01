# anp73e. Inside the console one voice takes all speech, and writes words down when asked — Decision Record

> Date: 2026-12-28
> Decision: The message box and the fields of cards have no dictation of their own. Holding the voice's logo or key is speaking to the
>   voice, and letting go ends what was said. Asked to write something down, the voice puts the words into the message box or the field of
>   a card as they were said. Sending, answering and approving stay the person's press.
> Rejected: holding writes into the box, tapping calls the voice, as before — one key with two meanings, and every card needs a
>   microphone of its own; keeping the microphones beside the voice — two ways to speak that know nothing of each other; taking the
>   model's text as it is — it may sum up or leave out; taking the transcript always — it mishears words the model understood
> Affects: `../spec/quvi_app.md` (QAP-C21, QAP-C28) · `../spec/orchestrator_adapter.md` (AGH-I28) · `../spec/app_shell.md` (SHL-C27)

> Relation: supersedes [r6c2yp](r6c2yp-the-next-dictation-does-not-wait-for-the-one-before.md),
> [w4t8hv](w4t8hv-leaving-the-screen-ends-a-dictation-and-keeps-what-was-said.md) and
> [y9f3kd](y9f3kd-a-dictation-that-failed-can-be-saved-as-one-file.md); in part
> [kz7n3w](kz7n3w-a-dictation-is-as-long-as-the-person-speaks-and-is-written-down-in-pieces.md) and
> [n7c4wq](n7c4wq-words-in-the-message-box-never-answer-a-card.md).

## 1. Context

The voice came to stand on every screen with one logo and one key (QAP-C21). A tap called it and a hold dictated into the message box, so
the same key did two things, and each card kept a microphone for its own fields. The person who used it expected one.

## 2. Decision

- **One meaning.** A tap opens and closes the microphone. A hold is a sentence said to the voice, whatever the microphone was before.
- **Writing is something the voice does.** It writes into a field that says it takes spoken words. A field for a password or a key never
  says so, and is neither written to nor named to the model.
- **Nothing said is lost.** The model's text is compared with the transcript of the sound. When a stretch of what was heard is missing in
  it, the transcript is written instead.
- **Dictation into another program stays** (SHL-C27), and with it `POST /api/dictation`, the dictation model and its cap.

## 3. Why

Speech that is only written down and speech that is answered differ in what is said, not in which button is held. The voice already knows
the screen and the cards, so it can put the words where the person means.

## 4. Consequences

- **`quvi_app.md`** — QAP-C21 loses the hold that dictates; QAP-C28 is the writing.
- **`orchestrator_adapter.md`** — AGH-I28 keeps the server's side and the pieces, for the desktop app alone.
- A deployment with a dictation model and no voice model no longer takes speech in the console.
- With the microphone open, half a second of silence ends what is given to the model. Longer text is best said while holding; pauses
  otherwise make several pieces that are written one behind the other.
