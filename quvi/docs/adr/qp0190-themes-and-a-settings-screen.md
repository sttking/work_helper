# qp0190. Six themes, chosen on a settings screen that a gear opens; the rail's accounts rise over the avatar — Decision Record

> Partly superseded 2026-11-09: "Where it is chosen" — 설정 is no longer a 더보기 row; the gear (the rail's foot, the account line under 더보기) is the way in. The rest stands.

> Date: 2026-09-30
> Affects: partly supersedes [qp0170](qp0170-the-login-is-google-and-github.md) §2 (1) (the accounts on the rail) · `../spec/ui_ux.md` (I7, I8) · `../spec/web_auth.md` (I17a) · `server/resources/static/js/theme.js` · `server/resources/static/css/console.css` · `server/resources/templates/console/icons.html` · `server/src/console/{frame,island-pages}.ts` · `web/src/settings/` · `web/src/home/More.tsx` · issue #880

## 0. Summary / TL;DR

The console has six themes — 라이트, 다크, Solarized 라이트, Solarized 다크, Dracula, Nord — chosen on a new 설정
screen. 더보기 lists it, and a gear opens it from where the sun/moon toggle was (by 로그아웃 on the rail, at the right of
the phone's top bar). The choice is stored on the device. On the rail, the Google and GitHub accounts moved from two
lines beside 로그아웃 into a card that rises when the avatar is hovered or focused.

## 1. Context

Issue #880 found the light/dark toggle drawn as an empty button: moving the frame to TypeScript kept the button and
dropped its sun and moon icons. It also listed settings spread over the console (the theme by 로그아웃, notifications on
the 알림 screen, the GitHub connection by 로그아웃, the quvi docs in 더보기) and asked where a settings screen would
enter.

On 2026-09-30 more themes were asked for, as developer tools usually have, and for a settings button in 더보기, where
other custom settings could go later. It was also noticed that the 200px rail cut both account lines to "…", which
crowded the toggle out of sight too, and the lines were judged meaningless there: show the account on hover instead.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| Themes | 라이트, 다크, Solarized 라이트, Solarized 다크, Dracula, Nord. The list is `theme.js`'s, one row a theme | decided 2026-09-30 (the three families); the exact color values are the palettes' own, adjusted for contrast — arbitrary |
| Accent | Each palette's own (Solarized blue, Dracula purple, Nord frost), not the company's blue | decided 2026-09-30 |
| Where it is chosen | A 설정 screen: a 더보기 row, and a gear in the toggle's two places | decided 2026-09-30 |
| The sun/moon toggle | Replaced by the gear — with six themes a one-press flip has no meaning | decided 2026-09-30 |
| Where the choice lives | The device (`localStorage`), as the toggle's did; no server state | decided 2026-09-30 |
| Default | Light, as before (ui_ux I7) | unchanged |
| The rail's accounts | A card over the avatar on hover or focus; a dot on the avatar while GitHub is not connected, since the connect link is now inside the card | decided 2026-09-30 (the card); the dot — arbitrary |
| The 알림 settings (알림 받기, 받을 시간대, 이 기기로 받기, 채팅으로 받는 메시지) | Stay on the 알림 screen, beside the notices and chat they govern — not moved to 설정 | decided 2026-10-02 (#880) |
| The quvi docs pick | Stays in 더보기 | not asked — left for later |

## 3. Alternatives

- **Keep the toggle as a light/dark flip beside the new screen.** Two controls for one setting, and the flip would have
  to decide what "the other one" is from Solarized or Nord.
- **Store the theme on the account.** It would follow a person across devices, at the cost of a column, a migration and
  an endpoint; the device was chosen.
- **Keep the company's blue as every theme's accent.** Consistent with quvi, but a Dracula that is not purple is not
  the theme people ask for.
- **A native `title` tooltip on the avatar.** It appears late, cannot hold the connect link, and is not reachable by
  keyboard.

## 4. Consequences

- A theme is a row in `theme.js` plus a block in `console.css` that sets every color token. A block that misses one
  shows the light value there without failing, so a test compares each theme's tokens with the light block's.
- The dark block had never set `--text-on-brand` and was inheriting light's white; it now sets the same value.
- A choice made on the phone does not follow to the PC.
- Rules that care whether a theme is light or dark (the white wordmark is inverted on light, date inputs use the dark
  scheme) read `data-scheme`, which `theme.js` sets beside `data-theme`.
- #880's empty-button defect is gone with the button.
