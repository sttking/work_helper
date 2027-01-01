# sgq295. 이전 대화's storage mark runs out with the retention, its rows are not rewritten — Decision Record

> Date: 2026-10-01
> Affects: `../spec/console_chat.md` (vocabulary, I6, I7, I24, I38, contracts) · `../spec/conversation_model.md` (I1, contraction asymmetry) · `../spec/chat_delivery.md` (vocabulary, I7) · `server/src/db/repositories/WebChatMessageRepository` · `server/src/db/schema/{web_chat_message,chat_session}.ts` · `server/drizzle/0022` · answers the open question of #808

## 0. Summary / TL;DR

- **The rows 이전 대화 holds from before #808 are not renamed into one thread.** They keep the mark that was set when
  they were stored, and that mark is read in one place only. When the retention has taken them, the mark goes and
  이전 대화 is read by its thread id `main` alone.
- **The `READ_ONLY` session kind is retired.** Its partial unique index is dropped and the kind column defaults to a
  thread. Ended `READ_ONLY` rows stay as `/resume` history.

## 1. Context

- **#808 removes main.** By 2026-09-30, #809, #810, #819, #829 and #833 had shipped:
  - 이전 대화 became an ordinary conversation;
  - its open sessions became `THREAD main` (`drizzle/0007`);
  - nothing new is stored as a root in main.
- **#808 left one question open:** how 이전 대화's old messages are addressed once main is gone.
  - Before #808 each line written there was a root of its own, so its thread id is its own id.
  - Domains hold those message names as card handles, so the names cannot be rewritten into one thread id.
  - The only thing that gathers these rows into 이전 대화 is the mark set when they were stored.
- **That mark also does other work today.**
  - It keeps a root of its own (an inbox card or a notice) out of the chat's thread list.
  - An old slot serving through a switch reads it the same way.
  - So new rows cannot stop carrying it while an old slot may still read them.
- **Chat messages are deleted 90 days after they are created** (`console_chat.md` I26). The deletion looks at
  nothing but the creation time, so every row from before #808 is gone 90 days after the last one was stored.
  - The last such rows were stored on 2026-09-30, while the slot that predates #829 still served.
  - So they are all gone after **2026-12-30**, for retention as it is set now. This is measured from the
    setting and the deploy date; the 90 days themselves are a decision (ADR qp0022).

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The rows from before #808 | Kept as they are, gathered into 이전 대화 by their storage mark; not renamed | constraint (names held as card handles, #808) | Renaming breaks every handle that points at them. The same choice as stored Google-shaped cards (ADR hbm8e8, `console_chat.md` I47) |
| (2) Where the mark is read | One predicate in the message store; every query on 이전 대화 or on the threads outside it goes through it | arbitrary (the mechanism) | When the mark goes, one place changes |
| (3) When the mark goes | After 2026-12-30: 이전 대화 is read by thread id `main`, a root of its own is told by being an inbox card or a notice, and the column is dropped in a later deploy | measured (retention setting + deploy date) | No data migration needed. Before then, an old slot in a switch still reads the mark |
| (4) The `READ_ONLY` session kind | Its partial unique index is dropped and the kind defaults to a thread; the value stays on ended rows | constraint (`/resume` reads them) | Nothing has opened one since #819. The contraction was planned as #808's last step |

## 3. Alternatives

- **Rewrite the old rows into thread `main`.** This is one statement, but it breaks the card handles that domains
  hold by message name, and it cannot be undone. A switch's old slot would also lose them, because it reads by
  the mark.
- **Stop setting the mark on new rows now, and read 이전 대화 by "thread `main` or the mark".** The reads stay
  right on the new slot. During a switch, though, the old slot would list every new notice and inbox card as a chat
  thread, and would miss new lines written in 이전 대화. It also saves nothing: the mark goes anyway in three months.
- **Leave everything as it is until the mark goes.** The `READ_ONLY` index and the code and comments that describe
  main as a live place would have stayed. They had already misled one investigation, on 2026-10-01: a preview
  progress card was traced to "main has no thread key".

## 4. Consequences

- **Until 2026-12-30, 이전 대화 is still read through the mark.** A new reader must use the one predicate rather
  than read the column itself.
- **If the retention setting changes before then, the date moves with it.** The date is creation time plus the
  retention days, not a fixed day.
- **Dropping the index is a contraction.** The slot it replaces must not open a `READ_ONLY` session, and nothing
  has opened one since #819. So it ships as its own migration (`drizzle/0022`).
