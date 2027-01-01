# w2m6tq. While GitHub's call limit holds, an app prompt call is given the last read files — Decision Record

> Date: 2026-11-11
> Affects: `../spec/app_prompt.md` · `server/src/modules/claude/AppPromptService.ts` · `server/src/modules/inbound/InboundMailService.ts` · `server/src/modules/gateway/PrGatewayService.ts` · issue #1687

## 0. Summary / TL;DR

- **While GitHub's call limit holds, `AppPromptService.render` hands back the listing it last read** instead of failing.
  A listing is the directory at one commit; its texts are the blobs read before.
- **With nothing read yet, or for a text never read, the call fails with the limit's reason, as before.** The screen's
  list (공용 컨텍스트 관리) does not take the last read: it fails with the reason, so a text that may have moved is never
  shown as current.
- **A failure that remains is not told as a missing prompt.** The mailbox's judging run waits for the next run without an
  alert, and the PR review goes to the retry with the kind it tries again (`github/unavailable`).

## 1. Context

Every call that starts a claude run reads its prompt files from GitHub first (spec `app_prompt.md` I3). The read costs one
call — the commit that last touched `prompts/` — even when nothing changed, so a limit on the App's calls (the pause on its GitHub calls) stops every job at
its first step, though the texts it needs are already in memory.

The incident (2026-11-11, #1687): the mailbox's judging run could not read `inbound.mail.user` — `GitHub HTTP 403 … 호출 한도로
쉬는 중(620초 남음)` — and told the admins, and the person who wrote the mail, that it had stopped, as it would for a prompt
file that is missing. The PR review had the same hole: it sorted a failed prompt read as `review/error`, which the retry does not
try again, so it went straight to a [재검수] card. Other jobs end in an error their starter reads (a workspace's edit turn), or
spend an attempt of the CI auto-fix.

## 2. Decision

1. `render` reads through `read(orLastRead = true)`: a `GithubHttpException` that is a call limit (`rateLimited()`), with a
   listing already held, returns that listing and logs one warning. Everything else — a permission refused, a 404, a 5xx, no
   listing yet — is thrown as before.
2. `currents()` (the screen) and a save do not take the last read.
3. The mailbox's run and the PR review do not report a limit as a missing prompt (a call limit with nothing to hand over,
   and a 5xx, still reach them): the mailbox waits for its next run without an alert; the review is classed
   `github/unavailable`, which the retry tries again with its backoff.

The staleness is bounded by the pause itself: the App's client does not send a request while GitHub says wait (1 second to 1
hour, one minute when GitHub names no time), and the first read after it ends is the current one.

## 3. Alternatives

- **Fix each caller** (skip the tick when `pausedForMs()` is set, as the merge and CI-fix scans do). Right for a scan, which has
  a tick to skip; a call that a person or a webhook started has none, and ten callers would each decide what a limit means.
- **Report nothing and keep failing.** The incident's cost: an alert and a mail to the person who wrote the mail.
- **A time-to-live on the listing** (read at most every N minutes). It would also save a call on every start, but N is a number
  nobody has measured, and it delays a saved edit for N minutes always, not only under a limit.
- **Serve the last read to the screen too.** An admin would edit on a text that may have moved; a save is laid on its base
  (I4a), so the refusal would come late and read as the admin's mistake.

## 4. Consequences

- A prompt edited while the limit holds reaches a call only after the limit ends — at most the pause (an hour at the
  longest), never longer. A call already running keeps its text as before.
- The app after a restart has no listing; a limit that holds then fails the call, which the mailbox and the review now treat as
  something to wait for.
- A text never read since the restart (a rarely used key) is not in the cache even with a listing held; its blob read hits the
  limit and fails the call the same way.
