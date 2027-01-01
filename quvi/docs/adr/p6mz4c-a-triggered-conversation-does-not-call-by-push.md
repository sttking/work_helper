# p6mz4c. A triggered conversation does not call by push — Decision Record

> Date: 2026-12-03
> Affects: `../spec/console_chat.md` (I20) · `../spec/console_push.md` (I19) · `../spec/triggered_conversations.md` (I1) · `server/src/modules/webchat/WebChatService.ts` (`callIfAway`)

## 0. Summary / TL;DR

A message of a conversation the app opened on its own — one whose session's seed key starts with `t:` — does not call
the person by web push. Two calls stay: an inbox card or notice, and a conversation whose key starts with `t:security`.
Only the push is dropped; the message is stored, the unread dot and the `unread` signal are as before.

## 1. Context

- [qp0022](qp0022-console-chat.md) §2-12a made every new bot message call the person by web push when no chat screen is in
  front of them. When almost every conversation was one a person started, that was the answer they waited for.
- Since then the app opens conversations itself: a registered trigger firing, a PR's or an issue's conversation, a
  pipeline step, a conflict fix (`triggered_conversations.md`). Each answer in them rang the phone.
- The CTO's request: "I don't want to set notifications one by one — conversations that ran from a trigger must not
  send me a notification."

## 2. Decision

1. `callIfAway` reads the thread's active session (`findActiveThreadByEmailAndKey`) and drops the push when its
   `seed_from` starts with `t:`.
2. The read happens last, right before delivery, so it costs one indexed read only for a push that would otherwise go.
   When the read fails the push goes as before and the failure is logged at debug.
3. The rule is by the thread's seed, not by who typed: a person's own words in a triggered thread, and the answers to
   them, stay quiet too.
4. Exceptions, which call as before: an inbox card or a notice (`m.inbox != null`, the 알림 screen's own path), and a
   seed key starting with `t:security` (`t:security:`, `t:security-fix:`, `t:security-review:`, `t:security-value:`) —
   a security alert exists to notify its recipients.
5. No setting, no screen, no per-conversation or per-person switch.

## 3. Alternatives

- **A per-conversation mute.** Rejected: it is the "one by one" the CTO does not want, and a new conversation starts
  loud every time.
- **A per-person setting for triggered conversations.** Rejected for now: no one asked for the loud side, and a setting
  is a screen to keep. It can be added without changing this rule's shape.
- **Dropping the push only while the person has not typed in the thread.** Rejected: it makes the same thread loud or
  quiet depending on history; the seed is one fact the app already holds.

## 4. Consequences

- A person learns of a triggered conversation's result by opening the chat (the unread dot is unchanged) or from the
  inbox card the flow raises, if it raises one; a triggered answer that was the only signal is no longer pushed.
- A person who continues a triggered thread gets no push for the answers either.
- The seed key prefix `t:` is read here as a fact about the conversation; a new kind of triggered conversation that
  should ring must use a `t:security…` key or raise an inbox card.
