# yhae4i. The desktop app shows its own sign-in screen and opens the browser on a press — Decision Record

> Date: 2026-12-30
> Decision: when a sign-in is needed the desktop app shows a sign-in screen of its own in its window, and opens the system browser only
>   when the person presses a button there. The identity provider's button takes a browser with no sign-in straight to the provider.
> Rejected: opening the browser by itself (what it did) — it came up at every such start, before the person had asked for anything;
>   the server's sign-in page inside the app's window — it has password fields, and an app cannot count on the server it meets to leave
>   them out; the provider's address opened by the app directly — it passes by a sign-in the browser already has.
> 영향 도메인: app_shell · web_auth

## 1. Context

The app opened the system browser as soon as its window reached the sign-in page. People found a browser coming up by itself whenever
they went into the app a nuisance. Identity providers such as Google refuse a sign-in inside an embedded window, but that asks for the
browser at the provider's step only, not for the whole sign-in to stand there.

## 2. Decision

1. The app's sign-in screen has the look of the web's and stands over the whole window. It asks the server how its people sign in
   (`GET /api/auth/options`) and shows the provider's button, a button for the browser's sign-in page where a password is taken, and
   the way to signup where that is open. A server that does not answer leaves the one button to the browser.
2. The app takes no password. Where a deployment has password sign-in, it is typed in the browser.
3. Every button opens the app's handover address with a state and a PKCE challenge of its own, as before. The provider's button
   adds `via=idp`: a browser that is signed in hands the code over at once, and one that is not goes to the provider without showing
   the sign-in page.

## 3. Why

- **A screen of the app's own holds with every server.** The server's page in the window would have to be drawn without its password
  fields for the app, and an app that meets an older server would show them.
- **Old and new meet without breaking.** An older server does not know `via` and shows its sign-in page in the browser, as it did. An
  older app sends no `via` and is served as before.
- **`via` is read by the handover page, not decided by the app**, since only the browser knows whether it is signed in.

## 4. Consequences

- **`app_shell.md`** — SHL-C7: the browser opens on a press, what the screen shows, and that a second page of a double click is not opened.
- **`web_auth.md`** — WAU-C4: what the handover address does for a browser with no sign-in.
- Signing in takes one press more for a person whose browser is signed in already.
- The phone app is not changed: it still opens the browser by itself (MOB-C1).

## Appendix

### Changelog
- **2026-12-30** — Written.
