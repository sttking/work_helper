# quvi-mobile — the shell (Android, iOS)

A thin shell around quring-web for a phone, as `quvi-desktop/` is for a PC: one web view on the server, and only what a page
cannot do on a phone. It is not in any store. What it must be is `docs/spec/mobile_app.md`; why it is built this way, ADR `qrxqnq`.

| Path | What |
|---|---|
| `app.config.ts`, `plugins/` | The one source of the Android and iOS projects. `android/` and `ios/` are made from it and never committed |
| `src/core/` | Decisions with no React Native in them, covered by `test/`: which address opens where, the sign-in handed over by the browser, the script run in the page, a file received in pieces |
| `src/shell/`, `src/App.tsx` | The web view and the shell's three screens: the server's address, waiting for the sign-in, no connection |
| `modules/downloads/` | Our own native part: a file into Android's Downloads |
| `modules/update/` | Our own native part: receives a newer version of the app and installs it |
| `modules/push/` | Our own native part: notifications, over a link to the server that a foreground service holds |
| `e2e/` | A stand-in server and the two walks CI takes through the APK on an emulator: the notification link, on our own runner at every change, and all of it, on GitHub's when `quvi-mobile` is run by hand: ours has no virtualization |

## Build

Node ≥ 24.3. An APK also needs JDK 17 and the Android SDK; CI makes one on every pull request.

```sh
npm ci && npm run typecheck && npx vitest run
npm run prebuild -- --platform android
cd android && ./gradlew :app:assembleRelease -PreactNativeArchitectures=arm64-v8a
```

Without `QUVI_MOBILE_TRIAL=1` this makes the released app, unsigned: a phone does not install it.

| Variable | Meaning |
|---|---|
| `QUVI_SERVER_URL` | The server a fresh install opens. Without it the app asks for the address the first time |
| `QUVI_PRODUCT_NAME` | The name under the app's icon; `quring` by default. The shell's own words say the connected server's product name instead, and this one until it answers. ⚠ Never a customer's name in this repository, its variables or its CI |
| `QUVI_APP_ICON` | The path of a square PNG for the app's icon, in place of the product's own |
| `QUVI_MOBILE_VERSION` | `<major>.<minor>.<patch>`, each at most 999 |
| `QUVI_MOBILE_TRIAL=1` | A trial build: its own app id and name, beside the released app. With both on one phone, Android asks which one the browser's sign-in goes back to |

A trial APK is signed with React Native's public debug key. Anyone can sign with it, so it is for trying a change only.

## Languages

The shell speaks the language the person set on the server (MOB-C9). A language is one file, `src/i18n/<language>.json`, and its line in
`CATALOGS` of `src/core/strings.ts`: the shell's screens, what iOS asks permission with, and Android's notifications. `npm run prebuild`
writes the last two into the projects. A changed English line of `android` is changed in the module's `res/values/strings.xml` too, which
a test compares.

## Installing a trial APK

Download `quring-trial-<commit>.apk` from the pre-release `mobile-trial`, open it on the phone and allow the app that opened it
(the browser, the files app) to install unknown apps. The first screen asks for the server's address.

## Notifications (Android)

The app holds one WebSocket to the server it is signed in to (`/native/phone`) and draws what comes over it. There is nothing to set up: no
push service, no key. What rings is MOB-C7, the link is MOB-C8, and why it is done so ADR `01hu66`.

To try it, sign in on the phone, allow notifications and the battery exemption, and ask quring to send a test notification to the phone.
`adb logcat -s quring-link` tells when the link stands and why it was lost. `adb shell dumpsys deviceidle force-idle` puts a phone to sleep.

What stands in front of the server should let an idle WebSocket live for five minutes or more. At less, the app settles at a shorter interval by
itself and uses more battery.

## Updates (Android)

The app receives a newer release from its server and installs it while nobody uses it (MOB-C5, ADR `gmyrbg`). There is no setting. A phone
gets the first version that can do this by hand. From Android 12 on, the first update after that brings up Android's question and its switch
"install unknown apps" once, and later ones ask nothing; Android 11 and older ask at every update. A silent notification then says which version the app is now.

Why a version waits stands in the person's app log, in the lines `phone app:` under the phone's name: ask quring for them. On a phone
with root, `adb shell am broadcast -n com.daquv.quring/com.daquv.quring.update.UpdateAlarm` makes it look at once. A trial build receives no
versions; the walk lays one where a received one would be.

## Releasing (Android)

1. Push a tag `mobile-v<major>.<minor>.<patch>` on a commit of `main`. Each version must be higher than the last: Android refuses a
   lower one. CI (`.github/workflows/quvi-mobile-release.yml`) builds the app **without a signature**, leaves it on a draft release as
   `quring-<version>.unsigned`, and states its SHA-256 on the run.
2. The deployment's operator signs it where the key is, puts `quring-<version>.apk` on that release and publishes it. For
   quring.daquv.com that is control-plane's `scripts/quring_mobile_sign.py sign <tag>`.

Before the tag, the newest run of that workflow on a pull request says whether the released app builds. It also checks that the app may
update itself.

The unsigned file is not offered to anyone: it is on a draft, its name does not end in `.apk`, and a phone refuses to install it.

The app id is `com.daquv.quring`. Android knows an app by its id and its signing key together, so neither can change once people
have the app: a build with another id is a second app, and one with another key does not install over the first. The key is never in
this repository, its secrets or its CI: whoever may push a branch here could read it there.
