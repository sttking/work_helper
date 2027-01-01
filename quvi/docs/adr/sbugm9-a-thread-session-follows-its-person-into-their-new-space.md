# sbugm9. A thread session follows its person into their new space — Decision Record

> Date: 2026-11-26
> Affects: `../spec/conversation_model.md` (I1) · `server/src/modules/chat/ChatSessionService.ts` · `server/src/modules/trigger/TriggeredConversationService.ts` · `server/src/db/repositories/ChatSessionRepository.ts`

## 0. Summary / TL;DR

A conversation thread's session is found by (email, space, thread). When a person's space changes, a thread whose open
session stayed in the old space is moved to the new one the next time it is looked up there, instead of getting a second
session. A run that continues its conversation by seed does the same, and when the person already has a session in that
thread in the new space, the run's own session ends and the person's takes its seed.

## 1. Context

- On 2026-11-23 (16:26–16:38 UTC) a person's sessions moved from their Google Chat-era space (`dm/<random id>`) to the
  web space (`dm/<hash of the email>`). Sessions opened before stayed in the old space, still open.
- The Main CI watch continues its conversation by seed (`findActiveBySeed`), which ignores the space, so its turns ran
  on the old session. The person's own words in the same thread looked the session up in the new space, found none and
  opened a second one. The thread showed both, but neither session saw the other's turns: on 2026-11-26 the CI analysis
  ran on one session, and the person's "make pr" right after it on the other, which answered without it.
- Fifteen thread sessions of that person were still open in the old space when measured.

## 2. Decision

- Looking up a thread's session in a space and finding none, the open session of the same person and thread in another
  space (the newest) is moved here and used. If a session for the thread opened here meanwhile, that one is used.
- A run continuing its conversation by seed whose session is in another space than the person's current one looks the
  thread up in the current space: the session found there is the conversation. If it is another session, it takes the
  run's seed and the run's own session ends (its sandbox and canvas with it).

## 3. Alternatives

- **Drop the space from the lookup.** The partial unique index is per (email, space, thread), so two open rows can exist
  for one thread — as they do now — and the lookup would have to pick one each time.
- **Move every open session to the new space once, by a migration.** Fixes the rows that exist, not the next change of
  space, and the threads that already have two sessions still need a rule for which one stays.
- **End the run's old session and let the next red tip open a new conversation.** The person's thread would stop getting
  the runs it was made for.

## 4. Consequences

- A thread that already has two open sessions keeps the person's: the run's turns before this change stay in the ended
  one's transcript and are not merged in.
- Moving a session changes where it is found, not its thread, history or sandbox.
