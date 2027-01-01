# qm99yp. The claude account screen tracks conversation sandboxes, not PR workspaces — Decision Record

> Date: 2026-09-30
> Affects: `../spec/conversation_model.md` I17a · `../spec/claude_agent_harness.md` I18 · [qp0003](qp0003-claude-account-slots.md) §7 · `server/src/controllers/claude-auth-admin.controller.ts` · `web/src/islands/claude-auth.tsx`
> 2026-10-01: §2 (1)'s layout is replaced (moving sessions is the task done most, often many at once, and the account buttons are rarely used): account chips filter one session table, sessions are ticked and moved together from a bar at the bottom, the move reports what it skipped and why, and 계정 관리 (재로그인 · 쉬게 하기 · 삭제 · 추가 · 인증메일) folds away below.

## 0. Summary / TL;DR

The admin screen `/admin/gateway/claude-auth` shows, per account, the conversation sessions pinned to it and their
sandboxes (running / stopped / none). Clicking an account's count opens those sessions, and each can be moved to
another account. The "PR ↔ 계정" list and its move are gone. A move is refused while something runs in the session.

## 1. Context

- The screen was ported whole from the Java page (#624). Its account cards counted "묶인 PR" and its second
  section listed PR workspaces with a manual move (qp0003 §7). That was the unit that held an account when a
  conversation lived in a PR sandbox.
- Since qp0028 and qp0048 the unit that holds an account is the **conversation session**. It pins its slot on the
  session row, and its sandbox mounts only that slot. The screen read none of it, so an admin could not see
  which sandboxes used which account.
- What was left in the PR list was mostly preview rows, which mount no claude slot, plus the gateway's edit
  workspaces.
- There are far more conversation sessions than there were PR previews, so one flat list does not scale.

## 2. Decision

1. **Per account, not one list (decided 2026-09-30).** Each account card shows how many unended sessions are
   pinned to it, and how many of those have a running or a stopped sandbox. Clicking the count opens those
   sessions under the card. Sessions pinned to an account no longer in the list are grouped apart, so none are
   hidden.
2. **All unended sessions with a slot are shown (decided 2026-09-30)**, including those whose sandbox has already
   been removed ("샌드박스 없음").
3. **The PR ↔ account list goes, with its move (decided 2026-09-30).** The gateway's edit workspaces are not shown
   on this screen.
4. **A move changes only the session's pinned slot.** The sandbox is replaced at the session's next turn, which
   sees a different slot label, and the volume is kept. The conversation's record is in the session volume
   (qp0051), so it continues. A record an older session left in the slot is copied the same way the turn's own
   slot move copies it. An admin's choice wins over the assignment rule, as in qp0003 §7: a paused or limited
   target is allowed, and the next turn's own rule then moves the session on.
5. **A move is refused while something runs in the session.** Refused cases:
   - a turn this app slot is streaming or preparing;
   - the session itself says it is running, asking or holding a turn, or has background work. It is asked with
     `status`, which works whichever app slot started the turn.
   - a running sandbox that does not answer `status`.

   Reason: a message that joins a running turn rides the session's pinned slot. If the slot changed in between,
   the sandbox would be replaced and the turn would die. Background work dies the same way — measured
   2026-09-30: three subagents were lost to a slot move (ADR qp0182).
6. **The sandbox states come from one `docker ps -a` by the session label**, not a per-session inspect. This keeps
   the screen's cost flat as sessions grow.

## 3. Alternatives

- **A flat list of every session, as the PR list was.** Dropped: it does not scale to the number of sessions.
- **Keep the PR list for the gateway's edit workspaces.** Dropped. Those workspaces are short-lived
  and speaker-less, and an admin has not needed to move them.
- **Move a busy session anyway, after a confirm.** Dropped: the loss is a running turn or background work, and a
  confirm cannot bring it back.
- **Queue the move for when the session goes idle.** Not needed: the admin sees the refusal's reason and can
  retry.

## 4. Consequences

- The gateway's edit workspaces still pin a slot (I18), but no screen shows or moves them. Pausing their account
  still keeps new assignments off it.
- The check and the pin update are not one step, so a narrow window remains. A turn can start between them on
  the old slot, and a later message that joins it would then ride the new slot and replace its sandbox. This is
  accepted: the window is one `status` round trip, and closing it would need a lock the turn path does not have.
- Sessions that were never ended stay listed until they end, even after their sandbox is removed.
