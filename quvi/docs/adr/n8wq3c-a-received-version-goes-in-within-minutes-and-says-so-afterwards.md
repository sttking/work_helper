# n8wq3c. A received version goes in within minutes, and says so afterwards — Decision Record

> Date: 2026-12-28
> Decision: a desktop app that has received a version restarts into it once none of its windows has been in front for two minutes and
>   nothing would be cut, however short the version has waited; a server being replaced holds it back only while a turn there uses this
>   PC and could not find the app again. The new version says once that it is in and what changed, and the desktop app screen says it
>   again and names what a waiting version waits for.
> Rejected: a shorter wait than four hours but still a wait — it holds a version back for no loss it prevents; a setting for the
>   times — nobody has a reason to choose them, and the app has no settings of its own; what's-new in a window or a page that opens
>   by itself — it stands in the way of the work; release notes read from the release — they are titles of pull requests, written
>   for developers, and the app would need the network to say what it is; a version beside each sentence — releases are cut by
>   themselves, so nobody knows the number while writing, and a wrong one hides the sentence.
> 관계: partially supersedes ADR a7edte (§2 (1), §2 (2))
> 영향 도메인: app_shell · remote_dirs

## 1. Context

On the day ADR a7edte went out, no version went in by itself on a PC in use: one was pressed in, the next was held first by "the
person is using this PC", then by "a server being replaced still uses this PC", and went in when the PC started again. The person
asked whether they still had to quit the app themselves, and whether anything tells them when it has updated.

- The opening "beside another program" came only after four hours, and a person who works at the PC all day has no other.
- The wait for a server being replaced looked only at whether its socket was open. A turn that does nothing on this PC kept it open.
- A restart nobody sees also leaves nobody knowing.

## 2. Decision

1. **Where the person is**: no input for ten minutes, the screen locked for a minute, **or no window of the app in front for two
   minutes**, at any time. After twenty hours also two minutes without input.
2. **Holding calls** (a7edte §2 (2)) is open from the first look on: a minute at most, fifteen minutes between two tries, and no
   running call is ended.
3. **A server being replaced** does not hold a version back. A server says in its `ready` that its turns follow the app
   (`follows`): a call made there while the app restarts, or after it linked to the other instance, is queued instead of refused, and
   the app reads the queue whichever instance it is linked to. For a server that does not say so, the app waits while a call or a
   connection of that server passed within the last five minutes. The app tells every server it is linked to that it restarts.
4. **After the restart** the app says once per version, in a notification of the PC, that it was updated and in a few words what
   changed since the version before. The sentences are in the app (`quvi-desktop/src/core/changes.ts`), written by the pull request that
   makes the change and without a version: an app tells those the version before it did not have.
   The desktop app screen shows the same while that version runs.
5. **While it waits**, the desktop app screen says what keeps the version from going in now.

## 3. Why

- **The four hours protected nothing.** What a restart could lose is on the list that holds without limit. A person in another program
  sees no difference between a version that waited an hour and one that waited four.
- **A turn is not tied to the socket it began with.** A call is a row both instances read, and a connection opens through the other
  instance (ADR rd7pcn, SHL-C20). What was missing was only that the old instance refused a call when the app was not linked to it.
- **A notification, not a window**: it can be missed without loss because the screen keeps it.

## 4. Consequences

- **`app_shell.md`** — SHL-C16: the one row, the server being replaced, the notice and the reason on the screen.
- **`remote_dirs.md`** — RD-I10: an app linked to the other instance counts as linked.
- A call made on the old instance after the app came back on the new one is read within thirty seconds, not at once: the old one has
  no link to say it over. It lasts as long as the turns that were running at the deploy.
- A Tier-1 box asks its step-up again at the conversation's next call after such a restart, as before; the person is at the PC.

## 5. Intended asymmetries / exceptions

- macOS still goes in by the press or the quit only (ADR vk3t9e §2 (6)); it says what changed as Windows does.
- An app from before this decision goes into the first version that has it by the old rule, and that version tells of itself only
  when the app put it in, not when it was installed by hand.
- Text not sent, a terminal, a transfer, a secret value, sound and a voice conversation hold a version back as before.

## Appendix

### Changelog
- **2026-12-28** — Written. The same day: sentences without a version, and a check every five minutes (it was an hour).
