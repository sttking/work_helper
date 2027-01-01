# qv7t3n. An agent conversation quotes as text, and a room by pointer — Decision Record

> Date: 2026-12-28
> Decision: answering a message of an agent conversation puts its words in the box as a `> ` quote of 200 characters at most. A reply in a room between people stores a pointer to the original, as ADR deqxa6 decided. Both are reached by the same menu and the same gestures.
> Rejected: a pointer in agent conversations too — the agent would have to be given the original's words beside it, which is the quote again; a copy in rooms too — it would outlive a message taken back (MSG-I2, MSG-I7)
> 영향 도메인: `../spec/conversation_model.md` (I30) · `../spec/messages.md` (I11, I23)

## 1. Context

Neither the agent conversations nor the rooms of quring could say which message an answer is for (#12743). ADR deqxa6 had
settled it for the messages of the q-play console, where no agent reads along.

## 2. Decision

- In an agent conversation the quote is text of the message itself. No column, no new field.
- In a room the message's row carries `reply_to_id`, and the quote is read from the original each time.
- A right click or a long press on a bubble opens the menu that copies and answers; on a touch screen a drag of the bubble
  to the right answers at once. The numbers are those of ADR deqxa6 (9).

## 3. Why

Words said to an agent are not taken back, and the agent reads only the text, so a copy there costs nothing and is what
makes the agent understand "this one". Words said to people are taken back and expire, so there a copy is the fault.

## 4. Consequences

- **`conversation_model.md`** — CNM-I30.
- **`messages.md`** — MSG-I11 says what a reply may point at when an agent is in the room, and MSG-I23 that the card shows it.
- On a touch screen the words inside a bubble can no longer be selected: the browser's own long press would take the
  gesture first. The menu copies the whole message.

## 5. Intended asymmetries / exceptions

- An agent's answer in a room can be shared but not replied to: it is not a message a person sent (MSG-I11).
- A reply that calls the agent is refused while that person's turn runs in the room. Words said then join the turn and have
  no row of their own to hold the pointer.
