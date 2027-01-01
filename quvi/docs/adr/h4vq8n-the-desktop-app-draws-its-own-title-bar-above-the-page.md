# h4vq8n. The desktop app draws its own title bar above the page — Decision Record

> Date: 2026-12-28
> Decision: a window's own page is a title bar the app draws, and the console is a view below it. The window buttons stay the system's.
> Rejected: the console drawing up to the window's edge — an older, slow or absent server would leave a window that cannot be moved;
>   padding the console from outside — its screens are laid out by the window's height.
> 영향 도메인: app_shell

## 1. Context

The windows had the system's title bar, which followed the system's colours and not the console's theme. Electron can hide it and
keep the system's buttons (`titleBarStyle: "hidden"`, `titleBarOverlay`), and then the page fills the window up to its top edge.

The page here comes from a server that may be older than the app, slow, or not there at all, and the app draws its approvals over
that page. Something else than the page has to hold the window.

## 2. Decision

1. The window's own page is the title bar, a bundled page. The console, or one of the app's own pages, is a view that starts 36px
   down. A `BrowserWindow` gives its own page the whole window and has no way to make it smaller, so the two could not be the other
   way round.
2. The console gives its colours and nothing else. The app picks black or white for the name and the buttons by contrast.
3. The bar says the product's name, not the page's title. The system still has the page's title for the taskbar and Alt+Tab.
4. It holds for every window of the app, through one function that makes them.
5. The app's own windows follow the console's light or dark.

## 3. Consequences

- **`app_shell.md`** — SHL-C23 is new.
- Code that took a window's `webContents` for the console now gets the title bar. `MainWindow.webContents` and `pageOf(win)` are the
  console. An extension built into the app that reads `window.win.webContents` has to change.
- What Electron does for a window's own page is done by the app for the view: asking before closing, giving the keyboard back,
  following the page's title, reload and developer tools in the menu.
- A window without the system's frame has no menu bar on Windows. The left Alt opens the same menu under the title bar.
- Each window has one more renderer process.
