# j6qtv7. The desktop app keeps its sign-in over a quit, and the server says how long it is good for — Decision Record

> Date: 2026-12-30
> Decision: the desktop app keeps the sign-in session's cookie on the PC, encrypted by the OS keychain, and puts it back at its
>   next start. How long a sign-in lasts is the deployment's idle limit alone (PID-I9). The browser's cookie stays as it is.
> Rejected: a lifetime on the server's cookie — it would keep every browser signed in after it is closed, and would stand in
>   plain text in the app's cookie file; a lifetime for installed apps' sign-ins only — it does not slide with use unless the server
>   sets the cookie again at every extension; a limit of the app's own — a second clock beside the server's.
> 영향 도메인: app_shell · web_auth · mobile_app

## 1. Context

A person who quit the desktop app and started it again saw the browser open and sign them in once more (#12935, on macOS). The
server's cookie has no lifetime, so the app's window forgets it when the app ends, while the session itself stays live on the
server. Only a restart into a new version carried the sign-in over (ADR vk3t9e).

The documents disagreed. `mobile_app.md` said the desktop app's sign-in ends with the app, on purpose. `web_auth.md`, copied from
q-play, gave every login 12 hours and a cookie with that lifetime (ADR wn3k7p). `quring_identity.md` says a session ends after the
deployment's idle limit, and its code gives the cookie no lifetime.

## 2. Decision

1. The app writes the cookie to a file of its own as soon as it is signed in, encrypted by the OS keychain, with the server it
   belongs to. It deletes the file when the cookie is cleared, as signing out does.
2. At its start it puts the cookie back before it asks the server whether the person is signed in. The app keeps no time and
   judges nothing.
3. The length is PID-I9's: `QUVI_AGENT_LOGIN_IDLE_MINUTES`, or the value the deployment row holds. No setting is added.
4. `web_auth.md` no longer names 12 hours; it refers to PID-I9.
5. The browser's cookie is not changed. Whether a browser's sign-in should outlive closing it is left open (WAU-I13).

## 3. Why

- **The session was live anyway.** Quitting did not end it on the server, so nobody was protected by the loss; and the browser,
  still signed in, signed the same person in again without asking.
- **Nothing that ends a sign-in is weakened.** Sign-out, a stopped or expired account, an address taken off the allowed list
  and a newer sign-in are all judged on the server at the request, not by whether the cookie is there.
- **A browser is not one person's app.** On a shared PC closing the browser is how some people leave. The desktop app is installed
  in one OS account and its file opens for that account only.
- **Written at the sign-in, not at the quit**: a crash and the end of a Windows session give no time to write.

## 4. Consequences

- **`app_shell.md`** — SHL-C7 says the sign-in outlives the app and what ends it; SHL-C16's reason is worded to fit.
- **`web_auth.md`** — WAU-I13 and WAU-C4 take their length from PID-I9; the browser's question is under Open questions.
- **`mobile_app.md`** — MOB-A1 now sets the iOS app apart, not the desktop app.
- A person away for longer than the idle limit, overnight with the default of 120 minutes, still signs in again.
- Naming or changing the allowed **domains** ends no open session (PID-I41). A quit used to send such a person back through the IdP
  sign-in, which refused them; now their sign-in goes on over a quit too, until it idles out or an Access Admin stops the account.
- On macOS the app is only ad-hoc signed, so after an update the keychain may ask before the new version reads the file (not
  measured on a Mac). A refusal leads to the sign-in in the browser.

## Appendix

### Changelog
- **2026-12-30** — Written.
