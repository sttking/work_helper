# Phone app — Business Intent

> ID prefix: MOB
> Related: `app_shell` (SHL — the screens, and the desktop app) · `quring` (QRG-I5 — what calls a person back) · `quring_identity` (PID — sign-in sessions) · ADR qrxqnq · ADR 01hu66 · ADR gmyrbg

## 1. Purpose / Why

People use quring on a phone, and want it as an app that is on the phone, not a tab in its browser. The app is a shell, as the desktop app is: quring-web draws every screen and carries every function, and the app adds only what a page cannot do on a phone. A function built into the app would have to be built again for each system and would be missing in the browser. It is delivered without the App Store or Google Play, so a customer without either can have it.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| show | Draw a page of the server in the app. |
| hand over | Give an address to the phone's own browser. |
| save | Put a file where the phone keeps its downloads. |
| tell | Say something to the person in the app or through the phone. |
| speak | Say everything the shell itself says in one language. |

### Other terms

- **Phone app**: the installed Android or iOS app.
- **Server address**: the one origin whose pages the phone app shows.
- **Trial build**: a build made to try a change, signed with a key anyone has.
- **Release build**: a build signed with the deployment's own key, for people to use.

## 3. Invariants

#### MOB-I1 · The app draws no screen that the server can draw
- **Applies to**: every screen of the phone app
- **Rule**: the app shows the pages of the server address and draws only what the server cannot: writing the server address, waiting for a sign-in that happens in the browser, and no connection to the server. A narrow screen that reads badly is mended in quring-web, for the browser too.
- **See**: SHL-I13
- **Why**: a screen in the app would drift from the one in the browser, and changing it would mean installing a new version on every phone.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MOB-I2 · The app is on no public store
- **Applies to**: how the phone app reaches a phone
- **Rule**: the app is not listed in the App Store or Google Play. Android installs a file the server or the person who builds it gives; iOS installs through a way Apple gives a registered developer outside the public store.
- **Why**: decided by the owner when the app was asked for (issue #12425).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MOB-I3 · Only the server address is shown in the app
- **Applies to**: every address the app meets
- **Rule**: the app shows pages of the server address, and hands over any other web, mail or phone address; an address of any other kind goes nowhere. A registered MCP server's consent is handed over from its first step. The server address is https; plain http is refused, except to the phone itself.
- **See**: SHL-C7 · PID-I37
- **Why**: a page in the app stands where the person trusts quring to be, and the sign-in session would cross a plain connection readable. A consent must finish in the browser it started in.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MOB-I4 · What only a PC can do is not in the phone app
- **Applies to**: the desktop app's functions
- **Rule**: the phone app has no remote servers, no network through it, no browser beside a conversation, no server work space, and neither lists nor decides PC calls. A conversation's screens for these say what they say in a browser.
- **See**: SHL-C10 · SHL-C11 · SHL-C15
- **Why**: they lend the PC's network, files and windows to a conversation; a phone has none to lend.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### MOB-C1 · The app signs in as the desktop app does
- **Applies to**: signing in from the phone app
- **Rule**: the phone's own browser opens on the server, and hands the app a one-time code that only this app can trade for a sign-in session of its own, under the same terms as the desktop app's (SHL-C7). An answer to a sign-in this app did not start, or for another server, is refused and the person told; the same answer a second time does nothing. A sign-in begun before the phone ended the app still completes. A person who signed out is not sent to the browser until they ask.
- **See**: SHL-C7 · PID-I9
- **Why**: identity providers refuse a sign-in inside an app's web view, and a link someone else made must not sign the phone into their account. A phone ends an app that stands behind the browser, which is where a sign-in happens.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MOB-C2 · The server address is chosen on the phone
- **Applies to**: the server address of an installed app
- **Rule**: a build may carry a server address; the person may write another on the phone, and it is kept until they change it. A build that carries none asks for it first. A new address starts with no sign-in of the old one.
- **See**: QRG-I1
- **Why**: one build serves every customer: each build is signed and installed by hand, so one build a customer would multiply that work.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MOB-C3 · Files go in and out through the phone
- **Applies to**: attaching and saving files in the phone app
- **Rule**: attaching a file opens the phone's own choice of files, photos and camera. A file the console saves lands whole in Android's downloads, and on iOS the person chooses where it goes; a file that did not arrive whole is not kept, and the person is told. The microphone is given to the server's pages when the person allows it; a camera stream never is.
- **Why**: a phone's web view drops the console's own way of saving a file without a word. The voice needs the microphone; no function of the console needs a camera stream.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MOB-C4 · A server away for a moment brings the app back by itself
- **Applies to**: opening the phone app while the server cannot be reached
- **Rule**: the app says it cannot reach the server, tries again by itself while it is in front and when it comes to the front, and opens the page the person was on. Once a page is shown, the page itself says so and recovers (SHL-C3).
- **See**: SHL-C3
- **Why**: a page that never loaded cannot say anything, and the phone's own error page offers nothing to do.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MOB-C5 · A new version goes in by itself while nobody uses the app
- **Applies to**: a release build newer than the installed one, in the source of SHL-C5
- **Rule**: on Android the app receives it from the server address with the page's own sign-in, under the terms of SHL-C6, and takes only a whole file of the same app, a higher version and the same signing key. It goes in while the app is not in front, and never while the page holds text not sent or saved, a file is on its way, a screen opened from the app is still open, or the page has not said that it holds nothing. Afterwards the notification link comes back unopened, and where the app may notify, a silent line names the new version until the app is opened. Where Android wants the person's word, only Android's own question is shown, over the app in front, at most once a day for a version; one the person declined there never goes in without that question. What was received, why it waits and how it ended stand in the person's app log under the phone's name, which their agent reads. The console tells that a newer version is there and hands over the page it is downloaded from, on iOS as the only way.
- **See**: SHL-C5 · SHL-C6 · SHL-C16 · MOB-C6 · MOB-C8
- **Why**: a version that waits for a person's hand does not reach most phones, and one that ends the app under their hand loses what they wrote. Android asks at every install before Android 12, and until the person once allows the app to install apps (ADR gmyrbg); iOS lets no app install itself.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeUpdateFeedController.java` · `quvi-mobile/modules/update/android/src/main/java/com/daquv/quring/update/UpdateNotice.kt` · `quvi-mobile/modules/update/android/src/main/java/com/daquv/quring/update/UpdateReceivers.kt` · `quvi-mobile/modules/update/android/src/main/java/com/daquv/quring/update/UpdateRules.kt` · `quvi-mobile/modules/update/android/src/main/java/com/daquv/quring/update/UpdateStore.kt` · `quvi-mobile/modules/update/android/src/main/java/com/daquv/quring/update/Updater.kt` · `quvi-mobile/src/core/pageScript.ts` · `quvi-web/frontend/src/desktop/unsent.ts`
- **Tests**: none
<!-- /generated -->

#### MOB-C6 · A trial build never stands in for a release build
- **Applies to**: the builds of the phone app
- **Rule**: a trial build has an app identity and a name of its own, so both can stand on one phone. A release build is signed only with the deployment's own key, which its operator keeps outside the source repository and its CI; what CI builds carries no signature, and no server offers it.
- **Why**: whoever has the key can replace the app on every phone, and a trial build's key is public.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MOB-C7 · A notification says that something waits, and nothing of what
- **Applies to**: a message the phone app shows through the phone while quring is not in front
- **Rule**: it rings for what calls a person back already — a session that waits for their answer, a message, a finished answer (CVL-I18), and an agent's call (SBS-C9) — and for nothing else, once for each however many instances serve the deployment. It shows only which of these it is; the app has the words, and pressing it opens that conversation. It does not ring while the person has the conversation in front on any device, nor, in their quiet hours, for anything but another person's words in a room (SBS-C12). What came while the phone could not be reached rings once when it can be, if it still stands and is less than a day old. Whether it rings is the phone's setting, not quring's. The person can ask an agent for a test, which rings at once whatever the hour, or says why it cannot.
- **See**: QRG-I5 · QRG-A1 · SBS-C9 · SBS-C12 · CVL-I18 · MOB-C8
- **Why**: it stands on a locked screen. A setting or a list of its own would make notifications a third thing beside sessions and messages. Whether a phone rings depends on the phone and its battery saving, and a person can only find out by ringing it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/push/Phones.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/PhoneCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/PhoneWatch.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/RingMyPhoneTool.java` · `quvi-mobile/modules/push/android/src/main/java/com/daquv/quring/push/Notices.kt`
- **Tests**: none
<!-- /generated -->

#### MOB-C8 · A phone is rung over the app's own link, under the sign-in that registered it
- **Applies to**: how a person's news reaches their phone, and which phones it reaches
- **Rule**: the Android app holds one link to the server it is signed in to, and news comes over that link only: no push service, no account or key of one, and no address but the server's. The app registers the phone under its own sign-in session each time it comes to the front, and the phone rings for that person only. The link ends when the person signs out there, when a newer sign-in pushes that one out, when their password changes, in quring or in web_quvi, when the account is closed, when another person signs in on the phone, when the app is pointed at another server, and after 30 days without the app being opened. A sign-in that only idled out does not end it; pressing the notification then asks for a sign-in. A link that breaks is made again by the app, after a restart of the phone and an update of the app too, at growing intervals. While it is held the phone shows a silent line that the app is connected. The app asks once whether it may notify, and once to be left out of battery saving; with either refused, everything else works.
- **See**: PID-I9 · MOB-C2 · MOB-C7 · ADR 01hu66
- **Why**: a customer installs quring and nothing else, also where there is no way out to the internet. A phone in a pocket makes no request, so its sign-in idles out within hours; a phone that fell silent then would be of no use. What rings holds nothing to protect, and the conversation still opens only to a sign-in.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/issuer/PhoneController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/push/PhoneLinks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/push/PhoneSocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/push/PhoneStore.java` · `quvi-mobile/modules/push/android/src/main/java/com/daquv/quring/push/LinkService.kt` · `quvi-mobile/src/shell/push.ts` · `quvi-web/src/main/java/com/daquv/quviweb/agent/PhoneRelay.java`
- **Tests**: none
<!-- /generated -->

#### MOB-C9 · The app speaks the language its person set on the server
- **Applies to**: the shell's own screens and messages, and what the Android app shows through the phone
- **Evaluation**: first matching row, top to bottom

| # | Condition | speak |
|---|---|---|
| 1 | a person has used the app | the one the server's page last had for them (UX-I16) |
| 2 | the server names its default | the deployment's default language |
| 3 | otherwise | the phone's |

- **Also**: a language or a sentence the app has no words for is English. Android's notifications know row 1 and the phone's language only. What a system asks in its own name, such as the use of the microphone, is in the phone's language.
- **See**: UX-I16 · MOB-C7
- **Why**: a person who set English in quring reads its pages in English, and a notification or a failure in another language is one they cannot act on.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### MOB-A1 · The Android app and the desktop app keep a sign-in when they are ended, and the iOS app does not
- **Applies to**: a sign-in session when the app stops running
- **Rule**: on Android the person is still signed in when the app starts again, for as long as the server's own idle time allows, and so they are in the desktop app (SHL-C7). On iOS the sign-in ends with the app.
- **See**: PID-I9 · SHL-C7
- **Why**: Android's web view keeps a cookie that has no lifetime over the end of the app and the desktop app keeps it itself, while an iOS web view forgets it. A phone ends apps by itself, many times a day, so the iOS app is not to stay so (Open questions).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/main/signInKeep.ts`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **What a screen shows, at any width**: `app_shell.md` and the domain of the screen.
- **What a sign-in session is and when it ends**: `quring_identity.md`.
- **The desktop app**: `app_shell.md`.
- **Managing phones** (enrolment, wiping, forced installation): the customer's own device management.

## Appendix

### Open questions

- Notifications on iOS: no app keeps a link in the background there, so MOB-C8 cannot be met (ADR 01hu66 §5).
- Whether the iOS app's sign-in outlives the app, as Android's does. It needs the server to give the session's cookie a lifetime (MOB-A1).
