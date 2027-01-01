# qp0161. The chat is conversations — no pinned main, notices go to the 알림 screen, a thread under a card is a conversation of its own — Decision Record

> Partly superseded 2026-12-04 by [jhel78](jhel78-the-pr-of-the-month-is-removed.md): an inbox card no longer carries a link to a screen beside its buttons. The rest stands as amended.
> Partly superseded 2026-09-30: the 알림 screen's 봇 알림 section — a notice is listed with the issue notices, in one list.
> Partly superseded 2026-10-01 by [7kq2vd](7kq2vd-a-card-has-no-thread-to-talk-in.md): (9) — the thread under a card is not reached from the 알림 card; review Q&A is gone, and conflict answers and backport edits are taken in the [대화하기] conversation. The rest stands.
> 2026-09-30: #808 — main is to go entirely. First step after this record: 이전 대화 can be deleted and renamed like any conversation, its "답글 N개 보기" is gone, and a send that names no thread is refused. Converting its `READ_ONLY` session and dropping main's columns follow once this has shipped and the old slot is gone.
> 2026-09-30: #808 step 3a — 이전 대화's conversation is a `THREAD` session under the key `main`. A new one is never `READ_ONLY`; one still open from before is read and ended with it. Converting the rest (3b) needs this deployed first, because the slot it replaces must be able to read `THREAD main`.
> 2026-09-30: (9) narrowed — what stays in the chat under a card is what the person asked there and its answers. The bot's own follow-ups under an inbox card, sent outside the person's turn (a designation done, a review rejected), are notices shown under the card on the 알림 screen; a designator had got a chat thread for a card they had nothing more to say to. An executor task now runs in the context it was submitted from even after waiting in its queue, so a turn's answer is known as one under load.
> 2026-09-30: #808 — nothing new is stored in main. A bot line with no thread in a person's own turn goes to the thread the turn was taken in (a `conv-` conversation's answer no longer falls into 이전 대화), and a line written in 이전 대화 is stored under the thread id `main` rather than as a root of its own. Only inbox cards and notices are roots now.
> 2026-09-30: #808 step 3b — the open `READ_ONLY` sessions became `THREAD main` (`server/drizzle/0007`, same ids; one beside an open `THREAD main` is ended), and nothing reads `READ_ONLY` any more; ended rows stay as `/resume` history. Its partial unique index is dropped in a later deploy (`deploy_runtime.md` I12). Decided: shipped together with the code, deployed at a quiet hour — a line written in 이전 대화 during the slot switch could be answered without its context.
> 2026-10-01: #808 contraction — [ADR sgq295](sgq295-the-old-conversation-mark-runs-out-with-retention.md): the `READ_ONLY` partial unique index is dropped (`server/drizzle/0022`), and 이전 대화's rows from before #808 keep their storage mark until the retention takes them, instead of being renamed into thread `main`.
> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (vocabulary, I7, I7a, I37, I38, I43, I44) · `../spec/conversation_model.md` (I1) · `../spec/console_push.md` (I29) · `../spec/chat_delivery.md` (I19) · `../spec/code_exploration.md` · `../spec/ui_glossary.md` · `server/src/modules/webchat/{WebChatService,WebChatTurn,InboxCard,WebChatTitleService,ChatContextService}` · `server/src/modules/chat/ChatSessionService` · `server/src/modules/command/{QPlayEventService,SlashCommandService}` · `server/src/modules/console/InboxService` · `server/src/controllers/{web-chat,notifications}.controller.ts` · `server/src/db/repositories/WebChatMessageRepository` · `server/src/db/schema/web_chat_message.ts` · `contracts/src/chat.ts` · `web/src/chat/{App,threads,store}` · `web/src/notifications/Inbox.tsx` · `web/src/islands/{webchat,notifications}.tsx` · partly supersedes [qp0072](qp0072-a-conversation-per-thread.md)
> Partly superseded 2026-11-10: (8)'s link to 분기 대장 for a rubric or backport-rules proposal — there are no such cards.

## 0. Summary / TL;DR

The chat holds the conversations a person has with the agent. What the bot tells them on its own goes to the 알림
screen, and the work it asks for is done on the screen that owns it.

- **No pinned main.** What was the main timeline is one conversation in the list, **이전 대화**, ordered by activity
  like the others and listed only while it holds anything. It keeps its session and sandbox (`READ_ONLY`).
- **The chat opens on an empty new conversation** when no thread is asked for. The empty conversation says what to
  type, in place of the first greeting message (I37).
- **A new conversation joins the list once the server stored its first message**, not when the answer comes.
- **A bot message with no thread is a notice** unless it is sent in the person's own turn. A notice is shown under
  **봇 알림** on the 알림 screen and nowhere in the chat. `web_chat_message.inbox` = `NOTE`.
- **Inbox cards keep their buttons** and gain a link to the screen whose own controls do the same.
- **A thread under a card, or a notice or work thread, is a conversation of its own** when no thread handler takes
  the reply: its own `THREAD` session and sandbox, no longer the main conversation's.

## 1. Context

- **Each conversation got its own sandbox** (qp0048, qp0072), but main stayed pinned at the top as "the" conversation.
  - A person asked what main is for once every conversation has its own sandbox (2026-09-30).
  - Main also held what nobody asked for: error alerts, announcements, deploy receipts, review notices with no card
    thread, and the result of an action taken on a screen (`ShipService.startFromWeb`, a tag created from the deploy
    screen).
- **qp0157 moved only the cards that ask for work** to the 알림 screen. Every other bot message still went through the
  delivery facade to the chat: a send with no thread lands top-level in main (`WebChatService.threadIdOf`).
- **Most bot-initiated sends carry no marker.** `BotMessageKind` (qp0037) is set at about ten sites; the rest of the
  roughly fifty sites that reach a person unasked have none (measured 2026-09-30).
- **A reply under a card no handler takes went to the main conversation.** The thread handlers (review Q&A, conflict
  answer, backport edit, docmill) run first in `QPlayEventService`; what falls through went to `READ_ONLY`, so a reply
  under an error card was answered from main's context and sandbox.
- **The list waited for the answer.** A new conversation's row appeared only when the answer's title arrived. The
  screen decided "this thread is unknown" inside a React state updater, which React may run after the handler has
  returned, so the list was not read again when the question was stored.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Main | One conversation in the list, **이전 대화**, sorted by activity, listed while it holds anything; still `READ_ONLY`, still not deletable | decided 2026-09-30 ("treat it as one sandbox, one ordinary conversation") | Its session and sandbox already exist. Turning it into a `THREAD` session is a contraction migration the old slot cannot read (`deploy_runtime.md` I12) |
| (2) Opening the chat | An empty new conversation (`conv-` id made by the screen); a phone shows the list first | decided 2026-09-30 | A conversation is started on purpose |
| (3) The first greeting | No message. The empty new conversation shows the same guidance | decided 2026-09-30 | A greeting stored in main would sit in 이전 대화, which nobody opens first |
| (4) When a conversation joins the list | Once the server stored its first message | decided 2026-09-30 | A question the server never received has no row; a stored one can be switched away from and back while the sandbox starts |
| (5) What is a notice | A bot message with no thread, unless sent in that person's own turn; a message whose sending site opened a kind (qp0037) is one even in the own turn; a bot follow-up under a notice is one too. Marked `inbox = 'NOTE'` when stored, kept whatever its card becomes | decided 2026-09-30 (error alerts and server announcements to the 알림 screen) | Decided at storage, so the fifty-odd send sites need no flag and a new one is right by default |
| (6) The own turn | What `POST /webchat/send` and `/stop` start, and a press on a card that stands in the chat (`inbox` null), for as long as the work they start runs (`AsyncLocalStorage`) | arbitrary (the mechanism) | A command answered where it was typed stays in that conversation. A press on the 알림 screen is not a turn: its result is a notice there |
| (7) The 알림 screen | 처리할 것 · 처리함 · **봇 알림** (newest first, at most 50, unread ones marked). The rail's count includes the unread notices. A notice pushes like an inbox card. Leaving the screen marks read the notices it showed, by time (`web_chat_read` place `@notes`) | decided 2026-09-30 for the place; the 50 is arbitrary | Notices are read where the issue notices are |
| (8) Inbox card buttons | Kept. Beside them, a link to the screen that does the same: PR 라우팅 (admins) for `gateway_review`/`gateway_review_retry`, 배포 for `deploy_lc`, 분기 대장 for a rubric or backport-rules proposal. `error_ack` has no screen, so no link | decided 2026-09-30 ("fine; improve later if it is awkward") | The screens already do the work (`queue/review`, `request/:id/accept`, `rubric/proposal/:id/:op`); removing the buttons would need each screen checked button by button |
| (9) Threads under a card in the chat | Stay in the chat, reached from the 알림 card's 이어진 대화 보기 | decided 2026-09-30 | Review Q&A, conflict answers and backport edits are answered by typing in that thread; moving them needs a composer on the 알림 screen — a follow-up |
| (10) A reply no thread handler takes | Goes to that thread's own `THREAD` session (key = thread id, at most 64 characters, else main). Main and a reply under a plain question in main stay `READ_ONLY` | decided 2026-09-30 (option A of two; B was refusing the reply) | Every conversation has its own sandbox, and a card's context does not leak into 이전 대화 |

## 3. Alternatives

- **Keep main pinned and only move notices out.** Main would stay a special conversation with its own rules while
  every other conversation is a thread. The person's question was why main exists at all.
- **Mark notices at the send sites** (a flag or a kind at each). Fifty-odd sites, and the next one would be missed;
  qp0157 rejected the same for cards.
- **Write notices into `console_notice`** beside the issue notices. Progress messages are edited in place and some
  notices carry cards with buttons; both work by message name on `web_chat_message`, so the row stays there.
- **Take the buttons off the 알림 cards, links only.** `error_ack` has no screen, and whether the 배포 screen does
  every step a `deploy_lc` card offers was not checked.
- **Refuse a reply in a card thread no handler takes**, asking for a new conversation. Smaller, but it breaks asking
  about a card where it stands.
- **Convert main's session to `THREAD`.** A contraction of a unique index the old slot relies on (qp0072 §1).

## 4. Consequences

- **Messages stored before this deploy stay where they were.** Old alerts remain in 이전 대화.
- **During the switch the old slot stores notices in main**, and it lists a notice's follow-up thread in the chat
  until the new slot is active; it already hides `NOTE` rows from main's pages (`inbox is null`).
- **An executor that outlives a turn carries it.** Work a person's command started keeps answering in their
  conversation even much later; a job resumed after a restart does not, and its line becomes a notice.
- **More sandboxes.** Each card thread a person talks in gets its own, under qp0048's idle and removal rules.
- **Rolling back** past this change: `NOTE` rows stay hidden from main on older code (they are not null), and
  `THREAD` sessions keyed by a card thread end the same way as qp0072's.
- **A notice has no delete** on the 알림 screen yet, and the chat's search does not find notices.
