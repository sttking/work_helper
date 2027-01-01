# 01hu66. The phone app holds its own link to the server, and no push service is used — Decision Record

> Date: 2026-12-26
> Decision: the Android app keeps one WebSocket open to the quring server it is signed in to, from a foreground service, and draws the
>   notification itself. Each piece of news is written to the database once, sent by whichever instance holds the phone's link, and
>   kept until the phone answers for it. No account, key or outside address is needed.
> Rejected: Firebase, a project for each deployment or one of the maker's — each customer's installation would need a Google project, a
>   key to keep and a way out to Google; asking the server every few minutes — late, and Android spaces it further while the phone sleeps.
> 영향 도메인: mobile_app · sub_session · conversation_list

## 1. Context

ADR qrxqnq §4 designed push through Firebase and Apple. Built that way, notifications would be the one part of quring that a customer has
to set up something outside for, and an installation with no way out to the internet would have none. An agent can call its person
(SBS-C8), a person can ask for quiet hours (SBS-C12), and quring runs as two instances behind one address.

Read on 2026-12-26 from Google's, Samsung's and Apple's own pages:

- A foreground service of the type `specialUse` has [no time limit and no runtime condition](https://developer.android.com/develop/background-work/services/fgs/service-types).
  `dataSync` ends [after six hours in a day](https://developer.android.com/develop/background-work/services/fgs/timeout) and
  [may not start after a reboot](https://developer.android.com/about/versions/15/behavior-changes-15). The type is reviewed only by Google
  Play, which is not used.
- An app may start one [after a reboot and after its own update](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start).
- In Doze the network stops, except for [an app exempted from battery optimization](https://developer.android.com/training/monitoring-device-state/doze-standby).
  Google Play forbids most apps to ask for that; outside it an app may ask. Measured on Android 15 the same day: the network stays open in
  Doze to an app that holds a foreground service, without the exemption too. Google's page does not promise that.
- Samsung puts apps that are not opened [to sleep after about 3 days and to deep sleep after about 16](https://developer.samsung.com/mobile/app-management.html),
  and says foreground services of apps made for Android 14 work as intended from One UI 6. A person can list an app as never sleeping.

## 2. Decision

1. **One link, held by the app.** The app makes a random key for the server it is signed in to and registers it under its sign-in. The key
   opens `/native/phone` and nothing else; the server keeps its digest. The link goes when the registration goes.
2. **The server speaks, the phone answers.** On an idle link the server sends a few bytes every four minutes and the phone answers. One
   wake of the radio serves both directions, and it works while the phone sleeps, when the app's own timers do not run. Where something in
   between cuts a silent link sooner, the app asks for a shorter interval, down to 45 seconds.
3. **News is a row, not a message.** An instance claims a piece of news by inserting a row whose key names it; the insert that fails does
   nothing. The instance that holds a phone's link sends it the rows it has not answered for, looking every second and a half. The phone
   keeps the ids it has shown. So a link that breaks, or moves to the other slot, brings each piece once.
4. **Late news is looked at again.** What waited longer than ten seconds is sent only if it still stands: unread, unanswered, outside quiet
   hours, and not older than a day.
5. **An instance that takes no turns closes its phones' links**, so they move to the one that serves, and an old slot that stays up
   holds none. A phone waits 2 seconds after its first failure and up to 10 minutes after many, with a random part.
6. **What rings is what the screens ring for** (CVL-I18), worked out by the server because no screen need be open. It waits about four
   seconds first: a screen that has the conversation in front marks it read in that time. An agent's call rings the phones besides the one
   screen, unless the words are being watched.
7. **A phone rings until its person signs it out.** A sign-in that only idled out leaves the link. Signing out, being pushed out by a newer
   sign-in, a changed password, a closed account and 30 days without opening the app each end it.
8. **A person can test it** by asking the agent. The answer says for each phone whether it showed the notification, or why not.
9. **Only a kind and an address are sent**, as before. The reason that the text passes Google is gone; the locked screen is not.

## 3. Why

**A customer installs quring and nothing else.** If the phone reaches the server, notifications work, in a closed network too. The price is
paid on the phone: a quiet line that says the app is connected, and some battery.

**7 departs from qrxqnq §4**, which tied the ring to a live sign-in. A phone in a pocket makes no request, so its sign-in idles out within
the deployment's limit, two hours by default. What rings holds no name and no word, and opening it asks for a sign-in again.

**A door of its own**, not the page's `/api/ws`: that one speaks every 15 seconds, which would keep a phone's radio awake, and needs a
token that lives minutes.

## 4. Alternatives

| | What a customer sets up | Closed network | While the phone sleeps | News passes |
|---|---|---|---|---|
| **The app's own link** (chosen) | nothing | yes | at once with the battery exemption; without it, not promised | their server only |
| Firebase, a project each | a Google project and a key | no | at once | Google |
| Firebase, the maker's relay | nothing, but a way out | no | at once | Google and the maker |
| Asking every so often | nothing | yes | minutes to hours late | their server only |

## 5. Limits

- **Battery saving can stop it.** Without the exemption Android promises neither the network nor the processor in Doze, and news may wait until the phone
  wakes. A maker's own saving (Samsung's sleeping apps) can
  end the app in spite of it; the person then lists the app as never sleeping. Someone who stops the app in Android's list of active apps, or
  by force, hears nothing until they open it.
- **iPhone is not possible this way.** iOS keeps no app's link in the background. What is left there goes through Apple:
  [web push to a page put on the Home Screen](https://webkit.org/blog/13878/web-push-for-web-apps-on-ios-and-ipados/) needs no Apple account but a way
  out from the server to `*.push.apple.com`; [Local Push Connectivity](https://developer.apple.com/documentation/networkextension/local-push-connectivity)
  works in a closed network, only on Wi-Fi networks named beforehand and with a right Apple grants an account. Neither is built.
- **What stands in front of the server** must let a WebSocket be idle for a while. Five minutes or more is best; at a minute, a common default,
  the app settles at a shorter interval and uses more battery.

## 6. Consequences

- **`mobile_app.md`** — MOB-C7 and MOB-C8 are what is built. **`sub_session.md`** — SBS-C9 says how a call reaches a phone.
  **`conversation_list.md`** — CVL-I18 names the phone.
- The rules of what rings stand twice, in quring-web and in quring-agent, and change together.
- The app asks once for notifications and once for the battery exemption. With either refused everything else works.
