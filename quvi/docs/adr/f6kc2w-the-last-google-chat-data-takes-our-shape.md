# f6kc2w. The last Google Chat data takes our shape: user keys, stored cards and five columns, in two deploys — Decision Record

> Date: 2026-11-23
> Affects: `../spec/conversation_model.md` (Chat principal, I16a) · `../spec/console_chat.md` (I23, I47) · `../spec/console_push.md` (I16, §6) · `server/src/db/entities/chat-user.ts` · `server/src/modules/chat/ConversationLogService.ts` · `server/src/modules/chat/card/{StoredCard,CardsV2Rewrite}.ts` · `server/src/modules/command/QPlayEventService.ts` (the DM gate) · `chat_space` · `console_user_pref` · ADR [hbm8e8](hbm8e8-cards-get-their-own-type.md)

## 0. Summary / TL;DR

After the chat names moved to q-play's own shape, some Google Chat data still stood in production. The following was measured on
2026-11-22 and 2026-11-23:

- **User keys.** 31 of 41 `chat_user` rows are keyed by the id Google Chat issued (`users/<digits>`). The roster's rows
  are `users/<email>`, and code merged the two kinds of row on a Chat event that no longer comes.
- **Stored cards.** 816 cards are stored in Google Chat's cardsV2 shape. Every one was written before 2026-09-30, and
  each is converted on every read.
- **Unread columns.** `chat_space.type`, `space_type` and `single_user_bot_dm` hold Google's space kinds. Only a gate
  that ignored non-DM spaces read them, and the console never sends such a space.
  `console_user_pref.web_chat` and `push_only` are switches that #487 left without a reader.

Decided:

1. **User keys.** Every person's row is keyed `users/<lower-cased email>`, the shape the roster already uses. The
   merge of a roster row into a Chat row goes.
2. **Cards.** The 816 cards are rewritten once into our shape, exactly as `fromCardsV2` has drawn them on every read.
   The conversion then goes.
3. **Columns.** The five columns and the DM gate go.
4. **Two deploys**, by the expand-only rule (`deploy_runtime.md` I12):
   - **A** rekeys the users in a migration. A job on the active slot rewrites the cards. The five columns leave the
     schema but stay in the database, because the release serving during A's migration still selects them.
   - **B** drops the five columns and removes the conversion and the job, once A is the only release running and no
     cardsV2 card is left.

## 1. Context

- **Nothing points at a user key.** No foreign key references `chat_user.name`. The app finds a person's row by email
  and hands the key it read back unchanged. The only other columns holding a Google user id are words in questions,
  answers and progress views, which stay as records. Every row has its own email.
- **Cards.** ADR hbm8e8 kept the cardsV2 rows unrewritten: some were still waiting on a person, rewriting was
  irreversible, and a slot serving through a switch could not read our shape. The third reason no longer holds, because
  every release since reads both shapes. Of the 816 cards, one is still open in the inbox. The retention that was
  expected to run the rest out (`console_chat.md` I26) keeps conversation rows.
- **Columns.** Drizzle selects every column the schema names. A column dropped in the same deploy that stops using it
  fails the old slot's reads until the swap, and the draining slot's reads for up to 30 minutes after it.

## 2. Decision

As in §0. Details:

- **The user migration** sets `name = 'users/' || lower(trim(email))` where it differs, strictly: a collision fails the
  deploy. `ChatUser.memberRowName` stays the one rule. `ConversationLogService` and `ChatUser.absorbMember` lose the
  merge.
- **`CardsV2Rewrite`** runs once per slot, on the active slot only. It walks the card rows by id. For each cardsV2 card
  it writes `JSON.stringify(fromCardsV2(card))`, only where the row still holds the text it read, so a card changed in
  between is left alone. A run that fails is tried again 10 minutes later.
- **Deploy A's migration is custom.** Its snapshot leaves the five columns out, so the schema check sees no difference.
  Deploy B's migration drops them.

## 3. Alternatives

- **Key users by the bare email.** Rejected: all 41 rows would change instead of 31, and the code that makes a row
  would change too. `users/<email>` is already the roster's shape.
- **Rewrite the cards in SQL.** Rejected: the conversion follows what the old renderer drew, rule by rule, in
  TypeScript. A second copy in SQL could draw a card differently.
- **Embed the converted cards in a migration.** Rejected: that would copy people's cards into the repository.
- **Drop the columns in deploy A.** Rejected by I12, as in §1.
- **Delete the ten spaces nobody holds.** Rejected: six are named by 11 earlier sessions, which a delete would take with
  them.

## 4. Consequences

- A cardsV2 card's original JSON is gone once rewritten. What remains is what the screen showed.
- Until deploy B, the conversion and the five database columns stay without a use.
- `chat_user.type` (`HUMAN`) and the Google-webhook shape of the event DTOs remain. They hold no Google data.
