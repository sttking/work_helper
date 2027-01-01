# w4tyal. A conversation a Claude limit stopped is continued on another account after a minute — Decision Record

> Date: 2026-12-03
> Affects: `../spec/claude_agent_harness.md` (I21a) · `server/src/modules/orchestrator/LimitResumeService.ts` · `server/src/db/schema/chat_session.ts` (`limit_stopped_at`)

## 0. Summary / TL;DR
When a conversation's turn ends because its Claude account hit a usage limit, or the automatic move stops its running
turn to take it off a full account, the app waits one minute and sends the conversation fixed words as its owner's. The
turn then runs on the account the session's slot resolution moves it to. Every conversation is continued this way, and
there is no count. The one minute, the absence of a cap and the reach to every conversation are the CTO's choice.

## 1. Context
The app already noticed a limit: the outage check took the account out of assignment until its reset, and the
session's next turn moved to another account and carried its transcript over. The automatic move (ADR 5kd7vh) at 100%
interrupted a running turn and moved the session the same way. In both cases nothing started that next turn. A
triggered nightly review stopped on a weekly limit and sat for seven hours, until its person typed "go on" (measured
2026-12-03).

## 2. Decision
- **When.** A conversation turn that ended on a limit, read by the same detection the outage check uses, or that the
  automatic move stopped. An overload (529), a sign-in failure or another API error is not continued.
- **What.** After **one minute** the conversation gets one more turn with fixed words: "한도로 멈춘 작업을 이어서 진행해 —
  이 대화는 다른 Claude 계정으로 옮겨졌어요." They are shown in the thread as the app's row, recorded as a question and
  run as the conversation's owner, the way a trigger's later words are (ADR tr1g8k).
- **Not sent** when something was said in the conversation after the stop, when a turn runs or a question waits there, or
  when the conversation ended or was deleted.
- **Waits** while no account other than the one that stopped can be assigned (every slot limited, signed out or
  paused), and while background work runs there, because that work keeps the next turn on the stopped account. It looks
  again at most every five minutes, or sooner when the first limit is due to end. Five minutes is arbitrary.
- **No cap.** Every stop is continued. A limited account is out of assignment, so the same account is not retried. A
  stop on an account that stays assignable (its reset time could not be read) waits rather than run there again.
- **Outlives a deploy.** The stop is written on the session (`chat_session.limit_stopped_at`). The active slot reads
  these stops every 15 seconds (arbitrary) and is the only slot that sends. A stop is settled by one conditional update,
  so two slots or two passes never continue one stop twice. A stop more than seven days old is given up (arbitrary;
  every window has reset by then).

## 3. Alternatives
- **Asking the person to type "go on".** This is what happened before: a seven-hour stall, measured on 2026-12-03,
  while every other account had room.
- **Continuing only triggered conversations.** Rejected. A person's long task stalls the same way, and that person is
  just as absent.
- **A retry cap.** Not needed. The account that stopped is out of assignment, so a continuation never meets the same
  limit. A cap would leave a long job stopped exactly when it needs a third account.
- **Reading pending continuations back from the turn records instead of a column.** This holds for a limit stop, whose
  answer is the limit's text, but not for the other two cases. A turn the automatic move stopped reads exactly like a
  person's 중지. A turn started from a card records no question at all. A column is the smallest record that covers
  every case and also gives the once-only claim.

## 4. Consequences
- A conversation can go on, on another account, without any word from a person. The app's row in the thread says it was
  continued.
- While every account is limited, nothing is sent and the conversation stays stopped until an account frees.
- A turn the session starts on its own (background work ending, or a turn handed over in a deploy's drain and answered
  by the new slot's watch) is not checked for an outage, so a limit there is not continued.
