# v2k8nq. The ship screen retires: the conversation agent assembles a package and the desktop app delivers it — Decision Record

> ⚠️ **Partially superseded** (2026-11-09) — 배포 요청 수신 and 릴리즈 태그 생성 are one scope, 배포 관리자 (`DEPLOY_MANAGER`); what either did is the deploy manager's. Everything else holds

> ⚠️ **Partially superseded by ADR [d0aw9x](d0aw9x-the-app-connects-with-a-one-off-key-and-a-short-certificate-not-a-device-key.md)** (2026-11-06) — §2 (5)'s page: 고객사 서버 at `/customer-servers` is now 서버 at `/servers`, which lists every host the person reaches, internal and customer, and its row is shown to a manager or to anyone with any reach row. What the page shows and lets a manager edit for a customer domain, and the rest of this decision, stand.

> Date: 2026-11-06
> Affects: `../spec/ship_relay.md` · `../spec/native_apps.md` · `../spec/permission_lists.md` · `../spec/web_auth.md` · `../spec/ui_glossary.md` · `../spec/ui_ux.md` · `../handover.md` · `../cp_share/deployment.md` · `server/src/controllers/ship-console.controller.ts`·`ship-download.controller.ts` (removed) · `server/src/controllers/ship-app.controller.ts`·`ship-relay-mcp.controller.ts`·`customer-servers.controller.ts` · `server/src/modules/deploy/{ShipService,ShipAppJobService,ShipDownloadService,ShipDomainService}.ts` · `server/src/modules/deploy/{ShipActionService,ShipDomainActionService,ShipTransfer}.ts` (removed) · `server/src/modules/ssh/CustomerServersService.ts` · `server/src/db/schema/permission_member.ts` · `web/src/ship/` (removed) · `web/src/customers/` · `web/src/audit/texts.ts`

## 0. Summary / TL;DR

`/ship` retires. Its screen and console routes, the chat-side leftovers of the `/ship` command, the scp delivery from the
server, the public download link and the ship permission scope all go. A ship package is still assembled on the q-play
server as before, but the only way to start one is the conversation agent's
tool `ship_prepare {domain, tag}`, and every package is delivered by the desktop app. The app reads the package from one
endpoint behind the login session and the person's reach to the domain. A new page, **고객사 서버** (`/customer-servers`),
takes over the domain settings and shows each domain's recent ships, with [앱으로 보내기] for an open delivery when the
page is opened inside the app. No button on it starts a ship. Who may use a domain is control-plane's declaration
([r7xk2p](r7xk2p-a-customer-server-takes-a-device-key-or-a-kept-password-and-control-plane-declares-who-reaches-it.md)).
Decided 2026-11-06.

## 1. Context

- `/ship` had three ways to deliver one package: scp from the server, a public download link, and, since
  the ship relay and the domain switch for app delivery, the desktop app. Each
  domain chose one with its keys (`SHIP_TRANSFER`, `SHIP_VIA_APP`).
- **scp from the server** ran with the SSH key in the server account's own `~/.ssh`. To reach domain1 it needed a jump grant
  in control-plane for the q-play-sandbox box key (`ansible/inventory/host_vars/jump.yml`, key file
  `vm/q-play-sandbox.pub`, project `domain1`). That made a q-play box a holder of a path into a customer network, which
  control-plane's review of the SSH work (control-plane#166) objects to.
- **The public link** (`/ship-dl/<token>`) handed an 800 MB package of a customer's release to anyone holding the address
  for 72 hours, outside the login.
- **Who may ship** was a permission list of its own, `SHIP_OPERATOR`. Who may act on a customer server
  through the app is a different question, and r7xk2p now answers it from control-plane's declaration. Two lists would
  answer one question twice.
- The desktop app and the conversation agent together already do the whole job. The agent picks the release, the app
  downloads, uploads and re-checks the package, the agent runs `load.sh` and reads the logs, and a person approves each
  step in the app. The screen and the chat command had become a second way to do the first step.

## 2. Decision

1. **What goes.** The 반출 screen and its `/ship/*` console routes; the chat-side `/ship` leftovers (the confirm and cancel
   cards, the domain card dialog); scp delivery from the server and its use of the server's `~/.ssh`; the domain keys
   `SHIP_TRANSFER` and `SHIP_VIA_APP` (a file that still has them is read without them, and the next write drops them);
   the public `/ship-dl/<token>` link; the `SHIP_OPERATOR` permission scope. A custom migration deletes the existing
   `SHIP_OPERATOR` rows.
2. **What stays: the assembly**, started only by the agent tool **`ship_prepare {domain, tag}`**. The call checks the
   domain and the release, records the ship and answers at once with the ship record. The record is an app delivery from
   its start (`via = app`). Assembly runs in the background, one package at a time. When it is done the record waits at
   the stage `WAITING`, and the package's name, size and sha256, or the failure, reach the conversation later as a turn
   marked as the app's. The call is allowed only when control-plane declares the speaker to reach the domain and the
   domain's agent switch is on, which are the checks on every agent tool.
3. **The package is kept 72 hours** (the number the public link had)
   and leaves the server for a device only through **`GET /ship/app/jobs/:id/package`**. That endpoint needs the login
   session and the person's reach to the record's domain, and it honours a byte range so a cut download resumes. For a
   `password` domain (r7xk2p) the server reads the package from its own disk.
4. **Every domain is delivered by the desktop app.** There is no "deliver with the app" switch any more. The agent switch
   stands.
5. **고객사 서버 (`/customer-servers`)** is a 더보기 row and a rail row. They are shown to a manager and to a person
   control-plane declares to reach at least one customer domain. Hiding the row only controls what is shown: the page
   answers each person only what they may read. For each domain the page shows:
   - the target host, directory and jump host;
   - how the domain authenticates;
   - the server-held account (write-only);
   - the agent switch;
   - forgetting the pinned host key;
   - who reaches the domain, read-only and from control-plane's declaration;
   - the ten newest ship records.

   Opened inside the desktop app, an open delivery also has **[앱으로 보내기]**, which only asks the app to open its own
   confirmation. **No button on the page starts a ship.**

   **Managers** are the `DEPLOY_REQUEST_RECIPIENT` holders and the configured CTO. They see every domain, register one and
   edit everything on it, including how it authenticates. Anyone else sees only the domains they reach, read-only.
6. **A domain's name is control-plane's host (project) name**, so the reach rows (r7xk2p) find it.
7. **The jump grant for the q-play-sandbox key goes unused**: nothing in q-play connects with it any more. Removing it is
   control-plane's.

## 3. Alternatives

- **Keep `/ship` beside the agent.** That would mean two ways to start a ship with two sets of checks and messages, and
  scp still needs a q-play key that reaches into a customer network.
- **Keep the public link for a site with no one running the app.** Every customer domain is now reached by people
  control-plane names, and they have the app. A bearer link outside the login was the weakest part of the old delivery.
- **A [반출 시작] button on 고객사 서버.** That would bring back a second starting surface with its own checks. The
  conversation is where a release is chosen and where the outcome is reported.
- **Keep `SHIP_OPERATOR` for `ship_prepare`.** That would be a second list of who may act on a customer server, beside
  control-plane's declaration. One answer is enough, and control-plane owns it.

## 4. Consequences

- **Shipping now depends on the agent switch.** `ship_prepare` is an agent tool, so a domain whose agent switch is off
  cannot be shipped to until a manager turns the switch on.
- A domain that nobody control-plane declares can reach gets no ship. Before control-plane delivers `ssh-reach.json`,
  no domain gets one.
- An existing ship record keeps its package token in the column that used to hold the link. A record from before this
  change holds a `…/ship-dl/<token>` address, which is read by its last segment.
- The 감사 로그 screen's ship history stays. Its rows now come from `ship_prepare` and the app's reports.
- The permission page loses the 반출 card. The deploy request recipients answer for customer servers too, along with
  the deploy requests they already receive.
- A chat message typed as `/ship` is plain text for the conversation, as every retired slash command is.
