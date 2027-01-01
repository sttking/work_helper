# r7xk2p. A customer server takes a device key or a password the server keeps, and control-plane declares who reaches it — Decision Record

> ⚠️ **Partially superseded by ADR [d0aw9x](d0aw9x-the-app-connects-with-a-one-off-key-and-a-short-certificate-not-a-device-key.md)** (2026-11-06) — the device key of a `key` domain (§0, §2 (1), and §2 (3)'s `key` routes): the customer account trusts our certificate authority, and the app connects with a one-off in-memory key and a short certificate from control-plane's issuer; and (2026-11-07) §2 (1)'s "another credential pinned on the device": a person pins no credential in the app, the certificate is a `key` domain's only one. Everything about `password` domains, reach from `ssh-reach.json`, the managers, the relay socket, host keys, login questions, the waits and the record stands.

> ⚠️ **Partially superseded** (2026-11-07) — the off states for an absent reach file or account key (§2 (1)): both are required, and the app server does not start without them; and §2 (3)'s `jump`/`password` route from the app server with its own key on the jump VM: the app server holds no such key, and the person's app relays that route too, entering the jump VM with its own certificate and forwarding to the domain's pinned target only, as on `customer_vpn`

> ⚠️ **Partially superseded** (2026-11-08) — who reaches a `customer_vpn` domain: control-plane no longer declares that route, and q-play's list on the domain decides — every release tag creator, and whom one added. The jump route and everything else still hold

> Date: 2026-11-06
> Affects: `../spec/ship_relay.md` · `../spec/native_apps.md` · `../spec/web_auth.md` · `../spec/permission_lists.md` · `../cp_share/deployment.md` · `server/src/modules/ssh/` · `server/src/controllers/ship-ssh.controller.ts`·`ship-relay-mcp.controller.ts`·`ship-app.controller.ts`·`relay.controller.ts`·`customer-servers.controller.ts` · `server/src/modules/ship-relay/` · `server/src/modules/deploy/ShipDomainService.ts`·`ShipAppJobService.ts` · `server/src/auth/session.guard.ts`·`same-origin.ts` · `server/src/config/env.ts` · `server/src/db/schema/ssh_*.ts`·`relay_call.ts` · `contracts/src/ssh.ts` · `web/src/customers/` · `desktop/`

## 0. Summary / TL;DR

Each customer domain says how its SSH account authenticates:

- **`key`** (the default): the person's device key,
  with the session on the person's PC.
- **`password`**: the customer's one shared account, kept on the q-play app server and sealed with `QPLAY_QUVI_TOKEN_KEY`,
  with the session on the app server.

**Who may use a domain is control-plane's declaration**, `/etc/q-play/ssh-reach.json`: a row for that person whose
`host` is the domain and whose route is `jump` or `customer_vpn`. q-play keeps no list of its own. Without the file
every customer-server feature is off for everyone.

The person's row gives the route:

| | `key` | `password` |
|---|---|---|
| `jump` | PC → jump VM → customer, with the device key | app server → jump VM, with this box's key, → customer |
| `customer_vpn` | PC → customer, direct | app server → bytes relayed through the PC's socket → the domain's pinned target |

For a `password` domain the server verifies and pins the host keys and answers the password prompts itself. The person
confirms a first host key and answers an OTP in the app.

What is recorded of a session is its opening and closing and the person's input as far as the remote echoed it, never
the output. Records are kept 90 days.

**The `password` mode is not shipped until control-plane#166 settles.** It stays off by itself until `ssh-reach.json`
carries those routes. Decided 2026-11-06, in conversation and on control-plane#166.

## 1. Context

- A customer gives either **key registration** on its account or **one shared account with a password**. Usually only
  one PC gets the customer's VPN, and that is the only way in that the jump VM cannot provide.
- The first shape of this decision asked each person to type the shared account into their own app. In
  practice the secret passes from person to person, which is what the customer least wants, and nothing records who
  typed what on the customer's server.
- That shape also kept q-play's own allow list per domain. control-plane already declares who reaches which box,
  including the jump VM's grants per project. In its review on control-plane#166, control-plane objected to a second
  access list and to a second way out to customers beside the jump VM. It proposed the reach file, device keys
  declared through quartermaster, and a `customer_vpn` route for the PC-only customers.
- control-plane also read the shape as "customer credentials on the box where the agent runs". They are not. The agent's
  conversations run on q-play-sandbox, while the app server is q-play-app, a separate box. The password is sealed in the
  app server's database with the key that already seals the quvi OAuth grants and registered MCP client secrets.
  The agent asks over MCP and gets results back. A person approves each call in the app, and the password reaches
  neither the sandbox, the conversation nor a tool call.

## 2. Decision

1. **Authentication is per domain, set by a manager.** The domain key is `SHIP_AUTH`, and absent means `key`.
   - **`key`**: the person's device key opens the customer account, and the customer registers the allowed people's
     public keys on it. q-play keeps no secret for the domain. The app may still use another credential pinned on the
     device.
   - **`password`**: the account is a user name with a password or a private key (and its passphrase). When the domain
     names a customer-side jump host, the jump host's account is kept too. The secrets are sealed with the
     `QPLAY_QUVI_TOKEN_KEY` cipher and never shown again or sent to any client, conversation, tool call, log or sandbox.
     Without that key the `password` mode is off and the screens say so.
2. **Reach is control-plane's.** "May this person use customer domain D" has one answer: a row in `ssh-reach.json` with
   `host` equal to D and route `jump` or `customer_vpn`. That answer gates all of these:
   - the agent's tools and relay calls;
   - a shell;
   - the app's delivery list, jobs, reports and package download;
   - `ship_prepare` ([v2k8nq](v2k8nq-the-ship-screen-retires-the-agent-assembles-and-the-app-delivers.md)).

   The ship-relay MCP server is attached to a turn when the speaker reaches at least one domain. Reach is asked at every
   connect and every call. q-play's domain name is control-plane's host name.

   A file that is absent or cannot be read turns everything off for everyone, and the screens say
   "control-plane 선언을 기다리는 중이에요". The file is a declaration, not a measurement: a connect refused on a
   declared host says "아직 반영되지 않았을 수 있어요". The agent switch
   still gates the agent's
   tools.
3. **The route is the person's row.**
   - **`jump`, `key`**: the PC reaches the jump VM, then the customer, with the device key.
   - **`jump`, `password`**: the app server reaches the jump VM with this box's own key (`QPLAY_JUMP_KEY_PATH`; unset or
     unreadable turns this route off) and then the customer. It uses only a forward through the jump account (ProxyJump),
     because that account has no shell. It goes to the row's address as an IPv4 literal, because the jump VM's
     `permitopen` matches literals. The jump VM's host key is pinned as a role of its own. A domain that names its own
     jump host cannot also use this route.
   - **`customer_vpn`, `key`**: the PC connects directly.
   - **`customer_vpn`, `password`**: the app server runs the session through the PC's relay socket, and the PC opens a
     TCP socket only to the domain's pinned target (or its one customer-side jump host). Encryption is end to end
     between the server and the customer VM, so the app sees neither the account nor the plaintext. A jump chain stays a
     `key`-domain feature.
4. **Managers**: the `DEPLOY_REQUEST_RECIPIENT` holders and the configured CTO. They edit a domain's settings, including
   its authentication, set and delete its account, and forget its pinned host key. Who reaches it is not theirs to edit.
5. **The relay socket**: one WebSocket per app at `GET /native/relay`, which the edge passes. It is authenticated like the
   app's other writes: the session cookie, and the origin rule of a write applied to the upgrade. The app's
   first message is `hello`. Text frames carry JSON control messages and binary frames carry `[u32 channel][bytes]`. A
   socket lives on one slot of the blue-green pair, and what needs it runs on that slot. A deploy cuts the socket, and
   that is accepted.
6. **Host keys** of a `password` domain are verified by the server before any secret is sent. Each is pinned per domain
   and role (target, customer-side jump host, control-plane's jump VM) after the connecting person has confirmed its
   fingerprint in the app. A different key, or the pinned key at another address, is refused. Only a manager forgetting
   the pin lets a new key be confirmed.
7. **Login questions**: an OTP is asked of the connecting person in the app. A password prompt is answered by the server
   with the kept password, so the person never types the shared secret.
8. **Waits**: the app has **30 seconds** to open a TCP socket the server asked for, and the server's own connection to
   the jump VM has the same 30 seconds. The person has **2 minutes** to confirm a host key or answer an OTP. Past either
   wait, the connect fails with words for the person. Decided 2026-11-06.
9. **Agent tools on a `password` domain**: the per-call approval in the app is unchanged. After the approval, the
   app asks the server to run the call (`run_call`). The run is claimed once in the database, so two devices or two
   slots run it once. Its outcome is stored and told as an app's result is. `ship_send` there uploads the package the
   server holds and re-checks its size and sha256 on the target.
10. **A person's [앱으로 보내기] on a `password` domain**: after the app's own confirmation, the app sends `ship_send`
    over its socket, and the server performs the same upload and re-check. The press is the approval, so no relay call
    row is made. The session record keeps the press as a command.
11. **A person's terminal on a `password` domain**: a shell whose session runs on the server, shown as a pty over the
    socket. Port forwarding is a `key`-domain feature.
12. **The record** of a `password` session keeps:
    - its opening and closing (person, device, domain, shell or relay call);
    - each tool call's exact tool and arguments;
    - a shell's input, a line at a time, **only if the remote echoed every printable character of the line**. Otherwise
      the record holds the marker `[숨김 입력]`, with no content and no length.

    It **never** keeps the output. Records are kept **90 days** and then deleted by the daily sweep on the slot whose
    scheduler is on. They are stored in the DB only, with no screen.
13. **The `password` mode is not shipped until control-plane#166 settles** on whether this shape holds. No switch is
    needed: until `ssh-reach.json` carries `jump` or `customer_vpn` rows for customer hosts, and the jump route has its
    key, nobody can connect.

## 3. Alternatives

- **A q-play allow list per domain** (this decision's first shape). It would be a second access list beside
  control-plane's, for the same question. Dropped.
- **Hand the shared password to each person once, from control-plane's age store** (control-plane's alternative 2).
  Everyone who receives it knows it, and nobody's use of it is recorded. Keeping it on the server is what prevents that.
- **Key registration only** (control-plane's preferred alternative). Some customers give only a password. Both modes stay,
  and `key` is the default.
- **The PC as a tunnel for the sandbox** (an earlier rejected shape). It would open the customer network to q-play for as
  long as the tunnel is up. The `customer_vpn` relay opens one socket to one pinned address per channel, which the
  server asks for and the app refuses for any other address.
- **Record every input as sent** (the earlier shape). A `sudo` password typed at a shell prompt would be stored. Deciding
  by what the screen echoed keeps it out.
- **Unbounded waits** (the earlier shape). A connect waiting on a question nobody answers would hold its channel and its
  record open with no end.
- **A key of its own for these secrets.** It would be one more secret to place and rotate, for the protection the quvi
  grants already have.
- **A screen for the record.** Decided against: the CTO reads the table.

## 4. Consequences

- **A `password` domain's session is a network path from the app server to one customer address**, through the jump VM
  or through one PC. What bounds it:
  - the addresses: the reach row's address or the domain's pinned target;
  - the pin on both sides;
  - reach and authentication asked at each connect;
  - the host keys pinned on the server.
- **The shared secret is in the q-play DB, sealed.** A copy of the DB without the key opens nothing. Losing the key loses
  the accounts, and a manager enters them again.
- **A secret can still reach the record by chance**: when its characters happen to appear, in order, in output that
  arrives before the next line break. That is the price of deciding by the screen rather than by guessing at prompts.
- **A deploy ends every server-side shell.** The person opens it again.
- **Before control-plane delivers the file, no one uses any customer domain.** That includes `ship_prepare` and the
  app's delivery.
- **Technical limits, not policy, and arbitrary pending confirmation**:
  - a WebSocket frame of 1 MiB;
  - a command's output captured up to 4 MiB before the 16 KB cap;
  - a shell line recorded in pieces of 4096 characters;
  - the account fields' lengths;
  - the retention sweep at 04:50 Asia/Seoul.
