# ky0e5u. An app signs in through the system browser and a 60-second one-time code, with PKCE — Decision Record

> Date: 2026-11-06
> Affects: `../spec/native_apps.md` (I2–I5) · `../spec/web_auth.md` · `server/src/modules/native-app/AppLoginCodeService.ts` · `server/src/controllers/native-app.controller.ts` · `server/src/db/schema/native_app_login_code.ts` · issue #1555

## 0. Summary / TL;DR

The desktop app signs in by opening `/native/login` in the system browser. The browser logs in
with Google as it always does; the server then mints a one-time code and answers a small page that moves the browser
on to the app's scheme (`qplay://auth?code=…&state=…`) and shows the same address as an [앱 열기] button. The app trades the code, with its PKCE verifier, for an ordinary session at
`POST /native/session`. The code lives 60 seconds, is spent by its first redemption, and is stored only as its SHA-256,
in the database, beside the app's challenge.

## 1. Context

Google refuses an OAuth login inside an embedded web view (`disallowed_useragent`), and the app is a web view around
the console. The session itself is a row in the q-play database that both blue-green slots read (`web_auth.md` I13), so
what the app needs is a way to get such a row for the person who just logged in in the browser — without the browser's
cookie, which the app cannot read.

The dojo already solves the same hop: the main host, where the person is signed in, hands a 60-second signed token to
another address, which turns it into a cookie of its own (`install_test.md` I7).

## 2. Decision

Decided 2026-11-06:

- **The login happens in the system browser**, through the normal session gate. A person not signed in there goes
  through the login and comes back to `/native/login` with the same query. Nothing about the Google or GitHub login
  changes, and the session the app gets is an ordinary row — the same 12-hour sliding lifetime, the same per-request
  checks.
- **A one-time code, valid 60 seconds, single use.** 60 seconds is the dojo handoff's span: long enough for the
  operating system to start or focus the app, short enough that a code seen later is dead. The redemption deletes the
  row in the statement that reads it, so two slots racing redeem it once.
- **In the database, hashed.** The slot that redeems may not be the slot that minted (the dojo's in-memory-secret
  incident of 2026-09-08 is the reason this is not left to one process). Only the SHA-256 is kept, so a copy of the
  table signs no one in.
- **PKCE (S256, RFC 7636).** Any app on the device can register the `qplay://` scheme and catch the code. The app makes
  a random verifier per login and sends only its SHA-256 (the challenge) to `/native/login`; the redemption must bring the
  verifier. A wrong verifier spends the code, and the refusal does not say whether the code or the verifier failed.
- **A page, not a bare 302.** A browser may not follow a redirect to another scheme without a click, and a bare 302
  would leave a blank tab. The page moves on by a meta refresh (the CSP allows no inline script), and its [앱 열기]
  button is the click when the refresh is not followed; it says the app opens now and the tab can be closed.
- **`state`, checked by the app**, against an answer the app did not ask for (login CSRF on the app side). The server
  only bounds it (16–128 URL-safe characters) and echoes it.
- **The redemption refuses a request its browser says came from another site**, so a page holding a code of its own
  cannot sign a visitor's browser into its account. A request with no Origin is the app's own call and is taken.

## 3. Alternatives

- **Log in inside the app's web view.** Google refuses it.
- **A signed token like the dojo's (HMAC, no table).** Stateless, but not single-use: a token caught once is good for
  its whole minute, any number of times. A row deleted on redemption is.
- **A longer code life (5 minutes, as OAuth authorization codes often get).** Nothing in the hop takes longer than the
  app coming to the front; the dojo's 60 seconds has held since September.
- **Loopback redirect (`http://127.0.0.1:<port>`) instead of a custom scheme.** A firewall prompt on Windows is worse
  than the scheme prompt.
- **No PKCE, relying on the 60 seconds.** A scheme-squatting app catches the code within the same second it is sent;
  the lifetime does not help.
- **Hand the browser's own session to the app.** The app would share a session with the browser, so logging out in one
  would log out the other, and the cookie would have to cross the operating system — the thing a code avoids.

## 4. Consequences

- A person signs in to an app once in the browser and is in; while the browser is signed in, a new app login is one
  prompt ("open Q-Play?").
- There is one more table and one more address outside the session gate, whose credential is the code with its
  verifier.
- An app's session is not distinguishable from a browser's; there is no list of signed-in devices.
