# hbm8e8. Cards get their own type; a card stored in Google's shape is read through one adapter — Decision Record

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` · `../spec/chat_delivery.md` · `contracts/src/chat.ts` · `server/src/modules/chat/card/` · `web/src/chat/cards.tsx`

## 0. Summary / TL;DR

A card is now our own typed value — a title over sections of blocks (text, a row, a row of buttons, a text field, a
choice, a date field, a divider, a picture), a button carrying an action and its params or a link — defined once in the
shared contract, built on the server with small typed builders, and drawn by the screen. Nothing new is written in
Google Chat's cardsV2 shape. Every card already stored in that shape stays as it is in its row and is read into the type
by **one** server-side adapter, at the places a row is read, by the old renderer's own rules; a fixture set shows a
stored card draws the same markup and its buttons send the same click. Text inside a card stays the card's small HTML,
not markdown. A click carries exactly what it carried before.

## 1. Context

#620 stage 7. After Google Chat left (#487), the console chat still spoke Google's card shape inside: some forty server
files built cards as untyped maps of cardsV2 widgets (`textParagraph`, `decoratedText`, `buttonList`, `selectionInput`,
`textInput`, `dateTimePicker`), every button carried a one-word `function` marker where Google once wanted the bot's
endpoint (`chat_delivery.md` I24 as it was), dialog answers were written as Google's action responses and unwrapped by
an adapter on the way out, and the screen's renderer interpreted Google's widget names. The contract said the card's
shape was "still Google's until cards get their own types".

Two constraints bound the change. Every card the bot ever sent is a row whose card is cardsV2 JSON, and those rows must
still draw and their buttons still work — among them inbox cards still waiting on someone. And a card must not look
different: a card's look is decided by looking at it, and this change is not a decision about looks.

## 2. Decision

- **The type** lives in `contracts/src/chat.ts`, next to the rest of the chat wire, named for what the screen draws
  (`CardText`, `CardRow`, `CardButtons`, `CardTextField`, `CardChoice`, `CardDateField`, `CardDivider`, `CardImage`),
  plus `CardUnknown` for something a stored card carried that the screen does not draw — it is named under the card, as
  before, not dropped. A dialog is a card. It holds exactly what the renderer reads; fields Google had and the renderer
  never read (`wrapText`, `horizontalAlignment`, a button's `interaction`) are not in it.
- **New cards are stored in the new shape.** No row is rewritten and there is no schema change.
- **One adapter, on the server, where a row is read** (the message as the chat and the 알림 screen read it, a notice's
  row, the inbox reader that decides from a card's buttons whether it asks for work). The wire therefore carries one
  shape, and the screen draws one shape. The adapter follows the old renderer's rules, not Google's documentation:
  which value an option sends (a dropdown option its value or nothing, any other its value or else its text), that a
  radio starts on the selected option's own value, which button leads, what a press sends.
- **Proof that it draws the same**: `contracts/fixtures/cards-v2.json` pairs eight stored-card shapes covering every
  widget and edge the renderer handled with the typed card each reads as, and with the markup the renderer *before this
  change* drew for the cardsV2 value, as a card and as a dialog (captured from that renderer on 2026-09-30). The server's
  test checks cardsV2 → typed; the web's test draws the typed card with the new renderer and compares the markup (React's
  generated ids aside). A mutation of the renderer fails it.
- **Card text stays the small HTML** (`<b> <i> <u> <s> <font color> <a href> <br>` and newlines), not markdown. Four
  builders colour secondary lines grey with `<font color>`, which markdown cannot say, and every stored card carries
  HTML, so the screen would have to render both anyway. Moving card text to markdown would change looks and needs its
  own decision (a "muted" text kind, say).
- **A click is what it was.** The screen sends the button's action as the native `action` and, as before, the params
  with the action again as `qplayAction` — a dialog's button without an action of its own keeps the action that opened
  it through that merge. Dropping the repeated key is a later change, once nothing reads a click without `action`.
- **The action marker and the Google action responses are gone.** A handler answers with its `CardResponse` directly —
  a line, a dialog, both or none.

## 3. Alternatives

- **Keep the stored and wire shape cardsV2 and only type it.** No adapter and no rollback asymmetry, but Google's
  widget names would become our contract's names for good — the opposite of what stage 7 is for.
- **Rewrite the stored rows.** One shape everywhere at once, but an irreversible edit of every card row, and during a
  blue-green switch the old slot, still serving, reads rows it cannot draw. Rejected: no migration rewrites rows.
- **The adapter on the web.** The web's test would draw a cardsV2 value directly, but the server reads cards too (the
  inbox classification, the thread list's preview), so two places would have to know Google's shape, and the wire type
  would be a union.
- **The adapter in the shared contracts package.** The server takes only types from it (it is compiled against it and
  has no runtime import path to it), so a function there would not run on the server.
- **Card text to markdown** — see §2.

## 4. Consequences

- **A rollback past this change, and the blue-green switch window, draw new cards empty.** An older build reads a card
  written in the new shape as one with no widgets: the card's box is drawn empty and the inbox reader sees no action in
  it (it stays where its inbox mark put it). On the switch a page served by the old slot shows new cards empty until it
  reloads; rolling forward again draws them. Accepted: the window is minutes and the cards are not lost.
- **The adapter's life is bounded.** Chat rows are deleted 90 days after they are written while retention is on
  (`console_chat.md` I26), so cardsV2 rows run out on their own; whether any remain is
  `SELECT count(*) FROM web_chat_message WHERE card_json LIKE '%"widgets"%'`. When that is 0 the adapter, the fixture
  set and `CardUnknown` can go.
- The dev-profile look check on `/webchat` is replaced for this change by the markup comparison above — no card's look
  changed, so there was nothing to choose.
