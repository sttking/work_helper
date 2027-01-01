# 6am553. The card that asks for a remote server opens the app's picker — Decision Record

> ⚠️ **Partially superseded by ADR [wpdbe7](wpdbe7-remote-servers-and-the-network-through-the-pc-leave-the-screen.md)** (2026-12-24) — the window that stays beside the card is gone; the card is
>   the only place on the chat screen with 둘러보기. The rest stands.

> Date: 2026-12-23
> Decision: the card the agent's attach raises offers [둘러보기] beside the start directory, inside the desktop app. It opens the
>   app's own picker; the app attaches what the person picked, and that attachment answers the card.
> Rejected: the picker handing the chosen path back to the page — it opens a way from the app to the page that RD-I13 keeps
>   shut, for a path the page can read from the conversation's own list; listing the server's directories on the card — an
>   injected page would then read a customer's server; leaving the card open after the app attached — the person would approve
>   one choice twice.
> 관계: partially supersedes [fzkken](fzkken-remote-directories-are-attached-through-a-remote-machine-mcp-server-that-asks-the-maker-with-a-form.md) §2 (5) and (6) — the card that knows no picker, and the window as the only place with 둘러보기. Issue #11454.
> 영향 도메인: remote_dirs · quvi_app · console_chat · ui_ux

## 1. Context

The first person to use the card was asked for a start directory in an empty text field. Unless the agent suggested one or the
maker had attached there before, the only way to answer was to know the path by heart. The card said to browse from another
window, but what was attached there did not answer the card, and confirming the same place on it was refused as already attached.

## 2. Decision

1. A form may name, on a string field, a picker of the desktop app's: `x-quring-picker: remote-server`. The card draws
   [둘러보기] at that field when the page runs in an app that has the picker, and nothing otherwise.
2. [둘러보기] opens the picker the chat's window opens, for the conversation. The app attaches the choice itself (RD-I13).
3. The card reads the conversation's own list when it changes. The first remote server that was not there before the picker
   opened fills the form's `host`, `dir` and `alias` and approves it.
4. The remote servers MCP Server takes a confirm for a place that is attached already as attached, under the alias it has.

## 3. Why

- **The page still learns nothing of the server.** It reads only what the conversation holds, which it showed before.
- **The person has chosen once.** The picker's [붙이기] names the server, the account and the directory; a second Approve adds
  no decision.
- **(4) stands without (3).** A confirm sent after an attach on the window, or by hand when the list could not be read, must not
  tell the agent it failed.

## 4. Consequences

- **`remote_dirs.md`** — RD-I13: the card asks for the picker as the window does. RD-C9: the picker on the form, and a confirm for
  a place already attached.
- **`quvi_app.md`** — QAP-I7: a field that names a picker.
- **`console_chat.md`** — no change of rule; the window keeps its own [둘러보기].
- **`ui_ux.md`** — UX-I1: the window is no longer the only place that browses.

## 5. Intended asymmetries / exceptions

- **The picker's name is an `x-` word, not `format`.** MCP allows only its own values of `format` in a form, and another client
  may refuse the form over one it does not know.
- **The picker opens at the list of servers, not at the one on the card.** An installed app takes only the conversation.
- **Any registered server's form may name the picker.** The person still picks in the app, and the server is sent only the fields
  its own form declares.

## Appendix

### Changelog
- **2026-12-23** — Written.
