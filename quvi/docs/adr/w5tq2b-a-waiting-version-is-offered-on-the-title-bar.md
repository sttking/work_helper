# w5tq2b. A waiting version is offered on the title bar — Decision Record

> Date: 2026-12-28
> Decision: while a version is received, every window's title bar has a button that restarts into it; its tooltip says what the version
>   brings, from the release's index; and the restart carries over the text in the conversations' inputs.
> Rejected: a dialog or a notification when a version is received — it interrupts, and is answered 나중에; a button in the console's
>   page — it is not there while the server is older or away, and not in the app's own windows; a restart while the person works,
>   without a press.
> 영향 도메인: app_shell

## 1. Context

A received version goes in by itself once no window of the app has been in front for two minutes (ADR n8wq3c). A person who has the
app in front all day never meets that, and what offered the version to them was in the tray and on the desktop app screen. They
asked, more than once, why the app does not update, and named the button other programs show at the top of the window.

What others do: Slack puts a badge on its help icon and [Restart Slack] on a card behind it. Claude's desktop app shows [Relaunch
to update] in its sidebar. Both stay in the window and wait for the press.

## 2. Decision

1. The button is drawn by the app on its own title bar (ADR h4vq8n), beside the window's buttons, in every window. It is there only
   while a version is received, and while a newer one replaces it.
2. The sentences of `quvi-desktop/src/core/changes.ts` go into `releaseNotes` of `latest.yml` and `latest-mac.yml` as the app is
   built. An app shows those it does not have.
3. Just before the restart the app asks each console page for the text of its conversations' inputs, keeps it in the encrypted file
   that already carries the sign-in, and gives it back once.
4. The app also looks for a version when one of its windows comes to the front.

## 3. Why

- **The index, not the release page.** ADR n8wq3c refused notes read from the release, since those are titles of pull requests and
  need another request. These are the same sentences the app tells after the update, in a file it reads anyway.
- **One line of JSON.** The macOS app reads its index with a parser of its own that refuses a block of text. An app already
  installed that refuses the index would never update again.
- **The text comes back** because the button is pressed in the middle of work. Without it the press costs what was being written.

## 4. Consequences

- **`app_shell.md`** — SHL-C29 is new; SHL-C16 names the button and the text that comes back; SHL-C23 names the button.
- The title bar can hold the keyboard, which ADR h4vq8n said it never does: only after F6, until the press or Esc.
- The first version with this shows no changes in its own tooltip: the app that offers it is from before. The text comes back only
  when the console and both versions know how.

## Appendix

### Changelog
- **2026-12-28** — Written.
