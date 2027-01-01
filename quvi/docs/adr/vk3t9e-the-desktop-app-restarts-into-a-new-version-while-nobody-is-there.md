# vk3t9e. The desktop app restarts into a new version while nobody is there — Decision Record

> ⚠️ **Partially superseded by ADR [a7edte](a7edte-a-received-version-goes-in-within-a-day-while-agents-keep-using-the-pc.md)** (2026-12-28) — §2 (1), §2 (5) and §3 "Away, not idle in the app": ten minutes without input is only the first opening; a version that waits gets wider ones, and one not installed at the end of a run is tried once at the next start. The rest holds: no window that asks, no restart that would lose something, the sign-in carried over, macOS by the button or the quit.

> Date: 2026-12-23
> Decision: an installed desktop app that has received a new version restarts into it by itself after ten minutes without
>   input, when nothing is open that a restart would end; otherwise, and always on macOS, it waits for the person's press or quit, for as long as it takes.
> Rejected: installing only on quit — the app sits in the tray and is hardly ever quit; asking in a window — it comes up while
>   people work and is put off; a restart forced after some days — it can end a running call or lose text, for a version that
>   can wait; loading new code into the running app — the shell's main process cannot be replaced in place.
> 영향 도메인: app_shell

## 1. Context

The app received new versions by itself and then either asked in a window or waited to be quit. People who used the same way of
updating in an earlier in-house app found it a nuisance: they have no reason to quit an app that lives in the tray, so versions
stayed waiting for days (issue #12130).

## 2. Decision

1. A version received goes in by itself once the PC has had no input for **ten minutes**, the person is signed in, and nothing
   on a fixed list is open. The list is what a restart would end or lose: calls, terminals, transfers, downloads, kept
   connections, secret values, a window waiting for an answer, unsent text.
2. The question in a window is gone. A button stands in the tray and in the console while a version waits, and asks only when
   something on the list is open.
3. There is **no forced restart**, whatever the age of the version.
4. The restart carries the sign-in and the look of the app over, in one file encrypted by the PC's keychain that the next start
   deletes as it reads it. Where that encryption is not available the app does not restart by itself.
5. A version that did not go in is not tried by itself again.
6. On **macOS** the app does not restart by itself; the button and the quit are the ways in there.

## 3. Why

- **Away, not idle in the app.** The person may be reading the app's window without touching it, or working in another program
  with the app in view. No input to the whole PC for ten minutes says they left.
- **A sleep is not absence.** The systems count the time a PC slept as time without input, so the app would restart under
  the person who has just opened the lid. The count starts again at a wake.
- **Unknown counts as open.** A page that does not answer — an older server's page has no answer to give — blocks the restart.
  The cost of a wrong "nothing open" is lost text; the cost of a wrong "something open" is a button to press.
- **The sign-in must come along.** Its cookie lives only as long as the app runs. Without carrying it, each version would
  leave the app signed out, silently, with nobody there, and notifications would stop.
- **Not on macOS.** The app is only ad-hoc signed there, so each version is another app to the keychain, which may ask before
  the new one reads what the last kept (Electron's `safeStorage` documentation; not measured on a Mac). The question stops the
  start, and with nobody there the app would have no window and no notifications until the person is back. After a press the
  person is there to answer it. A build with a constant signature, or a check on a Mac that no question comes, lifts this.
- **No retry.** An installer that a PC refuses would otherwise restart the app every ten minutes.

## 4. Consequences

- **`app_shell.md`** — SHL-C16 is new; SHL-C6 stays as it is, about where a version is read from.
- A connection to a server kept for a conversation has no idle end of its own. It was on the list whether used or not, so an
  app used for that never restarted by itself. Since 2026-12-27 it is on the list only while a call used it within five
  minutes. After the restart the conversation's next call connects again; a Tier-1 box asks its step-up again.
- A secret value a conversation holds stays on the list however long it is unused: only the person can give it again, and
  RD-I20 gives it no timer.

## 5. Intended asymmetries / exceptions

- A deployment that names only a release page has no version to receive (SHL-A2), so none of this happens there.
- A version already installed when this was decided still asks in a window: the first update into this behaviour goes the old way.

## Appendix

### Changelog
- **2026-12-23** — Written.
- **2026-12-27** — §4: a quiet kept connection no longer holds a version back.
