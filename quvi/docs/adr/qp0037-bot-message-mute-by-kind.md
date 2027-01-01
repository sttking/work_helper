# qp0037. Muting bot messages that arrive in chat, by kind — three groups, a role row only for that role, and turning everything off is not blocked — Decision Record

> Date: 2026-09-23
> Affects: `../spec/console_chat.md` · `../spec/console_push.md` · `../spec/error_notification.md` · `../spec/pr_gateway.md` · `BotMessageKind` · `BotMessageGate` · `BotMessageTag` · `BotMessageSettingsService` · `ConsolePrefService` · the notifications screen
> 2026-09-28: the "백포트 후보" kind is removed — the candidate no longer sends a DM
> Partly superseded 2026-11-10: the 검수 기준 제안 and 백포트 규칙 제안 kinds are gone.

## 0. Summary / TL;DR

Messages the bot sends to a person **first** (things that arrive in the chat main timeline or on the notifications
screen without the person asking) get a kind, and each person **mutes them by kind** in the settings section of the
notifications screen. Muted, that kind is not created for that person at all — it is not left in chat and there is no
push. The kinds fall into three groups: **내 일** (I am the party concerned), **역할** (things that come because of a
membership, such as the review group or the issue assigners) and **관리자** (web_admin). The rows of the role and admin
groups are visible only on the screen of someone who holds that role. The review request card cannot be muted. Even if
everyone who would receive a kind mutes it so that it reaches nobody, it is not blocked and only a warning is logged.
Each row shows "최근 7일 N건" to give grounds for deciding whether to mute.

## 1. Context

- The #487 deploy of 2026-09-23 changed the destination of error notices from the Google Chat error notice room to **the
  chat main timeline of each of the 6 admins (web_admin)**. That afternoon 5 errors × (a body + an acknowledgement card)
  went to every admin, and one of the admins asked for "a setting to stop error notices coming to the main
  chat" (#514). That person is an admin and also a C-level reviewer and an issue assigner, so they were receiving
  candidate cards and merge-waiting announcements too — counting the bot messages that reached their main timeline that
  day from the production DB gave 10 assignee selection cards, 7 backport candidates and 5 errors.
- There were only two switches. `qplay.error-notification.enabled` is global, so turning it off stops the other admins
  receiving them too, and it needs a restart. The notifications screen's "알림 받기" turns off **push only** —
  chat messages still pile up. The problem was the messages piling up.
- A stored chat message had no "what kind it is", so "what and how much am I receiving" could not be counted.

## 2. Decision

1. **The kind is attached by the sending site.** The sending site of a message the bot sends first opens a kind scope, and
   bot messages stored within it carry the kind. The send facade's signature is not extended — a bot message goes from the
   sending site through to storage synchronously on the same thread. A bot message stored outside the scope, such as the
   answer to a command, has no kind (and is not something to mute).
2. **Muting is one gate.** A site that sends the same thing to several people passes the recipient list through the gate and
   drops those who muted it, and a site that sends to one person asks before sending. The gate is a layer that does not
   create the message, so nothing is left in chat, in push or on the notifications screen. It is a different layer from the
   push gate and the two are independent.
3. **Three groups, with a role row only for that role.** 내 일 (issue notices · backport candidates · the review request
   card) / 역할 (the merge-waiting announcement · batch merge results · review criteria proposals · backport rule proposals ·
   the deploy request card · the issue assignee selection card) / 관리자 (error notices · final review failure). The grounds
   for deciding a role are the same as the grounds on which the sending site picks recipients — the review group is the group
   and active flag on the people roster, the assigners are a setting, and admins are a marker on the roster. So "the rows you
   see = the kinds you actually receive".
4. **The review request card cannot be muted.** The row is shown but instead of a switch it says "끌 수 없음". The way to
   take a break is the waiting pool on the 인원 screen — a state where the assignment happens but only the card does not
   arrive must not be created (decided 2026-09-23).
5. **Everyone muting it is not blocked — only warned.** For kinds whose recipients are a whole role, such as error notices,
   deploy requests and assignee selection, everyone muting means it reaches nobody. Rather than locking the last person, the
   gate leaves a warning log (decided 2026-09-23 — the same as the present handling of "0 admins" for error
   notices).
6. **What cannot be muted gets no kind.** The answer to a command one asked for, the rejection, conflict, CI failure, deadline
   hand-over and request closure of one's own PR, and the notice of a job cut off by a server restart — things where "ending
   quietly is the worst outcome" — are not in the list; they arrive without fail as they always did.
7. **The last 7 days' count on each row.** Counted from the kind marker on stored messages (issue notices from the
   notifications screen table). Messages from before the column existed have no kind, so counts accumulate from the deploy
   onward. **The 7 days is arbitrary.**
8. **The storage form.** Muted kinds are kept as comma-joined names in that person's settings row
   (`console_user_pref.bot_mute`). The kind table is not a separate table but an enum in the code — because adding a kind is
   the same commit as changing the sending site.

## 3. Alternatives

- **Pointing at the global toggle.** The other admins would stop receiving them too, and it needs a restart.
- **Removing the admin marker.** The admin features (people, deploy corrections and so on) would be lost as well.
- **Turning off push only (the existing "알림 받기").** The problem is the messages piling up, so this is not the answer.
- **Making even "내 일" fully mutable.** Rejections, conflicts and hand-overs are things the spec nails down as "must arrive",
  so they were excluded (decision 6).
- **Not letting the last person mute it.** Considered, but "allow + warn" was chosen (decision 5).
- **A kind argument in the send facade signature.** There are more than 100 call sites, which is too large an area to extend at
  once, and most messages have no kind.
- **The kinds as a DB table.** Adding a kind is inseparable from a code change (the sending site).

## 4. Consequences

- One admin muting error notices leaves the others receiving them as before. Role notices too can be received differently per
  person.
- Someone who has muted a kind cannot see its cards, so operations that were only possible from a card (issue assignee selection,
  claiming a deploy request) are done from the screen — the candidate list and the request card rows remain on the screen. A
  deploy request leaves no card row for someone who muted it (and there is nothing to clean up for a card never received).
- If the person who pushed muted the backport candidate card, it goes to the approver by the existing fallback.
- The bot messages that carry a kind are only the 11 kinds of this ADR. When a new sending site is built, if it is "something that
  arrives without the person asking", a kind is added and its screen group decided — without that, it becomes a message that
  cannot be muted.
- The counts start from the deploy, so the first few days are close to 0.
