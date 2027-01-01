# u26hzw. A time zone of one's own: this browser's unless the person pins one on the 설정 screen — Decision Record

> Partly superseded 2026-10-24: a pinned zone also moves the person's 받을 시간대 and morning summary (§2 what does not follow).
> Date: 2026-10-06
> Affects: `../spec/ui_ux.md` (I7a, I7c) · `../spec/fleet_watch.md` · `server/src/db/schema/console_user_pref.ts` · `server/drizzle/0051_console_time_zone.sql` · `server/src/modules/console/ConsolePrefService.ts` · `server/src/console/frame.ts` · `web/src/lib/{time.ts,ZoneNote.tsx}` · `web/src/settings/` · `web/src/islands/{usage-row.tsx,usage-history.ts}` · `web/src/triggers/Triggers.tsx` · `web/src/announcements/Announcements.tsx` · `web/src/chat/cards.tsx` · issue #1140

## 0. Summary / TL;DR

Every time the console draws from an instant is read on the wall clock of the browser it is drawn in — unless the person
pinned a zone on the 설정 screen, in which case that zone is read on every device. Nothing is pinned for anyone until they
choose; nothing is written for them. The zone moves only how a time is shown: what is stored, the rules that run on Seoul
time, and the text the server or the agent writes are untouched.

## 1. Context

- The console showed every time in Seoul, whatever zone the person sat in. A person working from Cambodia read every
  time two hours ahead of their clock (#1140).
- The spec said "in Seoul time" (I7a), but Seoul was never a product decision. It was an implementation consequence:
  the server wrote a page's first times and could not know the browser's zone, and the islands were made to match.
  The earlier first-screen time decision settled the format and the clock, not Seoul as the zone everyone reads. The console is used from outside
  Korea, and will be more, so its display times have to work in other zones (#1140, settled 2026-10-06 as a defect).
- The boundary of #1140 is display only, and this record keeps it: how a time is shown, nothing else.
- "The server's first-paint times" are the text the server writes into a screen (홈's deadline sentences, the admin
  screens' clocks, dojo's and quvi-link's 'since'); they are out of scope here and stay Seoul. Every time this record
  reaches is drawn by the browser from an instant the server sent — so the browser's zone is known before the first such
  time is painted, and nothing is drawn twice.
- Every stored time is an absolute moment (`timestamptz`), so showing it
  in another zone is a formatting choice, not a data one.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| What follows the zone | Every time the console draws from an instant: the 스탬프 of I7a, a time inside a sentence (I7a), and the screens that fixed Seoul on their own — the Claude 사용량 chips' reset time and the trend chart's axis, the trigger list's times | the fix boundary of #1140: every console-drawn time, and nothing the server writes |
| Nothing pinned | The zone of the browser the page is open in. Every existing account is in this state (the column is null), and stays so until the person chooses | **this record's choice** — the earlier first-screen time decision settled nothing about the zone, and the issue left the choice open. A person abroad is right at once, a person in Korea sees no change, and the console writes no preference nobody asked for |
| Pinning | One zone chosen on the 설정 screen from the zones the browser knows (the IANA names, with this browser's own and the one already pinned always among them), stored on the account and read on every device. Choosing "이 브라우저의 시간대 따르기" unpins | the full list over a curated one, so no one's zone is missing — arbitrary |
| When a pin is written | Only when the person chooses one. Opening a page never writes a zone | the settings screen's rule since qp0190: a setting is the person's act |
| What the server checks | That the name is an IANA zone its clock can format in, no longer than the column; a fixed offset (`+09:00`) is refused | the browser owns the list, as `shortcuts.js` owns the actions; an offset names no place and the picker never offers one |
| A pinned zone this browser does not know | Drawn in the browser's own zone, not an error; the 설정 screen still lists it | a name pinned from another browser must not break every screen |
| An input of a date and time | `datetime-local` inputs — a trigger's one-time run, an announcement's 게시 기한 and a poll's 마감, a chat card's date-and-time field — are read by the browser on its own wall clock, as before. When another zone is pinned, a note under the input says which zone reads it and which the screen shows | how an input is read is not display; changing it would move when a trigger fires |
| What does not follow | How a time is stored; the rules that run on Seoul time — trigger cron schedules ([tr1g8k](tr1g8k-a-trigger-starts-a-conversation-session.md)), the gateway's business hours, the daily jobs, the 받을 시간대 hours; the text the server writes into a screen; what the agent writes in its answers ("13:24 KST") | the issue's boundary — a display setting does not move when something happens, and the server's text was already outside that decision |

## 3. Alternatives

- **A. Seoul for everyone who has not chosen, as the old behaviour.** The first draft of this record. Rejected: it keeps,
  now as a chosen default, the implementation-specific behaviour that #1140 is about, and makes every person outside
  Korea find a setting before the console works for them. It would have been a compatibility choice with no decision
  behind it — the earlier first-screen time decision settled nothing about Seoul.
- **B. On first use, write the browser's zone into the account and pin it.** A person abroad is right at once, as with
  the choice taken. Rejected: it writes a preference the person did not choose, from whichever device happened to load
  first; someone with a phone and a laptop in different zones is pinned to one of them by chance, and every existing
  account gets a row written on its next page.
- **Keep Seoul, marked KST.** Honest, but a person abroad still converts every time in their head.
- **Only the browser's zone, with no pin.** No setting at all. But a person who reads the console from devices in two
  zones could never make them agree, and a person who wants Seoul on a UTC-set machine could not have it.
- **A curated list of zones.** Shorter, but someone's zone would be missing the day they need it, and choosing which
  to include is a decision with no ground.
- **Read the `datetime-local` inputs in the pinned zone too.** Consistent on screen, but it changes what a typed time
  means — when a trigger fires, when a poll closes — which is not display. Open for an issue of its own.
- **Move the server-written times too.** Possible now that the server knows a pinned zone, but outside what was asked;
  each is a screen of its own and the earlier first-screen time decision already left them outside the setting. Open for a later issue.

## 4. Consequences

- Existing accounts migrate with nothing pinned. A person whose browser is set to Seoul sees exactly what they saw. A
  person abroad sees their own clock at once. A person on a machine whose clock is set to another zone than they live
  in (a UTC build box) sees that zone until they pin one — the chat's behaviour before that decision, now on every screen.
- With nothing pinned, the display follows the device: travelling changes it as the device's clock changes, and two
  devices in two zones show two clocks. Pinning stops both; a pinned zone reads the same everywhere, travelling or not.
- No preference is written until the person chooses. The settings screen's first choice is "follow this browser".
- The `datetime-local` inputs keep reading the browser's wall clock. With another zone pinned, the same screen can accept
  a time in one zone and show it in another; the note under each input says so, and only then. With nothing pinned the
  two zones are one and the note never shows.
- The text the server writes (홈's "다음 마감" sentences, the 자동 메모리 list's dates, the admin screens, dojo's and
  quvi-link's 'since' columns) stays in Seoul beside times that follow the zone. A screen can show both until those are
  moved. The agent's own answers may still say "KST"; the setting cannot reach them.
- The Claude 사용량 reset tooltip and the trigger list's times are now written by the console's shared formatter
  (`MM-dd HH:mm`, following the clock too) rather than the browser's locale string; their wording changed with it.
- Relative stamps ("3분 전") do not depend on the zone; the date past a week and what counts as today do.
