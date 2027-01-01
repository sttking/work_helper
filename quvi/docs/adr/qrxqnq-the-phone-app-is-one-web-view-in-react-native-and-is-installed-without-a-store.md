# qrxqnq. The phone app is one web view in React Native, and is installed without a store — Decision Record

> ⚠️ **Partially superseded by ADR [01hu66](01hu66-the-phone-app-holds-its-own-link-to-the-server-and-no-push-service-is-used.md)** (2026-12-26) — §4 only, rewritten to the new decision: no push service; the app holds its own link to the server. Every other section holds.
> ⚠️ **Partially superseded by ADR [gmyrbg](gmyrbg-the-phone-app-puts-its-own-new-version-in-while-nobody-uses-it.md)** (2026-12-27) — the Android app installs its own new versions, and reads the page's sign-in from the web view to receive them ("never replaces itself", §2 (4) last sentence, "Updates itself" in the table of §2).

> Date: 2026-12-25
> Decision: quring's phone app is a shell around quring-web, as the desktop app is: one web view on the server, written once in
>   React Native with Expo, from which the Android and the iOS project are generated. Android comes first, as an APK installed
>   directly. It signs in through the system browser with the server's existing hand-over, and never replaces itself.
> Rejected: Capacitor — its live-server mode is not meant for production, and a server the person types has to be fought for;
>   two native shells — the sign-in, address and file rules would be written and kept twice; a home-screen web app alone — it is
>   what the browser already gives; an app that installs its own updates — it needs a right to install packages.
> 영향 도메인: mobile_app (new)

## 1. Context

quring is used on a phone through the browser. An app is wanted that is only a shell, as `quvi-desktop/` is, and that is not
listed in the App Store or Google Play (issue #12425).

What was read before deciding:

- The server already hands a sign-in to an installed app: `/native/login` in the browser, a one-time code, and
  `POST /native/session` with the PKCE verifier (SHL-C7, ADR ky0e5u).
- quring-web saves every file by making a `blob:` address and clicking a link that is not in the document. Android's web view
  cannot download a `blob:` address, and the console's content policy (`connect-src 'self'`) keeps a page script from reading
  one back.
- The sign-in cookie has no lifetime, so an iOS web view forgets it when the app ends.

## 2. Decision

1. **One web view, no screens.** The app draws three screens the server cannot: its address, waiting for a sign-in in the
   browser, and no connection.
2. **React Native with Expo**, in `quvi-mobile/`. One TypeScript source; `android/` and `ios/` are generated and not committed.
   Decisions — which address opens where, whose sign-in this is, what a received file is called — stand in `src/core/` with no
   React Native in them, and are tested as the desktop app's are.
3. **The server's address is built in and can be changed on the phone.** The desktop app's is fixed at build time. One APK must
   serve every customer, since each build has to be signed and installed by hand. Plain http is refused.
4. **The code is traded inside the page**, by a request the app makes the page send. The cookie lands in the web view's own
   store, and the app never holds the session.
5. **The sign-in attempt is kept on the phone.** The desktop app keeps it in memory; a phone ends an app that is behind the
   browser, and the answer then starts it anew.
6. **Files are taken as the page makes them**: the shell's script keeps each blob as its address is made and passes its bytes
   on in pieces, each asked for after the last is written.
7. **Two app ids.** A trial build, signed with a public key, stands beside the released app and can never replace it.
8. **CI builds, the operator signs.** CI leaves the released app unsigned on a draft release and states its SHA-256; the
   deployment's operator signs it where the key is and publishes it. The key is not a CI secret: whoever may push a branch can
   read a repository secret, and keeping one to tags alone needs a paid plan for a private repository. The cost is a step by hand
   for each release.

### What is taken from the desktop app, and what is left

| Desktop app | Phone app |
|---|---|
| The server's pages in a window; sign-in through the system browser; other addresses and MCP consents to the browser; files to the downloads folder; the microphone | the same |
| Updates itself | tells of a new version; the person installs it |
| Tray, badge and notifications | notifications over the app's own link (§4) |
| Remote servers over ssh, the network through the PC, the browser beside a conversation, the server work space, approving PC calls, its log | none: they are the PC's network, files and windows |

## 3. Alternatives

| | One source for both systems | A server chosen on the phone | Files, camera, microphone | Push later | Upkeep |
|---|---|---|---|---|---|
| **React Native + Expo** (chosen) | yes; native projects generated | a property of the web view | file picker, camera and microphone in the web view; `blob:` by our script | a maintained module for FCM and APNs | a framework upgrade about yearly; an app of tens of MB |
| Capacitor | yes | `server.url` is a build setting documented as not for production; the bridge follows a fixed host list | file picker and camera; `blob:` by our script | a plugin | plugins and two native projects kept in the repository |
| Native Kotlin + Swift | no | free | the same work in each language | written twice | small apps, no framework; every rule kept twice |
| Home-screen web app | — | — | the browser's | web push | none; no app to install, and it signs in as the browser |

Native shells would be the smallest apps. They were not taken because the rules that matter for safety would exist twice.

## 4. Notifications

First designed here through Firebase and Apple's push service; decided anew on 2026-12-26 (ADR 01hu66).

- **How**: the Android app holds one link to the quring server it is signed in to and draws the notification itself. Where the phone
  reaches quring, it rings.
- **Why no Firebase**: every customer's installation would need a Google project, a key to keep and a way out to Google. That is
  infrastructure for one feature, and an installation closed to the internet would have none of it.
- **What rings**: only what QRG-I5 already names — a session that waits for its person's answer, a message, a finished answer — and an agent's
  call. No kind of its own, no list, no settings in quring; the phone's own notification settings turn it off.
- **What is shown**: that something waits. Not the title, not a word of the content: it stands on a locked screen.
- **Not when it is being read**: nothing rings while the person has the conversation in front on any device.
- **Whose phone**: the link is registered under the app's own sign-in and ends when the person signs out or the account is closed.
- **Limits**: Android's battery saving, and a maker's own, can hold a notification back or end the link; the app asks once to be exempted. An
  iPhone keeps no such link, so there are no notifications there.

## 5. Installing without a store

Read on 2026-12-25 from Google's and Apple's own pages.

- **Android**: an APK is opened and installed after allowing its source. Google's developer verification extends to every app on
  certified devices worldwide in 2027. After that an app of an unregistered developer installs only by adb or a one-time setup
  with a day's wait; apps an organization's own store puts on managed devices are exempt. Registering is USD 25, and an
  organization needs a D-U-N-S number. The app id is registered with its signing key, so the key must not be lost.
- **iOS**: no file can simply be opened.

| Way | Who | Limits |
|---|---|---|
| Ad Hoc | Developer Program | each device registered; 100 iPhones and 100 iPads a membership year |
| TestFlight, internal | Developer Program | 100 members of the App Store Connect team; a build lasts 90 days |
| TestFlight, external | Developer Program | 10 000 people; the first build is reviewed by Apple; 90 days |
| Enterprise Program | an organization of 100 or more employees, after an interview, USD 299 a year | its own employees only, so not a customer's |

## 6. Consequences

- The iOS app will sign its person out each time it ends until the server gives an installed app's sign-in a lifetime.
- An Expo upgrade is upkeep nobody had before. Expo's own services are not used: the build runs on GitHub's runners.
- Someone who types a wrong address opens another site's page in the app. The app gives that page nothing it does not give quring.
