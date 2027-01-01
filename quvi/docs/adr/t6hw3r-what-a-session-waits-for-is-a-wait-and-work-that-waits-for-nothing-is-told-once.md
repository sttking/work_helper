# t6hw3r. What a session waits for is a wait, and work that waits for nothing is told once — Decision Record

> Date: 2026-12-26
> Decision: `WaitFor` also takes another session, a time and the person's decision, so that whatever handed-over work waits for is one
>   kind of record; `ReadSessions` shows and filters by it; what comes of a wait registered in handed work is reported to the default
>   chat; and work that stands still with nothing recorded is told to the default chat with its result and once more after a day.
> Rejected: a "waiting for" text the session writes at its end — it would be a second record that wakes nobody and goes stale; reading
>   the wait out of the last answer with a model — it guesses, and each guess costs a call; a periodic check-in turn of the default
>   chat — a turn for every person at every interval, mostly with nothing to say; refusing to end a turn with nothing recorded — only
>   one of the three orchestrators has a place for that, and work that is over has nothing to record
> 영향 도메인: session_wait · sub_session

## 1. Context

A default chat that ran several sessions lost track of them. A session ended with "I go on when it is merged" and only its answer said
so. Where it had registered a wait, the merge did wake it, but that turn's result stayed in the session. Sessions that were simply done
stood in the list for days.

## 2. Decision

- **One record.** A wait already survives restarts, has a deadline and wakes its conversation. What was missing were the things no
  server tells. A decision is recorded and wakes nobody by itself: the words that decide it open the turn.
- **A session has ended its work when nothing runs there and it waits for nothing.** The same test serves a session that waits for
  another, the list, and the notice.
- **The result goes where the work came from.** The turn in which a wait was registered decides, so a wait the person began in a
  sub-session stays there.
- **Told at the result, and once more.** The result says what the session waits for, or that it waits for nothing, which costs no turn.
  The second notice comes once per last turn, all in one turn, and may end with nothing said.
- **The limit of turns without the person stays.** Where it holds news back in handed work the default chat is told, and its words let
  the session go on.
- **No schema change.** The new waits and notices are rows of the two tables there are.

## 3. Why

Other agent tools were looked at. OpenAI Symphony reads the tracker again after each turn instead of trusting what the agent said;
Claude Code tells the lead of a team when a member goes idle; OpenClaw drops a check-in that has nothing to say. Taken from them: the
state is read at its source, idleness is told to who handed the work over, and having nothing to say is allowed.

## 4. Consequences

- **`session_wait.md`** — SWT-I9 and SWT-I10 are new; SWT-A2 now covers only what the person began there; SWT-I6 row 3.
- **`sub_session.md`** — SBS-C13 and SBS-C14 are new; SBS-C1 row 3 carries what the session waits for.
- The hours before the second notice are a deployment setting; 0 turns it off.
- After the first deployment the default chat hears once of what has stood still until then.

## Appendix

### Changelog
- **2026-12-26** — Written.
