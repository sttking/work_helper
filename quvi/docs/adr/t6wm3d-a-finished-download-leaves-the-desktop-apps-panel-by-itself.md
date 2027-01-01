# t6wm3d. A finished download leaves the desktop app's panel by itself — Decision Record

> Date: 2026-12-28
> Decision: a download that ended well leaves the panel five seconds later, and the panel with the last one. The menu's 다운로드 lists them again.
> Rejected: the pill that stayed until 끝난 항목 지우기 — people read it as something that had not closed.
> 영향 도메인: app_shell

## 1. Context

The panel came with the shell from q-play. Four seconds after the last download it folded to a pill, and the pill stayed until
끝난 항목 지우기 was pressed, so that a file could be found again. In use the pill was what people noticed: every download left one
more thing to clear, and it covered the corner of the screen until then. The person who asked for this change expected a finished
download simply to go.

## 2. Decision

1. A row that ended well or was cancelled fades out five seconds after it ended; the panel goes with its last row. The time does
   not run under the pointer or while another window is in front.
2. What is under way, stopped or failed stays. A connection cut on the way was drawn as still running, for ever; it now says so and
   offers 재개.
3. The way back to a file is a row in the menus the app already has — the app menu (Ctrl+J, ⌘J) and the tray — not a button.
4. The app reads the console's theme off the page itself. The console told it only on 서버, so elsewhere the panel stood light over
   a dark screen, and an older server's console would never have told it.

## 3. Why

The times were read in the other apps' sources on the day of this record. Chrome closes its partial bubble after 5 seconds, not
while the pointer is on it (`download_toolbar_ui_controller.cc`), and keeps only a toolbar icon, for an hour
(`download_display_controller.cc`). VS Code hides an information notice after 10 seconds, not under the pointer, and waits for the
window to be in front (`notificationsToasts.ts`); the notice stays in its notification center. Both let the notice go and keep the
list somewhere the person goes to. quring has no toolbar of its own to put an icon in, and a new button was not wanted, so the list
is in the menus.

The old reason for keeping the pill, finding the file again, is met by the list and by the downloads folder.

## 4. Consequences

- **`app_shell.md`** — SHL-C22 is new.
- The list remembers the newest 50 ended downloads, since nobody clears it any more.
