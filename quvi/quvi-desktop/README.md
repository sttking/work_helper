# quvi-desktop — the shell (Windows, macOS)

A thin Electron shell around the quring web console (q-play #1555). The window loads the remote console
(`QUVI_SERVER_URL`, never `file://`). The shell adds only what the web cannot do: it stays in the tray, shows native
notifications, flashes the taskbar and shows a badge, has the right-click menu for copying and pasting, logs in through the system browser, updates itself, saves downloads
straight to the downloads folder and shows them in its own panel, finds words in the page (Ctrl+F), closes the Canvas tab
in front (Ctrl+W; the window is Ctrl+Shift+W), and relays the
agent's calls to this PC — approved in the app's own windows and judged again here.

It also runs a conversation's **remote servers** (#11558): the agent's `ssh <alias> '<cmd>'` and `scp` in the sandbox
come to this PC as `remote_exec`, `remote_pull` and `remote_push`, and the app runs each over ssh as the person — on a
customer domain whose account is the person's (`key`), from this PC; on one whose account the server keeps (`password`),
the server runs it over bytes this PC relays. Where the issuer is, whose address a certificate must name, who reaches
which host and which GitHub organisation the command rules trust are the server's to say (*What the server reports*).

It also draws the person's own **서버 work space** (작업 공간, #11558) inside the main window, over the room the console's
서버 screen leaves for it: the person's hosts, a tab per server split into panes — each a terminal on the tab's one
connection — its files pane on the same connection, following the focused pane's directory, port forwards and a transfer
queue. An internal box and a `key` domain open from this PC with the same one-off key, certificate and host keys as the
calls; a `password` domain's terminal and files run on the server's session over the relay link. The tray's "터미널" and
the approval window's [터미널] bring a domain's tab forward.

It also draws a conversation's **원격 서버 picker** (`remoteDirs.pick`): the console names the conversation, and the
app lists the servers quring says the person may attach (`GET /api/remote-candidates`), browses the chosen one's
directories on a work space session kept for that conversation, and adds the choice itself
(`POST /api/sessions/:id/remote-dirs`, with the person's bearer token).

What is not here yet — package sends — is still a company-internal extension's; it plugs in through
`src/main/extensions.ts` (see *Seams*).

**What the PC decides itself** (the shell's trust boundary; each is held by a test):

- The server's `auto` is not enough: the PC judges every relayed call again with the rule set of the call kind that claims
  it, and runs it unasked only when both agree (`src/core/ownJudgement.ts`). A command that names secret slots or runs `sudo` is
  always asked, whatever the server or the call kind says. The server's own "remembered" is not trusted — only an approval
  made on this PC counts (`remembered.bin`).
- A secret slot's value goes only to one approved call's stdin and masked in its output; the agent sees the name and the
  length (`src/core/secrets.ts`). A sealed value leaves the PC only as ciphertext to recipients checked against the pinned
  key (`src/core/seal.ts`).
- What the approval window shows is what runs: every string is made visible first (`src/core/visible.ts`).
- The web page gets one bridge, `window.quringNative` (`contracts/src/native.ts`), on the server's own origin and the main
  window only (`src/core/bridgeScope.ts`, `src/core/permissions.ts`). Of the work space it passes a rectangle, a host name
  and colours (`serverSpace`) and gets nothing back; the space is the app's own page on its local session, and its
  terminals, files and forwards never reach the console (`src/main/workspace/workspace.ts`). Of the picker it passes a
  conversation's id (`remoteDirs.pick(sessionId)`) and gets nothing back; every step the picker's page asks is checked
  against what the app read of quring (`src/main/remotePicker.ts`).
- A work space tab's port forward listens on the loopback unless the person writes another address; the agent's calls
  never get one (`src/core/forward.ts`). A file dropped or picked is walked here without following a link out of its
  folder, and a remote name never walks out of the folder it lands in (`src/main/workspace/transfers.ts`).
- The network through the PC opens straight from the PC, never to the company VPN, the PC itself, link-local, a subnet of
  its own non-tunnel interfaces or a public address, and only to a host:port the person approved for that
  conversation (`src/core/pcNet.ts`).
- No SSH key is kept: each connection makes a one-off ed25519 key in memory and asks the deployment's issuer for a
  5-minute certificate, used only when it certifies that key, is valid now and its key ID is the signed-in person's address
  as the server reports it (`src/core/sshKey.ts`, `src/core/sshCert.ts`, `src/core/issuer.ts`). No key file, ssh-agent,
  password or proxy credential of the person's is used. A below-Tier-1 ID token is kept in memory until it expires; a
  Tier-1 host asks the issuer's step-up for every connection (`src/core/idToken.ts`, `src/core/stepUp.ts`). With no
  issuer configured nothing that needs a certificate connects, and the app says so.
- A host key is pinned on first sight, after the person compared its fingerprint, and a changed one is refused
  (`src/main/relay/ssh.ts`, `src/main/hosts/knownHosts.ts`). A `password` domain's relay opens only an address pinned for
  that domain (`src/core/serverPin.ts`), and on the jump route only one the jump VM opens (`src/core/relayDial.ts`).
- A remote call stays in its directory: a command starts with a `cd` into it, and `scp` refuses a path that is not inside it
  once the host has resolved both, symbolic links included; at most 20 MB each way (`src/core/remoteTools.ts`,
  `src/main/relay/remoteRun.ts`).
- A remote command is judged here by the same command rules the server applies (`src/core/commandRules.ts`,
  `src/core/remoteJudge.ts`); the two are held together by the shared cases in `contracts/fixtures/command-rules.cases.json`.

**The language** is the person's, as they set it on the server (`src/main/language.ts`). The console's page is written in it
(`<html lang>`), and the app's windows, menus, notices and what it answers an agent follow that, at once when it changes. Before a sign-in: the one last
spoken on this PC, else the deployment's own (`language` of `GET /api/branding`), else the system's, else English. Everything
the app says stands in `src/i18n/<language>.json`: code calls `say("key", { value })`, a page of `static/` names the key with `data-t`.
A sentence a language does not have is shown in English. A new language is its file and one line in `CATALOGS`
(`src/core/i18n.ts`); the installer (`installer/installer.nsh`, `installerLanguages`) has its few words beside it.

## Layout

| Path | What |
|---|---|
| `src/main/` | Main process: window and navigation rules, login handoff, tray and notifications, updates, downloads |
| `src/main/frame.ts`, `src/core/frame.ts`, `src/renderer/titlebar.ts`, `static/titlebar.*` | Every window: the app's title bar is the window's own page, and the console or a local page is a view under it. `pageOf(win)` is that page; `win.webContents` is the title bar. Its [업데이트] is `src/core/updateButton.ts`, offered by `updates.ts` |
| `src/main/relay/` | The relay: pending calls, approval, decision and result (`relay.ts`); the `/native/relay` socket, and a second one while the server is being replaced (`link.ts`); the network through the PC (`netRoute.ts`); the call-kind seam (`callKinds.ts`); the remote-directory kind (`remoteCalls.ts`, `remoteRun.ts`, `ssh.ts`, `pinning.ts`, `serverPinning.ts`) and its part of the socket (`domainLink.ts`); the delivery kind `ship_send` (`shipCalls.ts`, `ship.ts`) |
| `hold/`, `src/main/pcFiles/holdCheck.ts` | Two of the Windows programs (Rust): they start another program held out of named places, and the check of that on this PC (PCF-C7) |
| `src/main/dictate.ts`, `src/core/dictateKey.ts`, `hold/src/bin/type.rs` | Speaking into another program's window (SHL-C27): the key and the window it began in (main), what a press does (core), and the Windows program that types the text there |
| `src/core/pcLook.ts`, `src/main/pcFiles/{lookText,lookAsk}.ts`, `src/renderer/pc-look.ts`, `static/pc-look.html` | The look through a file before it is read (PCF-I6): what marks it (core), its words from a held helper of its own (`hold/src/bin/files/look.rs`), the one question and the answers kept, the page. `scripts/look/measure.mjs` measures it on made-up papers |
| `src/core/{pcUse,pcUseWords}.ts`, `src/main/pcUse/{useGrants,useAsk,pcUseParts}.ts`, `src/renderer/pc-use-grant.ts`, `static/pc-use-grant.html` | What conversations use of this PC besides its files (PCU): the kinds of things, their words, the grants kept, the one window that asks. A new kind adds its words, its call handler and its stop in `pcUseParts.ts` |
| `src/core/cameraMove.ts`, `src/main/pcUse/camera.ts`, `src/main/relay/pcCameraCalls.ts`, `src/preload/camera.ts`, `src/renderer/pc-camera.ts`, `static/pc-camera.*` | The camera (PCU-I2): the turn in the camera's numbers (core), the small window that takes the picture and shows that it does, the calls |
| `src/main/pcUse/cameraMotor.ts`, `hold/src/bin/camera.rs` | Turning a camera that takes no position (PCU-I11): the Windows program that starts its motor and always stops it, and what runs that program |
| `src/core/{pcShell,powershellRules,bashRules}.ts`, `src/main/pcUse/shell.ts`, `src/main/relay/pcShellCalls.ts` | Commands on this PC (PCU-I5–PCU-I7): the calls' arguments and which commands are asked about (core), the running ones, the calls. `scripts/shell/readParts.mjs` has a real PowerShell read the scripts of the tests again; `QUVI_TEST_PWSH` names one for `test/pcShell.test.ts` |
| `src/core/pcControl.ts`, `src/main/pcControl/{pcControlParts,bar}.ts`, `src/main/relay/pcControlCalls.ts`, `src/preload/hands.ts`, `src/renderer/hands.ts`, `static/hands.*`, `hold/src/bin/hands*` | The screen, mouse and keyboard (PCU-I8–I10, PCU-C6): the request judged (core), the helper's runs and the bar with its stop, the calls one at a time, and the Windows program that takes the pictures, makes the input and watches for the person's hand |
| `src/main/hosts/` | A chain of ssh hops (`hosts.ts`, `chainEnd.ts`), host keys (`knownHosts.ts`), the issuer's certificates (`certificates.ts`) and its pages (`stepUp.ts`) |
| `src/main/remoteDirs.ts` | The remote servers put together: the kind, the link part, the kept connections, the work space, the tray rows, what the server is asked |
| `src/main/workspace/` | 서버's work space: its view and what its page asks (`workspace.ts`), a tab's session wherever it runs (`sessions.ts`), its files either way (`remoteFiles.ts`) and the transfer queue (`transfers.ts`); its forwards are `src/main/relay/forward.ts` |
| `src/renderer/workspace.ts`, `src/preload/workspace.ts`, `static/workspace.*` | The work space page: xterm.js terminals, the files pane, forwards, transfers. xterm.js (`@xterm/xterm`, `@xterm/addon-fit`) is bundled into its script at build time and its stylesheet copied beside it from `node_modules` — nothing is fetched at run time |
| `src/main/remotePicker.ts`, `src/core/remotePicker.ts`, `src/renderer/remote-picker.ts`, `static/remote-picker.html` | A conversation's 원격 서버 picker: what its page asks and what quring is asked (main), quring's answers checked, the alias offered and the breadcrumbs (core), the page |
| `src/core/product.ts`, `src/main/branding.ts` | The product's name and picture, read from the server. A sentence that names the product is written ``said`{product|이|가} …` `` (`{product}` in `static/`); `script/check_product_name.py` refuses one written in |
| `src/main/extensions.ts` | Where an extension plugs in — empty in the shell |
| `src/main/pinStore.ts` | What this PC keeps between runs, encrypted with the OS keychain (`safeStorage`): remembered approvals, approved host:ports, a domain's pinned target (`targets.bin`, `server-targets.bin`) |
| `src/main/signInKeep.ts` | The sign-in over a quit: the session's cookie, encrypted with the OS keychain (`sign-in.bin`), put back at the next start; how long it is good for is the server's to say |
| `src/preload/web.ts` | The only bridge the remote console gets: `window.quringNative` |
| `src/preload/local.ts`, `src/renderer/`, `static/` | The app's own local pages (approval, OTP prompt, sign-in, notices, secret slot, sealing, the issuer's step-up, download panel) |
| `src/core/` | Logic with no Electron in it, covered by `test/` |
| `contracts/src/` | The types the console, the server and the app share: the bridge, the relay socket's shell messages, the call judgement, secrets, seals, remote servers and ssh (`ssh.ts`); the files pane's icons (`fileIcons.ts`, generated from VS Code's Material Icon Theme by `contracts/scripts/gen-file-icons.mjs`, MIT) |
| `contracts/fixtures/` | Data both the app and the server's tests read: the command rules' shared cases |

## What the server reports

The remote servers read these of the server; nothing of them is written in the app.

| Wire | What the app reads |
|---|---|
| `GET /native/ssh-issuer` → `{url, email}` | The issuer's https address (`url: null`: the deployment has none) and the signed-in person's address, which every certificate's key ID must equal. Read for every connection. |
| `GET /native/command-rules` → `{trustedGitOrg}` | The GitHub organisation whose repositories an internal box may clone, fetch or pull unasked; `null`: none. Read after sign-in. |
| `GET /ship/ssh/domains` → `{domains: [{name, reach, …}]}` | The person's reach row per customer domain: the route a `key` domain takes (direct, or through the jump VM, and the addresses it opens). One constant (`SSH_DOMAINS_PATH`, `contracts/src/ssh.ts`); it moves under `/native/` when the server's side is built. |
| `GET /relay/pending` with `x-quring-relay-caps: …,remote` | A `remote_*` call is listed only to an app that says `remote`. The call's `target` (`{host, dir, jumpHost}`) and `auth` (`key` or `password`) come with it. |
| `GET /relay/:id/content` | A `remote_push`'s bytes, read after the path has passed. |
| `GET /relay/pending` with `x-quring-relay-caps: …,ship` | A `ship_send` (`contracts/src/ship.ts`) is listed only to an app that says `ship`: `args` `{name, size, sha256, tag?}` — never the package's address — with `target` and `auth`. |
| `GET /relay/:id/package` (`Range` honoured: 206, 416) | A `key` domain's package, on quring's own origin, after the decision; the download resumes from its `.part`. |
| `POST /relay/:id/report` `{stage, device, error?, remoteVerified?, sentBytes?, resumedFrom?}` | A delivery's stage. Queued on disk and sent in order when quring answers (`core/reportQueue.ts`); 409 once DONE or FAILED was taken. |
| relay socket: `open` (no `net`), `hostkey_confirm`, `prompt`; `run_call`, `hostkey_answer`, `prompt_answer` | A `password` domain: the server's session asks for a pinned address, a host key or an OTP; the app tells it to run an approved call. |
| `GET /native/hosts` → `{available, generatedAt, hosts}` | The person's reach rows: an internal box's call (kind `fleet`), and the work space's host list with each customer row's domain from the line above. |
| `canConnect`, `unavailable` on a `password` domain of the customer domains | Whether the work space may open the domain's terminal and files on the server's session now, and why not. Absent: not opened. |
| relay socket: `shell_open`, `shell_input`, `shell_resize`, `shell_close`, `sftp_open`, `sftp_op`, `sftp_close`; `shell_opened`, `shell_failed`, `shell_output`, `sftp_opened`, `sftp_failed`, `sftp_result` | A `password` domain's work space tab: its terminals and files on the server's session (`contracts/src/ssh.ts`). |
| `GET /api/remote-candidates` → `{candidates: [{host, kind, tier, route, usable, reason, account, defaultDir}]}` (bearer token) | The servers the picker offers; one not `usable` is shown with its `reason` and cannot be attached. |
| `GET /api/sessions/:id/remote-dirs` → `{linked, dirs: [{alias, …}], …}`; `POST` `{alias, host, dir}` → `{ok:true, …}` or `{ok:false, reason}` (bearer token) | The picker reads the aliases taken and whether the app is linked, and adds the choice; a refusal's `reason` is shown as quring wrote it. |
| The console's 서버 screen at `/servers`, calling `serverSpace.show` | Where the work space is drawn. The tray's "터미널" and the approval window's [터미널] open that page and bring the domain's tab forward; a console without it shows nothing there. |

The command rules here and the server's are one rule set: `contracts/fixtures/command-rules.cases.json` holds every
command and path the rules were tested on, with the verdict, the reasons and why a call runs at once, and
`test/commandRules.test.ts` runs them. The server's port runs the same file; a change to the rules changes both and the
cases in one pull request.

## Seams

An extension is built into the app by replacing `src/main/extensions.ts` (an alias in the extension's own build); the shell
never imports one by name. What it may give the shell (every member optional, `ShellExtension`):

- `callHandlers` — **the call kinds**. The shell reads the waiting calls, keeps the line of approvals, draws the window,
  decides, posts the result, lists what runs and what ran unasked, and stops it on [지금 모두 중지]. A kind says, per call:
  whether it claims it (`claims`), its own rules (`judge`, `rememberable`), the plan and what the window shows (`prepare`),
  and how it runs (`run`). A call no kind claims is refused in words. The shell's own remote-directory kind claims first:
  `remote_exec`, `remote_pull` and `remote_push` of any kind but `fleet`.
- `link` — its part of the relay socket: messages the shell does not read, and a domain's channels. The shell's own part
  reads `hostkey_confirm`, `prompt` and the work space's `shell_*` and `sftp_*` first and opens or refuses every domain's
  channel (a domain not pinned here is refused), so an extension's part sees none of them.
  There may be two sockets while the server is replaced: answer on the port a message came with, start what is new on
  `ExtensionContext.link`, and end only that port's things when it drops (`onDown`).
- `tray`, `refresh`, `stopAll`, `signedOut`, `quit`, `handleUrl` — its rows in the tray and its part of the app's life.
  `quring://step-up` and `quring://issuer-login` are the shell's (the issuer's answers) and never reach an extension, and neither does
  `quring://open?path=…&server=…`, the web's [앱에서 열기] (`src/core/openScreen.ts`): it opens a screen of the app's own server and nothing else.

### Console bridge members

The shell builds `window.quringNative` in `src/preload/web.ts`; an extension adds members to it through `src/preload/extension.ts`
(`BRIDGE_EXTENSIONS`, replaced the same way as `extensions.ts`; the preload is sandboxed and one file, so it joins at build time).
An extension's function gets `add(name, member)`, `send(channel, ...args)` and `info`:

- `add` never replaces a shell member. The types come by declaration merging on `QuringNative` (`contracts/src/native.ts`).
- `send` reaches the main process on `ext:` channels only; the page still gets nothing back, as with the shell's members.
  The main half registers `ExtensionContext.onBridge(channel, handler)`: the shell has already checked the sender is the main
  window's page on the server's origin, so a secondary console window cannot reach an extension's handler either. The
  arguments are the page's word — the handler validates them.
- **How a console knows a member is there**: by the member being on the bridge. One that depends on a right (a relay's) is added
  only when the extension's `ShellExtension.bridgeInfo()` says the person has it — read once per page load and handed to the
  preload as `info`; the shell reloads the window when the person's relay right changes.

### Local pages

`LocalPage` is the shell's pages plus the keys of `ExtensionLocalPages`, an empty interface an extension fills by declaration
merging, so `openLocal("target", …)` (also `ExtensionContext.openLocal`) needs no cast. A page is `dist/static/<name>.html` with
its `<name>.js`, and the local preload.

### Building an extension in

`QUVI_DESKTOP_EXTENSION=<dir> npm run build` bundles an extension with the shell. `<dir>/quvi-desktop-extension.json`
(`scripts/extensionManifest.mts`) names, relative to `<dir>`: `main` and `preload` (the modules that replace the two seams),
`pages` (name → script, to `dist/static/<name>.js`), `preloads` (name → script, to `dist/preload/<name>.js`, for a view of its
own), `static` (HTML and CSS copied beside the shell's — never over one) and `external` (packages the main bundle leaves to
`node_modules`). A page or preload may not take a shell's name. The extension reaches the shell's source as `@shell/…` and the
contracts as `@contracts/…`. Packaging the `external` packages into the installer is the extension's electron-builder config's.
`ssh2` is the shell's own dependency, pinned exactly (`src/core/certAuth.ts` reaches into its internals) and left to
`node_modules` by the shell's build; an extension uses that one.

Not seams: the contracts themselves (`contracts/src/`) — an extension's bridge types are its own declaration merges.

## Build

Node ≥ 24.15, npm.

```sh
npm ci
npm run typecheck && npx vitest run
QUVI_SERVER_URL=https://quring.example npm run dist:win   # on Windows → release/quring-Setup-<ver>.exe, .blockmap, latest.yml
QUVI_SERVER_URL=https://quring.example npm run dist:win:linux   # the same files on Linux, without wine
QUVI_SERVER_URL=https://quring.example npm run dist:mac   # on macOS   → release/quring-<ver>-mac-universal.{dmg,zip}, latest-mac.yml
QUVI_SERVER_URL=https://quring.example npm run dist:mac:linux   # the same files on Linux, and a check of them
npm run dist:dir                                              # an unpacked build for the current OS (smoke test)
```

A Windows installer needs the five programs of `hold/` first, built on any OS with Docker:
`docker buildx build --output type=local,dest=hold/out hold`. `dist:win` stops without them.

The macOS app on Linux needs its tools first, built with Docker too (what they are: `scripts/linux/mac-tools/Dockerfile`):
`docker buildx build --output type=local,dest=scripts/linux/mac-tools/out scripts/linux/mac-tools`. electron-builder then makes the app as on a
Mac, but for three steps: `scripts/linux/lipo` joins the two architectures, `scripts/linux/mac.cjs` signs (ad-hoc, as `codesign` did), and
`scripts/linux/dmgbuild` makes the disk image, whose window has no arranged icons. `scripts/macSeal.mjs` checks the result last, and the build fails if
an installed app would refuse it: the index, the zip, the bundle's id and version, and the seal that `codesign --verify --deep --strict`
looks at, computed again. No Mac is in this, so nothing here shows that the app starts on one.

How the installer and the uninstaller look is `installer/installer.nsh`, over electron-builder's one-click script. `test/installer.test.ts`
fails when a new electron-builder moves what it hangs on; look at both windows then, on Windows or under Wine.

A build under another name replaces the app installed before it and keeps its sign-in: `appId`, the `quring:` scheme, the Windows
`.exe`, the release's file names and `productName` in `package.json` (Electron's data folder and keychain entry) stay as they are.
An updated macOS app keeps the file name it was installed under.

The version comes from `package.json`. The release build sets it from the release tag first:
`npm version --no-git-tag-version <semver>`.

## Releasing

**Do not push a `native-v` tag yourself.** A release — the tag and its version — is control-plane's (ADR fqhe6p): one tag is
the auto-update of every app in the company. Control-plane can make the tag by itself once a change to the installer is on main and
`.github/workflows/quvi-desktop.yml` passed there; while that is off, ask control-plane for a release and give it the commit. That
workflow only typechecks, tests and bundles; it signs and publishes nothing. The release's page lists the pull requests that came
since the version before (`script/desktop_release_notes.py`), so a pull request's title is what a reader of that page sees.

Both are built on our own Linux runners. A release does not wait for macOS: when that job fails, the release goes out for Windows alone. A Mac then finds no newer version and says nothing, and the download page has no macOS installer until **Re-run
failed jobs** on the tag's run adds the macOS files to the same release.

`npm ci` runs only the install scripts listed under `allowScripts` in `package.json`.

### Environment variables

| Variable | When | Meaning |
|---|---|---|
| `QUVI_SERVER_URL` | build | The quring server the app opens and updates from. Set it for every release build: the default `https://quring.example` is only a placeholder. Written into the bundle and into the Windows update feed (`<url>/native/update/win`); the macOS app reads `<url>/native/update/mac`. |
| `QUVI_PRODUCT_NAME` | build | The name the installed app goes by — the shortcut, the installer, the list of installed programs, the macOS bundle and its permission prompts; `quring` by default. While it runs, the app says the connected server's own product name instead (`GET /api/branding`) and this one only until the server answers. ⚠ A customer's name never goes into this repository, its variables or a workflow run's inputs: such a build is made outside it. |
| `QUVI_APP_ICON` | build | The path of a square PNG (512 px or more) for the app's icon, in place of the product's own. While it runs, the window, the tray and the notifications show the server's mark, or its favicon, when that is a PNG or a JPEG. |
| `QUVI_SERVER_URL` | `npm start` only | An unpackaged development run may point elsewhere. A packaged app ignores it. |
| `CSC_IDENTITY_AUTO_DISCOVERY=false` | macOS build (optional) | Keeps electron-builder from looking for a signing certificate in the keychain. The config already sets the ad-hoc identity `-`. |

The app contains no secrets and stores none other than what the OS keychain encrypts for it (`pinStore.ts`).

## Run in development

```sh
QUVI_SERVER_URL=http://localhost:8080 npm start
```

## Installing an unsigned build

Neither platform is code-signed. macOS builds are only ad-hoc signed, because Apple Silicon will not start a binary
with no signature at all. They are not notarized.

- **Windows**: SmartScreen warns on the first run. Click **추가 정보 → 실행**. Updates install themselves
  (electron-updater checks the installer's sha512 against `latest.yml`).
- **macOS**: on first open, go to **시스템 설정 › 개인정보 보호 및 보안** and click **그래도 열기**. The app then
  updates itself (ADR m4cq8u, `src/core/macUpdate.ts`): it downloads the zip `latest-mac.yml` names from
  `/native/update/mac`, checks its size and sha512, the bundle's id, version and seal (`codesign --verify`), and replaces
  its own bundle after it quits. Squirrel.Mac is not used — it needs a real signature. This works only where the person
  can write the bundle and its folder (e.g. `/Applications`); an app opened straight from Downloads or the disk image
  runs from a read-only translocated path and keeps telling you about a new version and opening the download page
  `/native` instead. Each update is a new ad-hoc identity, so macOS may ask for the microphone again.

Both platforms check when the app starts, when its window is shown again, after a wake, and every five minutes while it runs (or as often as
the server says, `QUVI_AGENT_NATIVE_CHECK_MINUTES`). On
Windows a version received goes in by itself while nothing is open that a restart would end and the person is not using the app;
two minutes with none of its windows in front are enough (`src/core/idleUpdate.ts`, ADR vk3t9e, a7edte and n8wq3c), and one still waiting at
the end of a run goes in at the next start (`src/main/receivedUpdate.ts`). On macOS the keychain may ask the new version before
it starts, so there it goes in when the person presses [업데이트] on a title bar or [업데이트하고 다시 시작] in the tray or the console, or when they quit —
both work on Windows too. `src/main/restartKeep.ts` carries the sign-in and the windows over the restart. Lines starting with
`[updates]` in the app's log say what a version waits for.

The first start of a new version tells the person what changed, from `src/core/changes.ts`: the pull request that changes something
a person notices adds its key there and its sentence, in their words, to `src/i18n`. No version number is written: an app tells the sentences the
version before it did not have, so a release cut by itself needs nobody to write one. Without a new sentence it tells its number alone.