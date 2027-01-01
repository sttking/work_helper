# nyphx8. The 설정 screen gains the 첫 화면, the 시간 표시 and 단축키, stored on the account — Decision Record

> Date: 2026-10-01
> Affects: `../spec/ui_ux.md` (I7a, I7b, I10) · `server/src/db/schema/console_user_pref.ts` · `server/drizzle/0029_console_display_prefs.sql` · `server/src/modules/console/ConsolePrefService.ts` · `server/src/controllers/{display-prefs,auth,login,island-page}.controller.ts` · `server/src/console/frame.ts` · `server/resources/static/js/shortcuts.js` · `web/src/lib/{time.ts,Stamp.tsx}` · `web/src/settings/` · `web/src/chat/{App.tsx,threads.ts,ThreadInfo.tsx}` · issue #880 · ADR [qp0190](qp0190-themes-and-a-settings-screen.md)

## 0. Summary / TL;DR

The 설정 screen that [qp0190](qp0190-themes-and-a-settings-screen.md) opened for the theme now also holds three settings,
each stored on the account: the 첫 화면 (홈 or 채팅) that `/` and a login going nowhere in particular land on; the 시간
표시 (date and time, or time since; 24- or 12-hour) of every time shown as when something happened; and 단축키 — an
action list with default keys that a person may change, clear or restore.

## 1. Context

- qp0190 made the settings screen "a place other custom settings could go later" and settled only the theme. On
  2026-10-01 three more were asked for — shortcuts a person can register freely, the time display and the first
  screen. Those were remembered as built before; no branch, PR or commit of that work was found on GitHub, so it was
  built again.
- Times were drawn by six formatters: `MM-dd HH:mm` in most screens, `오후 02:32` in the chat (browser time zone),
  `M/d HH:mm` in the 🔔 panel, `10월 1일 오후 02:32` in a conversation's details.
- The console had no keyboard shortcut at all.
- #880's "scattered settings" were judged on 2026-10-01 to be placed on purpose — notification settings
  by the 🔔, conversation settings by the chat, the GitHub connection as part of the login (qp0170). This decision adds
  to the settings screen only what has no such place.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| Where the three are stored | The account: four nullable columns on `console_user_pref`. The theme stays on the device | decided 2026-10-01 |
| 첫 화면 | 홈 or 채팅. `/` goes to `/start`, which redirects to the person's choice. A login whose return address is the default `/home` lands on `/start`; one going elsewhere lands there | decided 2026-10-01 (the two options); the `/start` hop — arbitrary |
| 시간 표시 | Date and time or time since, and the 24- or 12-hour clock, both chosen. Default: date and time, 24-hour | decided 2026-10-01 |
| What follows it | A 스탬프 — a time shown as when something happened (🔔 panel, urgent alerts, 홈, 감사 로그, 아카이브 turns, 공지 and comments, the chat's bubbles and list). A time inside a sentence (a deadline, "…까지", "…에 끝났어요", a conversation's details) stays a date and time and follows only the clock | "3일 후까지" reads wrong — arbitrary split, on that ground |
| Relative format | 방금 / N분 / N시간 / 어제·내일 / N일, then the date past a week; the full date and time on hover | arbitrary |
| 단축키 | Free registration: a person presses the key for an action; may clear it or restore every default. One key per action | decided 2026-10-01 |
| The actions | 홈·채팅·배포·더보기·공지·자동 메모리·설정으로 가기, 새 대화, 대화 검색, 🔔 열기 | decided 2026-10-01 (screens + a few actions) |
| Default keys | Alt+1 홈 · Alt+2 채팅 · Alt+3 배포 · Alt+4 더보기 · Alt+N 새 대화 · Alt+B 🔔 · Alt+, 설정 · `/` 대화 검색; 공지 and 자동 메모리 none | decided 2026-10-01 (Alt, not Ctrl/⌘ + a digit, which the browser keeps for its tabs) |
| Where the list lives | `shortcuts.js`, as the theme list lives in `theme.js`. The server stores only the changes from the defaults and checks their shape | arbitrary |
| Keys while typing | A key with no Ctrl, Alt or ⌘ is ignored in an input; Tab, Enter, Escape, Space and Backspace cannot be one alone | arbitrary |

## 3. Alternatives

- **Store the three on the device, as the theme.** The 첫 화면 is read by the server before any page exists; on the
  device it would need a page to load and then move again. The other two went with it so a person sets them once.
- **Make every time follow the setting.** A relative deadline ("3일 후까지 게시") is harder to read than a date, and
  the sentences around the times were written for dates.
- **GitHub-style two-key sequences (`g h`).** Fewer collisions with the browser, but capturing and storing a
  sequence is more than the request needed; Alt was chosen.
- **Store the whole key map.** A default added later would never reach someone who had saved once. Storing only the
  changes lets new defaults arrive.

## 4. Consequences

- The chat's times change for everyone: the 24-hour default draws `14:32` where `오후 02:32` was, the list's other
  days `09-30` where `9/30` was, and all of them in Seoul time rather than the browser's.
- A relative 스탬프 is computed when it is drawn and does not tick on a screen left open.
- On Linux, Chrome and Firefox keep Alt+1…8 for switching tabs, so those defaults may not reach the page there; the
  person can rebind them. A Ctrl/⌘ combination the browser reserves cannot be taken back either.
- Times the server writes as text (the 자동 메모리 list's dates) and the admin claude 계정 screen's own formatter do
  not follow the setting.
- An explicit return address of `/home` (signed out on 홈) now lands on the 첫 화면 as well — the login cannot tell it
  from the default.
