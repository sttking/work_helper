# a7edte. A received version goes in within a day while agents keep using the PC — Decision Record

> ⚠️ **Partially superseded by ADR [n8wq3c](n8wq3c-a-received-version-goes-in-within-minutes-and-says-so-afterwards.md)** (2026-12-28) — §2 (1) and §2 (2): the app out of the person's sight for two minutes is enough at any time, and calls may be held from the first look on. The rest holds: no running call is ended, the queue, the start, the telling after twenty hours.

> Date: 2026-12-28
> Decision: a desktop app that has received a version looks for wider and wider openings as the version waits — a locked screen at
>   once, the app out of the person's sight after four hours, a short pause after twenty — and leaves new PC calls on the server's
>   queue for a minute so that a restart fits between two of them. What a restart would lose still holds it back without limit, and
>   the person's agent then says so once.
> Rejected: cutting a running call after some time — its command would end half done; a dialog or a countdown — the person puts it
>   off (ADR vk3t9e); keeping calls, terminals and connections alive over the restart — they live in the process that is replaced;
>   installing silently while the app runs — on Windows the files of a running app cannot be replaced.
> 관계: partially supersedes ADR vk3t9e (§2 (1), §2 (5), §3 "Away, not idle in the app")
> 영향 도메인: app_shell · remote_dirs

## 1. Context

A person whose conversations work through their PC all day stayed on a version three releases old. The rule of ADR vk3t9e waits for
ten minutes without input **and** no call open at the same look. In a test that plays such a day against that rule, an app that gets
a call every four minutes never installs, though the person is away for an hour; one that gets a call every twenty minutes does.
Which of the listed things held the real PC back is not known: its log had not reached the server.

## 2. Decision

1. **Where the person is** decides how wide the opening may be:

   | The version has waited | It may go in when |
   |---|---|
   | any time | no input for ten minutes, or the screen locked for a minute |
   | four hours | also when no window of the app has been in front for two minutes |
   | twenty hours | also after two minutes without input |

   The wait is counted from the first version received that is not in yet: a newer one does not start it again.
2. **Holding calls.** From the second row on, and in the first after twenty hours, the app takes no new call for up to a minute. A
   call waits on the server's queue anyway and is taken after the restart. Calls that do not end in that minute are long ones: the
   app takes calls again and tries fifteen minutes later. No running call is ended.
3. **The server waits for an app that said it restarts**, for three minutes: a call made meanwhile is queued, not refused.
4. **At the next start.** A version received and not installed by the end of the last run is installed at the start, before any window,
   when its size and sha512 are still those of the release; once per version.
5. **What is still open after twenty hours** is told once to the person's default chat, with what holds the version back. The
   app's log says it too, so that an agent can answer why.
6. The list of what a restart would lose stays, and gets the sound a page plays and a voice conversation.

## 3. Why

- **The queue already makes a call wait.** Ten minutes of waiting is part of a call's contract, so a restart of about a minute
  between two calls is seen by nobody, while a call cut in the middle is a loss nobody can undo.
- **A person in another program loses nothing** when an app that shows nothing restarts and comes back as it was, without focus. It
  is still a restart they did not ask for, so it needs a version that has waited.
- **A locked screen says "left" sooner** than ten minutes without input.
- **The start installs** because the end of a Windows session gives an installer no time to finish, so a version that waits for
  a quit misses the one quit that happens every day.
- **Told, not forced.** A terminal or a text can be ended only by its person; what they lacked was to know of it.

## 4. Consequences

- **`app_shell.md`** — SHL-C16 carries the three rows, the holding, the start and the telling; SHL-C19 the reason in the log.
- **`remote_dirs.md`** — RD-I10 no longer refuses while an app is on its way back; RD-I8b's five minutes stop holding once a version
  has waited.
- After a restart in the second or third row a Tier-1 box asks its step-up again at the conversation's next call.

## 5. Intended asymmetries / exceptions

- macOS keeps the button and the quit as its only ways in (ADR vk3t9e §2 (6)).
- A secret value a conversation holds keeps a version out without limit (RD-I20): it is in memory only, and only its person can give it
  again.
- Apps installed before this decision go into the first version that has it by the old rule.

## Appendix

### Changelog
- **2026-12-28** — Written.
