# t8yd4c. The desktop app draws its tray menu on Windows, and dresses the installer it has — Decision Record

> Date: 2026-12-29
> Decision: on Windows the tray's menu is a small window of the app's, made from the same Electron menu, which is shown instead
>   whenever that window does not answer at once. The installer stays electron-builder's one-click script; its one window, and the
>   uninstaller's question, take the console's colours through the macros that script leaves open.
> Rejected: keeping Electron's menu and only tidying its rows — it takes light or dark and nothing else; an installer with pages — it asks
>   what nobody needs to answer; an NSIS script of our own — electron-builder then no longer makes the uninstaller.
> 영향 도메인: app_shell

## 1. Context

The windows of the app had taken the console's look (ADR h4vq8n). Two things a person sees had not: the menu on the tray's icon, and
the window that installs the app, which was a grey box, with a system box for removing it.

On Windows Electron draws the tray's menu itself, with Chromium's menu, in light or dark as the app says. It has no hook for colours, shape, font or
pictures drawn in the theme. macOS and Linux show the system's own.

## 2. Decision

1. On Windows a right-click opens a window of the app's own with a bundled page. Its rows are read from the Electron menu built as
   before, and choosing one is that menu item's click, so a row added anywhere, an extension's too, is in both.
2. The page is made when the app starts. If it is not there, or has not laid the menu out in 400 ms, Electron's menu is shown.
3. What a row opens stands under it, not beside it.
4. macOS and Linux keep the system's menu.
5. The installer is dressed in place: electron-builder's banner is hidden and NSIS' own page keeps its bar. The uninstaller asks in
   the same window. A silent run, which every update is, draws nothing and goes the same way as before.
6. The installer follows Windows' light or dark: it cannot know the console's. It speaks Korean, and English on any other Windows.

## 3. Why

- **A window of our own costs** what a system gives for free: the keyboard, a screen reader, the place beside the taskbar on any side
  and on screens of different scales, closing when the person presses elsewhere. All of it is finite and can be tested, and Electron's menu behind it means
  that [지금 모두 중지] and 종료 never depend on a page.
- **Under it and not beside it**: a window that is partly transparent takes the presses on its empty part, so a second panel beside
  the first would block what is under it.
- **The macros** electron-builder documents keep its updates of the script. Three things beside them are leaned on, and a test names
  them when a new version moves one.

## 4. Consequences

- **`app_shell.md`** — SHL-C31 and SHL-C32 are new.
- One more renderer process for as long as the app runs on Windows.
- The boxes that say the app is running, or could not be closed, stay the system's: they stand over the window and need an answer.

## Appendix

### Changelog
- **2026-12-29** — Written.
