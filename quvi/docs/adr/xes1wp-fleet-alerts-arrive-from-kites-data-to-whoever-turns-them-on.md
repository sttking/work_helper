# xes1wp. Fleet alerts arrive from kite's data, to whoever turns them on — and the Claude usage gets a screen here — Decision Record

> ⚠️ **Partially superseded** (2026-11-14) — decision (12)'s "who": the Claude 사용량 page is for admins only. The alerts and who may turn them on stand.
> Partly superseded 2026-10-01: decision (12)'s Claude 사용량 screen as a screen of its own — the usage, its charts and the admin's account management are now one page (who sees the usage is unchanged). The rest stands.
> Partly superseded 2026-10-01: the Claude usage the alerts and the screen read is this app's own poll of its slots, not kite's push — so decision (4)'s feed silence suspends the node conditions only, decision (9)'s notice names the account rather than logged-in nodes, and decision (12)'s 15 s is no longer kite's push period. The thresholds, the edge-triggering and the recipients stand.
> Partly superseded 2026-10-31: decision (3)'s 5-hour window — the Claude usage threshold applies to the 7-day window only; Ultra drops the 5-hour limit. The rest stands.
> Date: 2026-10-01
> Affects: `../spec/fleet_watch.md` (new) · `../spec/console_chat.md` (I39, I39a) · the 알림 screen's settings section · the rail (Claude 사용량) · `server/drizzle/0024_fleet_alerts.sql`

## 0. Summary / TL;DR

kite already pushes the fleet's state into the q-play gateway: every Claude account's usage, and every node's disk,
memory and reporting. This app now reads that state and does two things with it.

1. **Fleet alerts.** It sends a notice when the feed goes silent for 5 minutes, when a node's disk or memory reaches
   90%, when a node stops reporting to kite, or when an account's 5-hour or 7-day usage reaches 99%. A notice goes out
   once when the condition starts and once when it clears, and never while it holds. It goes only to the people who
   turned the new opt-in kind on. Anyone can turn it on, and it is off by default.
2. **A Claude 사용량 screen.** Every signed-in person can see every account, the nodes its login is on, both windows,
   the resets and the age of each value.

kite does not send anything to a person, and it never calls this app.

## 1. Context

- kite's dashboard (`kite.daquv.com`) is where the fleet's state could be seen. It was found awkward to use,
  and nobody is told anything unless they are looking at it. kite has no channel to a person. Its yellow-verb
  notification obligation is only a flag (kite `audit-reversibility` §4).
- **2026-10-01, in chat:** kite's notification-worthy events are to arrive through q-play, "because q-play's
  notices are the fastest". The example given was a node's usage warning. The Claude usage warning should be
  node-scoped: "어떤 node가 쓰고 있는 무슨 계정 사용량 어떤 상태" (which node, which account, which usage, what state).
- The data is already here or on its way. kite's exporter pushes the usage every ~15 s. The gateway
  stores it and re-judges its freshness at read time. The node status follows the same path: the
  kite exporter pushes it and the gateway serves it as `GET /api/v1/fleet-nodes` (the companion gateway and kite
  changes).
- This app already holds a gateway key (`QPLAY_API_KEY`) for the members, the usage and the quvi attributes. It
  already has a notice path that reaches the 알림 screen and push (ADR qp0161).

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Who evaluates and sends | This app, on a timer, active slot only. kite only pushes data, and the gateway only stores it | decided 2026-10-01 | Notices live here; kite stays passive |
| (2) Disk and memory threshold | ≥ 90% | decided 2026-10-01 | — |
| (3) Claude usage threshold | ≥ 99%, on the 5-hour and the 7-day window alike | decided 2026-10-01 | — |
| (4) Feed silence | No new push for 5 minutes → one alert. While silent, no node or usage condition is judged | decided 2026-10-01 | A kite-core or gateway deploy pauses the feed briefly; 5 minutes does not ring for that |
| (5) Node silence | kite's own judgement (`silent`), carried through the gateway | measured (kite core's report-gap threshold, 90 s) | No second definition here |
| (6) Repeat and recovery | Once when it starts, once when it clears, never while it holds. No hysteresis | decided 2026-10-01 | — |
| (7) Recipients | A new kind, `fleet 알림`, in a new 골라 받기 group. Off for everyone until that person turns it on. Anyone can turn it on | decided 2026-10-01 | Stored on its own list (`bot_opt_in`) beside the mute list (ADR qp0037), so neither direction can be set through the other |
| (8) Destination | A bot notice outside any conversation: the 알림 screen plus the person's push settings | decided 2026-10-01 | ADR qp0161 |
| (9) Usage notice wording | Names the logged-in nodes, the account, the window, the %, and the reset. Says the nodes are where the login is, not proof of use | requested 2026-10-01; measured (the data carries only where a login is present) | — |
| (10) Open-condition state | A table, `fleet_alert`, holding one row per open condition | arbitrary (the minimum that survives slot switches) | spec I2 |
| (11) Evaluation cadence | Every 60 s after a 120 s start delay | arbitrary | Four of kite's 15 s pushes, well inside the 5-minute feed window |
| (12) Claude 사용량 screen | Every signed-in person; refreshes every 15 s; a stale row is greyed and tagged with its age | decided 2026-10-01 for who; 15 s measured (kite's push period) | `web_auth.md` I7 |
| (13) A refused view (403) | Unreadable: no alert, no recovery, one log line until it changes | decided 2026-10-01 | The operator grants `fleet_nodes` to this app's key after the gateway change lands |

## 3. Alternatives

- **kite sends the notices itself.** kite has no channel to a person, and kite core keeps zero outbound by design.
  Adding notification logic to kite would also split "what is worth telling a person" between
  two repositories.
- **The gateway evaluates and sends.** The gateway has no people, no notice store and no push. The notices and the
  people's settings live here.
- **A default-on kind with a mute (ADR qp0037's shape).** Every signed-in person would be rung for every node's disk
  until they found the switch. Opt-in was chosen.
- **Repeating a standing condition on an interval.** This was not chosen. Start and recovery only were chosen.
- **Keeping the open conditions in memory.** Every merge redeploys a slot. A fresh process would announce every
  standing condition again, or forget to say one cleared.

## 4. Consequences

- **Nothing is sent until the gateway serves the node view to this app's key.** Until then, only the usage and
  feed-silence conditions work, judged from the usage rows. The operator grants it with
  `service_token.py grant qplay --views members claude_usage member_grades fleet_nodes`.
- **A value hovering on a threshold opens and clears each time it crosses.** Hysteresis was not asked for. If it
  turns out noisy, it is a follow-up decision.
- **A stale account keeps its usage condition open until a fresh value arrives.** That is the price of never sending
  a recovery nobody measured.
- **kite's one-off events are not alerts here.** An execution failure is an event, not a condition; sending it
  reliably needs a cursor that the push does not have.
- **kite-web's usage cards are now duplicated here.** Removing them is kite's decision.
