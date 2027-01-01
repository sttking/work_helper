# m91kyk. The desktop app has no browser of its own — Decision Record

> Date: 2026-12-26
> Decision: the desktop app no longer carries the browser it could draw beside a conversation. A result opens on the canvas
>   and an outside link in the system browser. The server keeps `GET /native/browser` for installed apps, as a sign-in check only.
> Rejected: keeping it until a screen uses it — code that renders outside pages, with its own login store, for nobody;
>   removing the server's path too — installed apps up to 0.4.1 would stop seeing their person as signed in.
> 영향 도메인: app_shell

## 1. Context

The shell came from q-play with a browser of its own: tabs, an address bar and pages drawn over the chat's 브라우저 tab, for
the server's pages, github.com and one preview host the deployment names. It was carried over with the rest of the shell so
that HTML results and previews would open inside the app (#11454). quring's screens never got that tab: nothing in quring-web
calls the bridge that shows it, so it could not be opened.

## 2. Decision

1. The browser goes from the app whole: its views, bar page, preload, bridge member, session, permissions and restart state.
2. The preview host setting (`QUVI_AGENT_NATIVE_BROWSER_PREVIEW_HOST`) goes; a deployment that still sets it is not affected.
3. `GET /native/browser` stays and answers only whether the sign-in is live. The current app asks `GET /native/command-rules`,
   which reads the same cookie, so the path can go once no app up to 0.4.1 is installed.
4. A web preview, if one is needed later, is built on the canvas.

## 3. Why

Each reason it was carried over for is met elsewhere. An HTML result opens on the canvas. Production names no preview host.
An outside link is better in the system browser, where the person is already signed in, than in a second browser with an
empty login store. What was left was the cost: a second set of tabs, shortcuts, permissions and downloads to keep safe and
current with each Electron release.

The path outlives the browser because apps from 0.3.2 took it as their sign-in check: it reads the cookie and does not count
as activity. They read a 404 as "no answer" and keep what they knew, which at the start is "signed out", so the link that
carries remote servers and the network through the PC would never open.

## 4. Consequences

- **`app_shell.md`** — SHL-C9 is removed and its number stays empty. SHL-A3 says why the path is still answered.
- What an older app kept over its restart may name browser tabs; the new app ignores them.
