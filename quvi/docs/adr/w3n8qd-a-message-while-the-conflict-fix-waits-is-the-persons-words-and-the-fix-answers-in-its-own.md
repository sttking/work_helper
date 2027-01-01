# w3n8qd. A message while the conflict fix waits is the person's words, and the fix answers in its own — Decision Record

> Date: 2026-11-30
> Affects: `../spec/pr_gateway.md` (I27) · `../spec/app_prompt.md` (I11) · `prompts/gateway.conflict-fix.user.md` · `server/src/modules/gateway/GatewayConflictFixService.ts` · `server/src/modules/pr/PrEditService.ts` · `server/src/modules/command/QPlayEventService.ts`

## 0. Summary / TL;DR

While the automatic conflict fix waits on its intent question, a person's next message in that place is no longer
taken as "the answer". The message goes to the claude session that is resolving, as the person's words. That claude
decides what it is:

- **A decision**: it resolves, and the fix goes on to the [적용/폐기] card, as before.
- **Anything else** (a question back, a doubt): it answers in its own words, starting its answer with `REPLY: `. The
  fix posts those words and keeps waiting on the same question with the same deadline.

The thread no longer gets the fix's fixed frames for that turn: no "going on with your answer", no "conflict fix
resumed" progress message, and no list of the commands the turn ran. The resolver's task also tells it to follow a
rule of the repository where one settles the choice, and to name the choice for the reviewer instead of asking.

## 1. Context

- On 2026-11-30 a conflict fix asked, in a PR's thread, whether the PR's Liquibase changeset should move to a new
  `v3.0.26` or be added to the already-shipped `v3.0.25`. The person asked back twice ("changeset 버전 충돌?", "무슨 수정이길래
  db를 바꿔"). Each message was consumed as the answer. The fix replied at once with "✅ Going on with your answer",
  then posted "🤖 Conflict fix resumed — Resolving with your answer…", then a "🔧 Resolving the conflict" list of
  numbered shell steps. Then it asked the same question again, re-worded, and never explained it. The frames were in
  the person's 화면 언어 (English) and claude's words were Korean, mixed in one thread. In the person's words, the
  chatbot-like chatting they had worked to remove was still there.
- The cause was in the code. `tryHandleThreadAnswer` took any plain text in the waiting thread, deleted the wait and
  answered with a fixed acknowledgement. The next turn was told "Here is the person's answer to what you just asked …
  Resolve the remaining conflicts according to this answer", so the resolver had no way to say "that was not an
  answer". Its only ways out were to resolve or to ask again.
- The question itself had an answer in quvi's own rules: a new changeset never goes into an existing version
  directory. The nightly fix agents, given the same case, pick the next version and name it in the PR as the reviewer's
  call. The conflict fix asked a person what a rule already decides.
- Where the fix speaks is unchanged: the requester's PR chat when it is alive, otherwise the fix's own conversation.
  The cards and notices that a person must act on stay as the earlier decisions set them.

## 2. Decision

| # | Decision | Value | Evidence | Basis |
|---|---|---|---|---|
| 1 | A plain message in the place the fix waits in | Handed to the resolving session as the person's words, with the files left. The code does not judge whether it is an answer, and posts nothing at once | decided 2026-11-30 | Only the session that asked knows whether the words decide its question |
| 2 | The resolver's outcomes on that turn | It resolves (then the same checks and approval as before), or its answer starts with `REPLY: ` and the rest of the answer, every line, is posted as it is, or it asks a new `QUESTION: ` (a new wait, as before) | decided 2026-11-30 | A first-line marker is how the edit turn already reports a question (`QUESTION: `); the reply needs the whole answer, so the edit turn now returns it beside its first line |
| 3 | The wait after a reply | Put back exactly as it was: the same question, the same marker, the same deadline (counted from the question). The person's next message comes to the resolver the same way | decided 2026-11-30 | Talking about the question is not answering it; a reply that reset the deadline would keep a workspace alive on chat alone |
| 4 | `REPLY: ` on any other turn | Not read: only the turn that carries a person's message offers it | implementer's choice | On the first resolving turn it would read as "nothing resolved" and drop the workspace |
| 5 | The fix's fixed frames in the thread | Removed: the acknowledgement of a message, the "resumed" progress message and its "waiting for approval" line, and the resolving turn's tool-step list (on every turn, also where the fix speaks as notices). Kept: the first progress message of a fix (one message, edited in place, answering the press that started it), the question with its deadline, the [적용/폐기] card, the results and the failures | decided 2026-11-30 (the minimal set: what a person acts on stays) | The person reads the resolver's words and what they must act on. While a turn works, the thread's row already says 작업 중 (`console_chat.md` I46) |
| 6 | A choice a repository rule settles | The resolver's task says to follow the rule (its CLAUDE.md and docs; for example, a new Liquibase changeset goes in the next patch version directory, never into an existing one) and to say the choice on the first line, which the approval card shows to the reviewer. It asks only when two defensible results remain | decided 2026-11-30 | The same rule the nightly fix agents follow; a question a rule answers costs the person a round trip for nothing |
| 7 | A message whose turn cannot start (another fix job for the cycle is running) | The wait is put back and the refusal is said, as before | implementer's choice | The wait used to be deleted first and lost on that path |

## 3. Alternatives

- **Keep consuming any text as the answer.** This is the failure observed: a question back was taken as the answer,
  answered with fixed frames and followed by the same question. Rejected.
- **Route the thread to the general conversation agent while the fix waits**, and let only something like a button
  give the answer to the fix. The conversation agent does not hold the half-merged tree or the resolver's reasoning,
  so it would explain from the outside. Two agents in one thread would also have to agree on which message decides.
  An earlier decision already declined to make the conversation's agent the resolver for now. Rejected.
- **Let the code classify the message** (for example, text that ends in "?" is a question). A decision can be phrased
  as a question ("v3.0.26 으로 옮기면 되지?"), so this rule would misread both ways. Rejected.
- **A separate classifying call before the resolving turn.** One more model call for every message, made by a model
  that lacks the resolver's context. Not chosen: the resolver can make the call itself in the turn it runs anyway.
- **Keep the progress frames but word them better, or fold the tool list.** They would still be frames the person does
  not read in a conversation, and the frames themselves were the complaint. Not chosen.

## 4. Consequences

- A message in the waiting place costs one resolving turn on the workspace's session, and its reply arrives when that
  turn ends. Until then the thread shows nothing but its 작업 중 state.
- A message sent while that turn runs is not the fix's (its wait is lifted during the turn). It reaches the
  conversation's agent, as it did while a resumed fix ran.
- The fix's question message still carries its frame (heading, how to answer, deadline) in the person's 화면 언어,
  around a question in the resolver's language. Only the follow-up frames are gone.
- A long exchange does not extend the deadline. A wait that runs out is discarded and told, as before.
- An earlier decision named "the tool lines of the resolving turn" among what goes to the fix's conversation;
  those lines are no longer posted. The rest of that decision stands.
