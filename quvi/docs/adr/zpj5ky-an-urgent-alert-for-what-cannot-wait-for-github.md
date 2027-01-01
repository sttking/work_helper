# zpj5ky. An urgent alert for what cannot wait for GitHub — Decision Record

> Date: 2026-10-01
> Affects: `../spec/urgent_alert.md` (new) · `../spec/console_push.md` (I20a, I29a) · `../spec/console_chat.md` (I19a) · `../spec/web_auth.md` (§5 the audit log screen) · `server/src/modules/urgent/` · `server/src/controllers/urgent-alerts.controller.ts` · `server/src/modules/push/PushGate.ts` · `server/src/modules/console/{InboxService,ConsoleNoticeService}.ts` · `server/src/modules/webchat/WebChatUploadStore.ts` · `server/src/controllers/admin-audit.controller.ts` · `server/src/db/schema/urgent_alert.ts` · `server/drizzle/0024_urgent_alert.sql` · `web/src/notifications/Urgent.tsx` · `web/src/notifications/Inbox.tsx` · `web/src/islands/notifications.tsx` · `web/src/audit/Audit.tsx` · #954
> 2026-10-01: §2 (8) is superseded — [긴급 알림 보내기] is in the 🔔 panel's head; the page it was on is gone.
> 2026-11-12: §2 (1)(2)(8) are superseded by [m7xq4d](m7xq4d-people-message-each-other-in-the-chat-and-a-vanishing-message-replaces-the-urgent-alert.md) — no alert is sent any more; the 휘발 메시지 took over the urgent path, and the alerts already sent run out their 7 days.

## 0. Summary / TL;DR

People still open Google Chat for one kind of work message: the one too urgent to find the right issue and write a
comment on it. Everyday work talk stays on GitHub, whose notifications are enough. For the urgent case there is now a
긴급 알림: sent from the 알림 screen to any employees at once, with long text and files (a capture, a phone photo, a
log). It pushes past the recipients' 받을 시간대 and stands at the top of their 처리할 것. Each recipient replies once
or puts it away. The sender hears of each first open and each reply. The words and files are deleted once every
recipient has handled the alert, or 7 days after it was sent. The replies go at 7 days too. Who sent it to whom, and
when, stays as the audit record.

## 1. Context

- **#954 first framed this as conversations attached to a PR, an issue or a review card, plus a "nudge".** Its owner
  narrowed it (2026-10-01): GitHub's own notifications already carry everyday work talk. What is missing is the message
  that cannot wait for GitHub. If every conversation were allowed, the channel would lose its point.
- **What such a message carries.** It is a capture or a photo taken on a phone, or a long log. It is not a short
  canned phrase. The chat already has an upload store and a composer that takes long text and files (console_chat
  I17, I31, I40).
- **Logs and captures are full of customer data and secrets.** That rules out keeping them as a durable record. It
  also rules out showing them in a phone's lock-screen push.
- **The push gate holds everything outside a person's 받을 시간대** (console_push I20). An urgent message held until
  morning is not urgent.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What it is | A one-off urgent alert to people. It is not tied to a PR or an issue, and it is not a conversation | decided 2026-10-01 | Everyday talk stays on GitHub. This is only for what cannot wait for it |
| (2) Who may send, to whom | Anyone logged in. The recipients are any employees (재직자), several at once, never the sender | decided 2026-10-01 | Urgency does not follow team lines |
| (3) Limits on sending | None. No count, no interval | decided 2026-10-01 | The audit record is the check |
| (4) Push hours | Ignored. 알림 받기 off is still respected, so no push goes then, but the alert still stands in 처리할 것 and the 🔔 count | decided 2026-10-01 | Hours are a preference for ordinary notices. Turning push off entirely is the person's choice |
| (5) Where it stands | At the top of the recipient's 처리할 것 | decided 2026-10-01 | It is the most visible place for a notification |
| (6) Answering | Each recipient replies once. "확인했어요" alone is a reply. A recipient may also put it away (치우기) | decided 2026-10-01 | One reply is enough to unblock the sender, and more than one makes a chat |
| (7) What the sender hears | Per recipient: once when they first open it (it is shown in their 처리할 것) and once when they reply. These are 알림 rows. Their push also ignores 받을 시간대 | decided 2026-10-01 on the two notices; the push hours are arbitrary | The sender is waiting for exactly these. A sender who just sent an urgent alert is awake |
| (8) Where it is entered | A [긴급 알림 보내기] button in the 알림 screen's head. Not in the 🔔 panel | decided 2026-10-01 | No new menu |
| (9) Keeping the words and files | Until every recipient has handled it (a reply or 치우기), and at most 7 days after it was sent | decided 2026-10-01 (7 days) | A handled alert has done its job. 7 days is the upload store's own retention (console_chat I19) and ample for something meant to be seen within the hour |
| (10) Keeping the replies | Until 7 days after the alert was sent. The reply's notice to the sender stays, but its text is replaced | decided 2026-10-01 | A reply is the same kind of content as the alert |
| (11) 처리함 | A handled alert is listed for 7 days, with no words: who sent it and whether it was replied to or put away | decided 2026-10-01 | Same as a settled card |
| (12) A separate page for the alerts | None. The audit log screen lists every alert: who, to whom, when, and what each recipient did. It never shows the words | decided 2026-10-01 | An accountability check, not a second messenger |
| (13) Moving content to GitHub or filebox | By hand, by whoever handles it, before it is deleted. No automatic move and no button | decided 2026-10-01 | Only a person knows what is worth keeping |
| (14) Storing attachments in filebox by default | No | decided 2026-10-01 | filebox keeps project material permanently, needs a project slug, and cannot be edited. The alert is meant to vanish |
| (15) The push's text | The title is "긴급 알림 — <sender>". The body never carries the words | decided 2026-10-01 (on the risk) | The push shows on a lock screen |
| (16) Who sees an attachment | The sender and the recipients, only while the words are kept. An image is shown, and any other file is always downloaded | — | The same reason as console_chat I40: nothing opened on the app's origin |
| (17) The cleanup's cadence | Every hour on the scheduler's slot (first run 7 minutes after boot). Reads stop showing an alert at 7 days whatever the cleanup's timing | arbitrary | The cleanup only empties what reads already hide |
| (18) The audit list's page | 25 rows | arbitrary | The ship list's page |

## 3. Alternatives

- **Conversations on a PR, an issue or a review card (#954's first framing).** These are covered by GitHub and by #942's
  card thread. Making every conversation possible would lose the "urgent only" point.
- **A short canned nudge.** Rejected: what is urgent is a capture, a photo or a log, not "please look".
- **filebox as the default store.** Rejected: see (14).
- **Keeping nothing at all.** Rejected: a push carries a few KB at most and is not guaranteed to arrive. The alert has
  to wait somewhere until it is opened.
- **A per-sender page of sent alerts.** Not needed. The open and reply notices tell the sender what they wait for.

## 4. Consequences

- **A third push path skips the hours.** console_push I20 is no longer the whole rule: the urgent alert's push passes
  only 알림 받기 (console_push I20a).
- **Uploaded files can now leave before 7 days.** A handled alert's files are deleted from the sender's upload store
  at once (console_chat I19a).
- **Once a recipient has handled an alert, its words cannot be read again.** That is the point. The card says so
  before the recipient handles it.
- **No limit on sending.** If abuse shows up in the audit list, a limit is the next decision.
