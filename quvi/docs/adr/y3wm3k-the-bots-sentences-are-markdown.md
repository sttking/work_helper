# y3wm3k. The bot's own sentences are markdown, marked on the row; old rows keep the dialect — Decision Record

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I34 · I36 · "Text rendering") · `../spec/chat_delivery.md` (I13) · `server/src/db/schema/web_chat_message.ts` (`text_format`) · `server/src/db/schema/console_notice.ts` (`body_format`) · `server/drizzle/0017_bot_text_markdown.sql` · `server/src/common/Md.ts` · `server/src/modules/webchat/WebChatService.ts` · `server/src/modules/webchat/ThreadLabels.ts` · `server/src/dto/chat/SummaryView.ts` · `web/src/chat/Markdown.tsx` (`MessageText`) · `web/src/chat/botText.ts` · `web/src/chat/threads.ts` (`plain`) · the bot's sentences across `server/src/modules/**` · #620 stage 7

## 0. Summary / TL;DR

- The bot writes its own sentences in markdown — `**bold**`, `*italic*`, `~~strike~~`, `[label](<url>)`, "- " lists —
  instead of Google Chat's dialect (`*bold*`, `_italic_`, `~strike~`, `<url|label>`, "• ").
- **The row says which format its text is in.** A bot message without a card is stored with `text_format =
  'markdown'`, a notice with `body_format = 'markdown'` (two nullable columns, expand-only), and a summary's body
  always carries `bodyFormat: "markdown"`. The screen renders a marked text as markdown and an unmarked one through
  `botText.ts` as before.
- **Stored rows are not rewritten.** `botText.ts` stays, reading old rows, the text beside a card (still the dialect
  while the cards move separately) and what a person typed.
- A value put into a bot sentence goes through one helper, `Md` (`esc`, `code`, `block`, `link`, `auto`), so a
  title, a branch, an error or a name is drawn as its characters. The escaping is narrow on purpose.
- Previews, thread titles, search snippets, a notice's headline and push bodies strip both formats.

## 1. Context

Google Chat is gone (#487); the console chat is the only surface. claude's answers already reach it as markdown, but the bot's fixed sentences — hundreds of sites — were still
written in Google Chat's dialect, and the screen converted that dialect to markdown on the fly for every text without
a markdown view (`botText.ts`, #621 stage 1). Two formats meant two renderers' worth of rules and a class of subtle
mismatches: `*x*` is bold in the dialect and italic in markdown, so a text cannot say what it is by its look.

The rows already stored (months of messages and notices) were written in the dialect and must keep rendering as they
did. Card JSON and the text beside a card belong to separate work in the same stage (#620), done at the same time.

## 2. Decision

1. **A mark on the row, set by the delivery layer.** `WebChatService` marks every bot message it stores or rewrites
   without a card (`createFromBot`/`createWithView`/`createProgress`, `updateText`, `updateView`, `answerInPlace`,
   and the sync reply of a command); a card message's text keeps what it had, and so does a dialog's closing word.
   `ConsoleNoticeService` marks every notice it stores. The mark reaches the screen as the message's `textFormat`
   and the notice row's `bodyFormat`. The sending sites do not pass anything: the whole server writes markdown now,
   so the mark follows from where the text goes.
2. **Summary bodies are markdown.** `SummaryView.Builder.body` is the one body; the separate `markdownBody` (claude's
   text, stage 5) is gone because every body is markdown now.
3. **Escaping in one helper, narrow.** `Md.esc` escapes what can start markup: `` \ ` * ~ [ ] < > | ``, an underscore
   at a word's edge (not inside `snake_case`), an entity, and the head of a line (`# `, `- `, `+ `, `1. `, `1) `, a
   rule). A mid-line `#` (`quvi#12`) and a dot in a version are left alone, so a stored text stays readable and the
   search still finds most values as typed. Safety does not depend on it — the renderer drops raw HTML and unsafe
   link schemes — it is about the message looking as it did.
4. **Stripping reads both formats.** `ThreadLabels` (server) and `plain` (screen) turn dialect and markdown links into
   their labels, drop marks, and undo backslash escapes.

## 3. Alternatives

- **Send every bot text as a markdown view** (the structure claude's answers use): no column, but the view claims
  "claude wrote this" — it brings the answer's 복사 button and the typing rules, and a card's status pill already
  replaces the view slot. Rejected.
- **Put the mark in the view JSON** of messages without a view: overloads a slot other code reads as "has a
  structure" (the bubble, the inbox, the status pill). A column says one thing. Rejected.
- **Guess the format from the text:** impossible to do right — `*x*` is valid in both with different meanings.
- **Rewrite the stored rows** with a migration: irreversible, changes what people saw, and a stored text cannot be
  parsed reliably either. Rejected; the screen conversion for old rows is one existing function.
- **Mark card messages' text too:** the text beside a card is built next to the card, which other work is changing
  at the same time; marking it here would render unconverted dialect as markdown. Left to the cards' move.
- **Escape every ASCII punctuation character** (as `botText.ts` does for its output): safest, but a stored text full
  of backslashes breaks search for branch names and versions. Rejected for the narrow set above.

## 4. Consequences

- Two formats remain readable for as long as unmarked rows exist (the retention deadline removes old messages; old
  notices go the same way). `botText.ts` goes when no unmarked text is written or kept any more.
- A sending site that forgets `Md.esc` shows a value's markup (an `_x_` in a title as italics) — cosmetic, not a
  hole. A site still written in the dialect would render `*x*` as italics; the sweep converted every site found.
- Search matches the stored text, so a value whose escaped characters are part of the query (`a*b`) is missed.
- An outbox row queued by the old slot during the switch is delivered by the new one and marked; its dialect would
  render as markdown once. Accepted (seconds of overlap, cosmetic).
