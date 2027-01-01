# gmyrbg. The phone app puts its own new version in while nobody uses it — Decision Record

> Date: 2026-12-27
> Decision: the Android app receives a newer release build from the server it is signed in to, checks it, and installs it while the
>   app is not in use and its page holds nothing unsent. Where Android wants the person, Android's own question comes up when the
>   app is in front, at most once a day for a version. It reads the page's sign-in from the web view when it needs it.
> Rejected: telling the person and leaving the rest to them — every version cost a download and an install by hand, so phones stayed
>   on old ones; a sign-in or a file address of its own for the update — a second authority to keep and end, where the page's own
>   serves; a checksum stated by the server — it could only describe the bytes the same server just sent; a store or device
>   management — not every customer has one, and MOB-I2 stands.
> 영향 도메인: mobile_app

## 1. Context

ADR qrxqnq left updates to the person: the console told of a version, and the person downloaded and installed it. The desktop app
restarts into a new version by itself (ADR vk3t9e), and the same was asked of the phone app.

What Android allows was read in its documentation and its source (Android 16) before deciding:

- **An app may update itself without a question** from Android 12 on, when it holds `REQUEST_INSTALL_PACKAGES` and
  `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, asks for it in the install session, and the installed app targets a recent enough Android:
  29 on Android 12, 30 on 13, 31 on 14, 33 on 15, 34 on 16, 35 on 17
  ([`setRequireUserAction`](https://developer.android.com/reference/android/content/pm/PackageInstaller.SessionParams#setRequireUserAction(int))).
  The documentation asks every app to be ready for the question all the same.
- **"Install unknown apps" must be allowed for the app once.** The source answers "the person must act" before it looks at whether
  an app updates itself, as long as this is not allowed or an administrator forbids it. Android's question offers the switch.
- **Android 11 and older ask at every install.**
- A second silent update of the same app within 30 seconds is asked about.
- **Developer verification** ([documentation](https://developer.android.com/developer-verification)): since 30 September 2026 it holds for participating
  stores in Brazil, Indonesia, Singapore and Thailand, and is announced for all apps on certified phones worldwide in 2027. From
  then an app of an unregistered developer can be installed or updated on such a phone only over ADB or with Android's "advanced
  flow" switched on, or where an organization's device management installs it.

## 2. Decision

1. **Receiving.** While the page is live, at most once an hour, the app asks `/native/update/android/latest.json`, which answers as the
   list of installers does (SHL-C5), and downloads the file from the same place. The server gives both under the rules the desktop app's files have
   (SHL-C6). A broken download goes on where it stopped. A metered network is waited out for three days, then used.
2. **The sign-in.** Native code reads the page's sign-in cookie from the web view's store for each request, sends it to that server only,
   follows no redirect and keeps it nowhere. This takes back one sentence of ADR qrxqnq §2 (4), that the app never holds the session.
   The phone's own key (MOB-C8) gets no new right.
3. **Checking.** Size, app id, version and signing certificate, once received and again before installing. Android checks the
   file's signature once more as it installs.
4. **Going in.** Only when the app is behind others for ten minutes or was never opened, no screen of another app stands on top of it, and the
   page said it holds nothing unsent. The page answers with what it answers the desktop app; no answer counts as holding. A file on
   its way to the phone's downloads holds it too.
5. **Asking.** Where Android wants the person, its own question is opened over the app in front, once a day for a version. A version
   declined there does not go in later without that question. There is no
   screen or setting of ours. The receiver of Android's answers is not exported and opens only Android's own question, built anew from the
   session's number: an exported one that opened what it was handed let any app act in the name of another messenger (GHSL-2026-102).
6. **Telling.** What was received, why it waits and what became of it goes to the person's app log beside the desktop app's lines, under
   the phone's name, where the person's agent reads it.

## 3. Why

qrxqnq refused the right to install packages as larger than the need. What reversed it: without it no update reaches a phone unless its person acts
each time, and the right alone installs nothing that Android does not ask about — silently it can only replace an app it installed or
itself, with the same signing key.

## 4. Consequences

- **`mobile_app.md`** — MOB-C5 is rewritten: the app installs its new version, and tells where Android does not let it.
- A phone must once be given, by hand, the first version that has this.
- Every installed copy depends on the signing key more than before: whoever has it and the release source reaches every phone unasked (MOB-C6).

## 5. Intended asymmetries / exceptions

- The desktop app checks a sha512 its release index states; the phone app has no such file, and leans on the signature.
- A trial build never asks a server for a version (MOB-C6).
- iOS lets no app install another or itself; there the console goes on telling.

## Appendix

### Changelog
- **2026-12-27** — Written.
