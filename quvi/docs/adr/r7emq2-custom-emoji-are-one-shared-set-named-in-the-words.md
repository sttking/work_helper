# r7emq2. Custom emoji are one shared set, named in the words — Decision Record

> Date: 2026-11-20
> Affects: `../spec/messages.md` (Vocabulary, I12, I13, §4) · `../spec/ui_glossary.md` · `server/src/db/schema/person_message.ts` · `server/drizzle/0144_message_reaction_and_custom_emoji.sql` · `server/drizzle/0145_custom_emoji_defaults.sql` · `server/src/modules/messages/` · `server/src/controllers/messages.controller.ts` · `web/src/messages/`

## 0. Summary / TL;DR

The 메시지 screen gets 커스텀 이모지, as Slack has them: one set the whole company shares, a picture under a name, used as
`:이름:` in a 메시지's words and as a 반응. Anyone adds one; who added it deletes it, and an admin any. Six are there from the
start. Slack's rules, with Korean names allowed.

## 1. Context

- After reactions ([ADR h4rk7w](h4rk7w-a-reaction-is-on-a-message-for-its-thread-and-goes-with-it.md)) people asked for the
  company's own emoji, as they had in Google Chat's 맞춤 이모티콘 — a "넵!", a stamp, a cat.
- The standard emoji come from the system's own picker (Windows `Win + .`, macOS `Ctrl + Cmd + Space`, a phone's keyboard);
  a custom one exists nowhere but here.
- The upload store keeps a file 7 days (`console_chat.md` I17). An emoji lives until someone deletes it.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Scope | One shared set; no personal emoji | decided 2026-11-20 | Slack has none either. A personal emoji used in a 메시지 is seen by everyone anyway, and two sets need rules for a name in both |
| (2) Where it is used | In the words as `:이름:`, drawn as its picture, and as a 반응, stored as `:이름:` so it never meets a fixed reaction's name | decided 2026-11-20 | Slack's two uses |
| (3) Who adds and deletes | Anyone adds. Who added one deletes it; an admin deletes any; a built-in one only an admin | decided 2026-11-20 (Slack's rule) | — |
| (4) The picture | PNG, JPG or GIF, 512KB at most, told by its first bytes (never SVG). The screen shrinks a PNG or JPG into a 128×128 square; a GIF goes as it is so it still moves | decided 2026-11-24 (chat feedback; Slack's cap is 128KB) | An SVG can carry a script; a moving GIF passes 128KB easily, while a shrunk PNG or JPG stays far below the cap |
| (5) The name | Korean (jamo too), lowercase letters, digits, `-` and `_`, unique, kept NFC and lowercase. At most 32 | decided 2026-11-20 (Slack's rule, Korean added; 32 in #1841 review) | A name copied on a Mac arrives decomposed and must be the same name |
| (5a) How many | No cap on how many there are; an admin deletes what is not wanted | decided 2026-11-20 (#1841 review) | As Slack: the set is kept by deleting, not by a number |
| (6) Where it is kept | The picture in its row (`person_emoji`) | decided 2026-11-20 | The upload store would delete it in 7 days; a row lives until deleted |
| (7) Deleting | Removes the row only. A 메시지 or 반응 that used it keeps `:이름:` and shows that text; a 반응 of it can still be taken off | decided 2026-11-20 (Slack's rule) | Nothing holds a copy of the picture |
| (8) Large | Words of emoji alone, 1 to 3, a custom one counting as one, stand without the bubble — a standard emoji at 72px, a custom one at 96px | decided 2026-11-24 (chat feedback: 48/56px read too small) | One rule for both kinds |
| (9) The screen | The reaction menu's [+] and the composer's 😊 (beside 📎) open a searchable picker of them; typing `:` and a name offers matches; the picker's foot opens the one sheet that adds and deletes | decided 2026-11-20 (mock HTML) | The places one wants an emoji; a button under the thread list was tried and dropped as clutter |
| (10) Built in | 넵 (blue "넵!", with a margin so it does not outsize the rest), 넵2 (black "넵"), 감사 ("감사합니다"), 확인 (a stamp), 화이팅 (flame), 따봉고양이 (the "sadcat thumbsup" picture) | decided 2026-11-20 (#1841 review); the 넵 margin decided 2026-11-24 (chat feedback) | The everyday answers; the rest each person adds |

## 3. Alternatives

- **Import the company's Google Chat 맞춤 이모티콘.** The Chat API lists them (`customEmojis.list`), but the gateway holds no
  Chat scope, so it needs a scope and the Workspace admin's approval. Not done here; it can come later as a one-off import.
- **Personal emoji.** See (1). Not chosen.
- **A standard emoji grid in the composer.** The system's picker already does it. Not chosen.

## 4. Consequences

- A picture is read by name with a long cache; its address carries when it was added, so deleting a name and adding it again
  shows the new picture.
- Not looked at in a running app: the picker, the sheet and the composer's suggestions on a real device. They are tested
  against the events a browser sends; the mockup drawn with the real stylesheet was reviewed.
