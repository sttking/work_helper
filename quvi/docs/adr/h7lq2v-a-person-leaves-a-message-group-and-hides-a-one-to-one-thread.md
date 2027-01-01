# h7lq2v. A person leaves a 메시지 group, and takes a 1:1 thread off their own list — Decision Record

> Date: 2026-12-08
> Affects: partly supersedes [m7xq4d](m7xq4d-people-message-each-other-in-the-chat-and-a-vanishing-message-replaces-the-urgent-alert.md) §2 (13) ("No adding or leaving") · `../spec/messages.md` (§2 스레드 · 나가기 · 목록에서 지우기, I1, I17, §4 Reading · Leaving · Live, §5) · `../spec/ui_glossary.md` · `server/src/db/schema/person_message.ts` · `server/drizzle/0187_person_thread_leave.sql` · `server/src/db/repositories/PersonMessageRepository.ts` · `server/src/modules/messages/PersonMessageService.ts` · `server/src/controllers/messages.controller.ts` · `web/src/messages/`

## 0. Summary / TL;DR

The 메시지 screen had no way to remove a thread: a group a person no longer belonged in kept pushing to them, and a 1:1
stayed on the list until its last message passed 7 days. Now a person **leaves a group** (나가기) — they are no longer one
of its people, and the others see "<이름>님이 나갔어요" — and **takes a 1:1 off their own list** (목록에서 지우기) — it
comes back, with only what is sent after, when either person writes again. Nobody's words are deleted by either.

## 1. Context

- m7xq4d (13) settled the smallest group that works: "No adding or leaving". A thread's people were fixed when it began,
  and the group lookup keyed on them.
- A group whose talk is over, or one a person was added to by someone else, keeps sending them pushes and counts; the
  only way out was to wait for 7 days of silence.
- A 1:1 has only two people. Taking one of them out would leave the other writing to nobody, and the next message between
  the two would look for that same thread (I1).

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) A group | 나가기: the person is no longer one of its people — no list row, no 메시지, 휘발 메시지, push, toast or count from it, and reading it answers as for anyone not of it | decided 2026-12-08 | Leaving is for stopping what comes |
| (2) A 1:1 | 목록에서 지우기: off that one person's list; they see in it only what is sent after; it comes back when either of the two writes, the same thread; the other person sees no change and no line | decided 2026-12-08 ("only after they hid it", so a hide is a clean slate) | The other person's talk is theirs; a 1:1 has no one to leave to |
| (3) What the others see | A line "<이름>님이 나갔어요" at the time they left, shown 7 days like a 메시지. Drawn by the screen from the member row's time of leaving — no system message is stored | decided 2026-12-08 (the shape: a time on the member row, the smallest that fits) | A system message would be a fourth kind every read, count and cleanup must skip |
| (4) Who the group is after | The people still in it: its lookup key is rebuilt from them, so sending to the first people again starts a new thread. A group stays a group however few are left, and a 1:1 is looked for only among threads nobody left | decided 2026-12-08 | Otherwise the leaver silently rejoins, or two left in a group are taken for a 1:1 |
| (5) Coming back | Only by someone sending to people that include them — a new thread or another of those people's. No one is ever added to a thread | decided 2026-12-08 | The smallest group that works stays: no adding |
| (6) What the leaver sent | Stays for the others until its own 7 days | decided 2026-12-08 | Their words are part of the others' talk |
| (7) The leaver's 예약 there | Taken back on leaving, and on 목록에서 지우기 too | decided 2026-12-08 (group); the 1:1 follows it — a 예약 left there would keep the thread on the list and could no longer be reached to cancel | A 예약 must not arrive from someone no longer there |
| (8) 휘발 메시지 receipts | Kept — the audit record (m7xq4d (11)); a leaver opens nothing of the group any more | decided 2026-12-08 | The audit record is never deleted |
| (9) Asked first | A confirm before either, saying what it does; done, the screen goes back to the list | decided 2026-12-08 | Neither can be undone by the person |

## 3. Alternatives

- **Delete the thread for everyone.** Rejected: it removes the others' words, and a 메시지 already goes by itself in 7 days.
- **Hide only, for groups too.** Rejected: leaving is wanted to stop new messages, which a hide would not.
- **A system message row for "나갔어요".** Not chosen: every read, count, unread list, reply, reaction and cleanup would have to
  tell it apart; a time on the member row says the same with nothing else to skip.
- **Keep the group's lookup key as it began.** Rejected: a send to the first people would land in a thread the leaver is
  no longer of — they would get nothing, or would have to be added back silently.

## 4. Consequences

- **Leaving is one-way.** A person who left comes back only by a new send that includes them, which never reaches the thread
  they left; a group's people never grow.
- **The member row of a person who left stays until the thread goes** (its line is shown 7 days): it is what keeps a group
  two are left in a group. It is deleted with the thread when no message is left (m7xq4d (15)).
- **A group with one person left** stays readable to them until its messages expire; sending into it is refused, as for
  any thread none of whose other people can receive (I1).
- **The 휘발 메시지 audit is unchanged**: a leaver's receipts stay; one they never opened stays unopened, so its words go at
  7 days rather than when everyone else opened it.
- **For whoever took a 1:1 off their list**, a reply there to an older 메시지 reads as 삭제된 메시지 — to them only.
