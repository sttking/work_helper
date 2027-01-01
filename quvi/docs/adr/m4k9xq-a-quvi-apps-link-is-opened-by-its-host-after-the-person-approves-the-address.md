# m4k9xq. A Quvi App's link is opened by its host after the person approves the address — Decision Record

> Date: 2026-12-21
> Decision: a Quvi App that wants a link opened in a new tab asks its host with the MCP Apps `ui/open-link` request; the
>   console shows the address whole in its own dialog and, once the person approves, opens it in a new tab with no
>   `opener` and no referrer. The app's frame keeps `allow-scripts` only. Only `https:` and `http:` addresses without a
>   login, one question at a time.
> Rejected: `allow-popups` and `allow-popups-to-escape-sandbox` on the app's frame — any app's code could then open any
>   address with nobody asked, the address could carry what the app read, and the console would neither see nor judge it;
>   opening without a dialog on the app's word — no gesture of the person crosses the port, so the host cannot tell a click
>   from the app's own code; a namespaced host method of our own — the MCP Apps draft already defines `ui/open-link`, so an
>   app written for another host works unchanged; asking once per address or per app and remembering — a remembered
>   answer is a standing grant the app can spend later on any address it names under it, and the dialog is one press;
>   recording each opened link in the Audit Log — nothing of the person's or the app's data reaches the server by it.
> 영향 도메인: quvi_app

## 1. Context

A Quvi App's frame is sandboxed with `allow-scripts` alone (DEP-D19). The browser therefore drops `<a target="_blank">` and
`window.open` without a sound, and a person who clicks a reference link inside an app (an issue, a document, a source
dashboard) sees nothing happen. Only a context-menu or modifier-key click works, which looks like a broken link. The file
case had the same shape and was settled the same way (ADR frt8hd).

## 2. Decision

1. The app asks its host with `ui/open-link`; the host announces `openLinks` among its capabilities.
2. The host takes one absolute `https:` or `http:` address of at most 2048 characters with no user name or password.
3. Every address is put to the person in the console's own dialog, whole, one at a time; the app writes none of the words.
4. Once approved the host opens it in a new tab with `noopener,noreferrer`; the app is told only opened, declined or refused.
5. An app saved from a Canvas draft gets this for its `target="_blank"` links and `window.open` from the kit's
   `draft-host.js`; an app's own code calls `ui/open-link` directly. An app saved before this change keeps the copy of the
   host file it was saved with.
6. The sandbox is not widened.

## 3. Why

Each flag added to the sandbox is a capability every app gets at once. A tab opened at the app's word is also a way out for
data: an address can hold anything the app read. The host's dialog shows the address as it will open, which is the only
place a person can judge it.

## 4. Consequences

- **`quvi_app.md`** — QAP-I16 is the rule.

## Appendix

### Changelog
- **2026-12-21** — Written.
