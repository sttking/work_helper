# h4rk7w. A reaction is on a 메시지, for its whole thread, and goes with it — Decision Record

> Date: 2026-11-19
> Affects: `../spec/messages.md` (Vocabulary, I12, §4 Reading and Reacting) · `../spec/ui_glossary.md` · `server/src/db/schema/person_message.ts` · `server/drizzle/0144_message_reaction_and_custom_emoji.sql` · `server/src/db/repositories/PersonMessageRepository.ts` · `server/src/modules/messages/PersonMessageService.ts` · `server/src/controllers/messages.controller.ts` · `web/src/messages/`

## 0. Summary / TL;DR

A person of a thread can add an emoji 반응 to someone else's 메시지, as on GitHub, and everyone of the thread sees it with who
added it.
There are nine, and a 휘발 메시지 takes none. A 반응 tells only the thread's open screens, and it is deleted with its 메시지.
A 메시지 of emoji only stands large, without its bubble.

## 1. Context

- People asked for emoji in the 메시지 screen: a short "seen", "agreed" or "ha" was a whole message.
- A 메시지 shows only to its thread, lasts 7 days and leaves nothing once deleted (messages I2, I10). Anything hung on a
  메시지 must not outlive it or reach anyone outside the thread.
- A 휘발 메시지's words are shown to each recipient once (I5).

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Who adds and sees | Every person of the thread sees — 1:1 both, a group all of it. Every person but the 메시지's sender adds; the sender sees the pills on their own 메시지 and has nothing to react with there | decided 2026-11-19 | It is the thread's talk, as the 메시지 is; a reaction answers someone else's words |
| (2) The set | 👍 👎 😄 😭 😲 🤔 ❤️ 🎉 ✅, in that order; each person each one at most once | decided 2026-11-19 (GitHub's eight: 👀 → ✅, 😕 → 😭, 😲·🤔 added, 🚀 dropped) | GitHub's set is the familiar one; the changes are what people here say |
| (3) What is stored | One row per (메시지, person, 반응): the 반응's name, not its glyph, and when | decided 2026-11-19 | A name stays the same whatever the font; the screen draws the glyph |
| (4) What may take one | A sent 메시지 shown in the thread. Not a 휘발 메시지, not a 예약 not yet sent | decided 2026-11-19 | A 휘발 메시지 is read once, and a 반응 would stay on screen beside it |
| (5) When it goes | With its 메시지: deleted at once when the 메시지 is taken back, and by the row's deletion after 7 days | decided 2026-11-19 | I2, I10 — nothing outlives the 메시지 |
| (6) Who is told | The thread's open screens re-read; no push, no toast, no unread count, no log line and no audit record | decided 2026-11-19 | It is not something to wait for, and only the 휘발 메시지 is audited |
| (7) The screen | A pill per 반응 under the bubble with its count, mine marked; its title names who added it, and a click adds or takes off mine. The nine are picked from the menu of someone else's bubble: a tinted strip, a divider, then [↩ 답글], one row and one height. The menu opens from a ⋯ shown on hover, a right click, or a long press; a touch screen shows no ⋯ (my vanishing message keeps it, having no long press). The menu stands above the row, so it does not run off a phone's edge. My own bubble's menu has no strip | decided 2026-11-19 (mock HTML, four options) | Set apart, the strip reads as something put on the 메시지 rather than one more action; one click, where a [반응 ›] item takes two |
| (8) A 메시지 of emoji only | Its words are 1 to 3 emoji and spaces (an emoji joined of several counts as one), with no quote and no file: it stands without its bubble, larger (sizes in [ADR r7emq2](r7emq2-custom-emoji-are-one-shared-set-named-in-the-words.md) (8)). Anything else stays as it was | decided 2026-11-20 (Slack's jumbomoji, 23 → 3); the size arbitrary | A short "👍" answers as a reaction does, and reads as one at a glance |

## 3. Alternatives

- **Free emoji (any character).** More to say, but a free field needs a length cap and a check of what a character is,
  and the pills of a thread stop lining up. Not chosen; the set can grow by a code change.
- **Only the asker's own reactions, as a private note.** Not what a shared thread wants. Not chosen.
- **A count of reactions on the [메시지] row or a push.** A reaction is not something one waits for. Not chosen.

## 4. Consequences

- A sticker (an image such as "넵") and an emoji button in the composer are not part of this — the system's own emoji
  picker (Windows `Win + .`, macOS `Ctrl + Cmd + Space`, a phone's keyboard) already puts emoji into the words.
- Not looked at in a running app: the menu on a real device. It is tested against the events a browser sends.
