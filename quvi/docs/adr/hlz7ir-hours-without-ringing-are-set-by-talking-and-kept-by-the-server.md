# hlz7ir. The hours without ringing are set by talking and kept by the server — Decision Record

> Date: 2026-12-25
> Decision: a person can tell the agent the daily hours in which nothing of the system rings. The server keeps them for calls, waiting
>   cards, answers and failures alike. It is the one control over being called back, it has no screen, and there is no limit until the
>   person sets one. This changes QRG-I5 and QRG-A1.
> Rejected: leaving it to the agent's memory — cards and failures ring without an agent; a settings screen or switches by kind of news —
>   QRG-I8 and QRG-I5 exclude both; ringing for what came once the hours end — a pile of rings in the morning.
> 영향 도메인: quring · sub_session · conversation_list

## 1. Context

QRG-I5 allowed no control over what calls a person back, and ADR q4vr7c left quiet hours out for that reason. The plan of issue #12496
asks for them: "do not ring at night" is to be remembered and kept, also for the cards and failures the system rings for, set by talking
and with no limit at first. **The owner of the product was told that this changes QRG-I5 and QRG-A1, and may still object.** If so, this
decision is taken back as a whole; nothing else rests on it.

## 2. Decision

1. **One preference of the person**, `quietHours`, such as `22:00-08:00 Asia/Seoul`, beside their time zone and language. An end before
   the start is the next morning. Without a zone the person's chosen time zone holds, else the product's.
2. **Set, read and cleared through `EditSettings`/`ReadSettings`, area `my-preferences`**, behind the confirmation card of every such
   write (AGH-I35). The settings endpoint of the web neither takes nor shows it, so no screen can grow a switch for it unnoticed.
3. **The server decides.** A call opened in the hours is settled as quiet at once, whoever opens it, so no screen is offered it.
   `CallPerson` answers `quietHours` and when they end. What a screen still rings for by itself, from the messages to check and the answer
   to the person's own turn, it checks against the hours the server sends with the messages to check.
4. **Only ringing stops.** Words, rows, the dot and the number on the icon come as always.
5. **Nothing rings when the hours end.** The agent is told so, and can call again if it must.
6. **What another person says in a room still rings.** The request was about the system; a sender would not see that they were held back.
7. **"Do not tell me of these" is not stored as a setting.** It is a sentence in the person's own Memory, written with the tools that exist
   for it, and the agent follows it when it decides whether to call. No new store is made.

## 3. Why

An agent can keep a promise only for what it does itself. The card that waits at three in the morning and the trigger that fails are rung
by the system, so the hours have to be known there. A kind of news is the opposite: only an agent can tell whether a message is of that
kind, and a switch would need a list of kinds that never fits.

## 4. Consequences

- **`sub_session.md`** — SBS-C12 is new; SBS-C9 has a row for the hours.
- **`quring.md`** — QRG-I5 and QRG-A1 name this one control and why it is an exception.
- **`conversation_list.md`** — CVL-I18 tells nothing in the hours.
- A failure of real weight in the night waits until the person looks. That is what they asked for; they can clear the hours by saying so.
- "Do not tell me of these" is as good as the agent's following it, and does not stop a card or a failure of the system.

## 5. Intended asymmetries / exceptions

- One daily stretch, no weekdays and no second one. Nobody has asked for more.
- A screen that was open and cut off from the server repeats the last hours it was given every 24 hours, so on the day the clocks change it
  can be an hour off until it reads again.
