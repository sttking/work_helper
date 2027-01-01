# d0aw9x. The app connects with a one-off key and a short certificate, not a device key — Decision Record

> ⚠️ **Partially superseded** (2026-11-07) — §2 (7)'s Google re-login step-up: Google's ID token carries no `auth_time` (measured by control-plane 2026-11-07), so a Tier-1 certificate follows the issuer's own page — Google, then a WebAuthn approval on the PC — which the app opens as given, and nothing checks `auth_time` or relies on 2-step in the Workspace admin console; §2 (3)'s open identity: below Tier-1 an unexpired Google ID token, kept in memory and reused until its `exp`; §2 (2)'s principal check: the certificate names the person, and the app checks the key, the validity and the key ID; §2 (4)–(5)'s off and waiting states: the issuer URL, the reach file, the fleet policy and the account key are required, and the server does not start without them; and the app server holds no key to the jump VM — the person's app relays a `password` domain's `jump` route too. Everything else holds, including the one-off key per connection, the 5-minute certificate and one certificate per Tier-1 connection

> Date: 2026-11-06
> Decision: No SSH key or credential on a person's PC opens any connection. For each connection the desktop app makes an ed25519 key pair in memory, asks control-plane's certificate issuer directly for a short-lived OpenSSH user certificate for that key and the one principal it needs, checks it, and connects with the key and the certificate — Tier-1 included, after a fresh Google Workspace login for each Tier-1 connection (the step-up). q-play only tells the app where the issuer is (`QPLAY_SSH_ISSUER_URL`); it never signs and never sees a private key. A customer `key` domain trusts our certificate authority instead of people's keys, and a `password` domain's account stays on the server. The device key, 내 SSH 키, the 내 서버 window, "OS ssh로 열기" and every credential a person could pin in the app (key file, ssh-agent, password, keyboard-interactive, proxy password) and the ProxyCommand are removed, and one console page, 서버, lists every host a person reaches, with [터미널] and [파일] opening the app's own windows.
> Rejected: keep the device key — it sits in OS storage that any program running as the person can open, and every key has to be declared, rendered and revoked box by box; the person's own `~/.ssh` key — readable by the same malware, and the same declaration and revocation toil, for Tier-1 too ("OS ssh로 열기"); credentials pinned in the app for a customer hop — the same file on the same PC; Tailscale SSH — one factor instead of two, headscale becoming the root of SSH authority for the whole fleet, and tailscaled a root SSH server on every box; q-play in the issuing path — a compromised q-play could then obtain a certificate for anyone; a TOTP at the issuer for Tier-1 — a second secret per person to provision, where the Workspace login with 2-step already is one; reusing a Tier-1 certificate across connections — one login would open Tier-1 for its whole lifetime.
> Affects: `../spec/native_apps.md` · `../spec/ship_relay.md` · `../spec/fleet_tools.md` · `../spec/web_auth.md` · `../spec/permission_lists.md` · `../spec/ui_glossary.md` · `../spec/ui_ux.md` · `../spec/business_document_ledger.md` · `../handover.md` · `../cp_share/deployment.md` · `server/src/modules/ssh/` · `server/src/modules/fleet-tools/FleetService.ts` · `server/src/controllers/native-ssh.controller.ts`·`servers.controller.ts` · `server/src/config/env.ts` · `server/src/db/schema/` (`device_ssh_key` dropped) · `contracts/src/ssh.ts`·`native.ts` · `web/src/servers/` · `web/src/nativeapp/` · `desktop/` (`src/core/stepUp.ts`, `src/main/hosts/stepUp.ts`; `osSsh.ts` removed)
> Supersedes: [r7xk2p](r7xk2p-a-customer-server-takes-a-device-key-or-a-kept-password-and-control-plane-declares-who-reaches-it.md) §2 (1)–(3)'s device key for a `key` domain, and §2 (1)'s "another credential pinned on the device" · [v2k8nq](v2k8nq-the-ship-screen-retires-the-agent-assembles-and-the-app-delivers.md) §2 (5)'s page 고객사 서버 at `/customer-servers`, now 서버 at `/servers`

## 0. Summary / TL;DR

- **No key and no credential on the PC, for any connection.** Not the person's own key, not the app's device key, not a
  key file, an ssh-agent or a password pinned in the app. For each connection the app makes a fresh ed25519 key pair held
  only in memory, never written to disk.
- **A certificate per leg, from control-plane.** The app asks the certificate issuer for a short-lived OpenSSH user
  certificate for that public key and one principal:
  - the reach row's `user`, for a person's terminal and files;
  - the row's `agent_user`, for the fleet tools;
  - the jump VM's account, for the jump leg — the same one-off key, its own certificate;
  - the account named in the app's pin, for a customer `key` domain.

  The app checks the answer — its key is the one-off key, the principal is there, it is valid now — before using it.
- **The issuer is control-plane's** ([control-plane#166](https://github.com/daquv-core/control-plane/issues/166)). The
  app asks it directly, as the person. q-play only says where it is: `GET /native/ssh-issuer` answers the URL in
  `QPLAY_SSH_ISSUER_URL`, or off. While it is off, every connection that needs a certificate waits and says
  "인증서 발급 창구를 기다리는 중이에요"; nothing falls back to a stored key.
- **A customer `key` domain** trusts our certificate authority on its account (`cert-authority,principals="…"` in its
  `authorized_keys`), and the one-off key and certificate are its only credential. `password` domains are unchanged: the
  account is held on the server.
- **Tier-1 is included, with a step-up.** The app opens Tier-1 hosts like any other — no "OS ssh로 열기". Before the
  issuer signs a Tier-1 certificate, the person logs in to Google Workspace again in the system browser (`prompt=login`,
  `max_age=0`) with a single-use nonce the issuer bound to that connection's key. The issuer accepts the login for
  **5 minutes** after it happened and signs a certificate valid **5 minutes**; the app uses it for that one connection.
  A reach row that states no tier of 2 or more is treated as Tier-1 for the step-up (fail closed).
- **One page, 서버** (`/servers`), lists every host the person reaches, internal and customer, with [터미널] and [파일].
  Inside the app they open the app's local windows by host name; the page never gets an address, a key, a certificate
  or a byte of the session.

Decided 2026-11-06, in conversation and on control-plane#166. Amended 2026-11-07: nothing on the PC (the OS ssh and every
pinned credential removed), Tier-1 included with the Google Workspace re-login step-up; the numbers 5 minutes / 5 minutes
and the single-use nonce decided 2026-11-07 (delegated by the user), proposed on control-plane#166 — the issuer is
control-plane's, which may change them.

## 1. Context

- Each device had an ed25519 key, kept in the operating system's protected storage, with its public half registered in q-play
  and to be declared on the fleet by control-plane. [r7xk2p](r7xk2p-a-customer-server-takes-a-device-key-or-a-kept-password-and-control-plane-declares-who-reaches-it.md)
  used it for customer `key` domains, and the fleet tools used it too. The declaration path — quartermaster operations that would put device public keys on the fleet —
  was still open on control-plane#166.
- **The PC is the weak point.** A `~/.ssh` private key is readable by any program running as the person. The device key
  is no better: DPAPI and the keychain decrypt for any process of the same user. A stolen long-lived key opens the
  fleet until someone notices and revokes it.
- **Revocation is toil, and not even certain.** Every key has to be declared per box, rendered, and cleared from GCP
  metadata. A removal is complete only when the fingerprint is measured absent from the fleet.
  "I changed my key" and "I deleted it by mistake" are each a reissue request.
- On control-plane#166 the change of direction was proposed in place of the device key declaration path: short-lived
  certificates from an issuer, the boxes trusting the certificate authority (`TrustedUserCAKeys`), principals limited per
  box (`AuthorizedPrincipalsFile`), and customers trusting the same authority on their account.
- The first form of this decision (2026-11-06) still left two things on the PC: Tier-1 was handed to the person's own
  OpenSSH and key ("OS ssh로 열기"), and a person could pin a key file, an agent, a password or
  keyboard-interactive answers for a customer-side hop. A long-lived control-plane key file on a PC is the most dangerous
  thing either path keeps. control-plane answered on #166 that every box, Tier-1 included, and the jump VM come to trust
  only the issuer's CA, and that a Tier-1 principal needs one more authentication on the spot. Its proposal there was a
  TOTP checked by the issuer, because the Google session cookie in the same PC's browser could otherwise be ridden by
  malware to get a certificate.

## 2. Decision

1. **No SSH key and no credential on the PC, for any connection.** For each connection the desktop app makes an ed25519
   key pair in memory. It is never written to disk, and it is shared only by the legs of that one connection. No personal
   key, key file, ssh-agent, stored password, keyboard-interactive answer or proxy password is used anywhere, and neither
   the OS ssh nor a ProxyCommand is ever run — a command the person types could open the connection with their own key
   (`ssh -i …`).
2. **A certificate per leg.** The app asks the issuer for a short-lived OpenSSH user certificate for the one-off public
   key and one principal, and connects with the key and the certificate:
   - a person's terminal and files on an internal host: the reach row's `user`;
   - a fleet tool call: the row's `agent_user` (the fleet tools' account rule is unchanged);
   - the jump VM leg: the jump account, with a certificate of its own;
   - a customer `key` domain: the account named in the app's pin.

   Before using a certificate the app checks that its key is the one-off key, that the principal is among its
   principals, and that it is valid now.
3. **The issuer is control-plane's, and the app asks it directly.** Where the CA key lives, how the issuer identifies the
   person, where principals come from, the certificate's lifetime and the order in which boxes move are control-plane's
   (control-plane#166). The app reaches it through a small interface whose provisional shape is `POST <issuer>/sign
   {public_key, principal, host}` → `{certificate}`, with the person's identity as a bearer token.
4. **q-play only says where the issuer is.** `GET /native/ssh-issuer` answers `{url}` from `QPLAY_SSH_ISSUER_URL`, or
   `{off: true}` when it is unset or not a plain `https://` URL. q-play never calls the issuer, never signs and never
   sees a private key or a certificate.
5. **Off means waiting, never a fallback.** While the issuer is off, or the app cannot obtain the person's identity,
   every internal, fleet and customer `key` connection says "인증서 발급 창구를 기다리는 중이에요". Nothing falls back to
   any stored key.
6. **Customer `key` domains trust our certificate authority, and nothing else.** The customer's account carries one
   line, `cert-authority,principals="…" <CA key>`, and every leg of the pin — a customer-side jump host included —
   connects with the same one-off key and certificate. The pin keeps the target and jump addresses, ports, account names
   and host key fingerprints; none of them is a credential. A customer that will not register the line uses `password`
   (r7xk2p, unchanged): the account stays on the server. A pin an older app wrote with a password, a key file path, an
   agent socket or a proxy user and password is read without them and written back without them. A SOCKS5 or HTTP
   CONNECT proxy is used only without authentication; a
   ProxyCommand first hop is read as a direct connection and written back so (decided 2026-11-07).
7. **Tier-1 is included, with a step-up for each connection** (decided 2026-11-07). A row with `tier` 1 is listed and
   opened like any other; **a row without a tier, or with anything but a number of 2 or more, is treated as Tier-1 for the
   step-up** (fail closed, decided 2026-11-07): [터미널] and [파일], from the PC, with a one-off key and a certificate. "OS ssh로 열기" is
   removed, and the reach file's `app_key` field is tolerated and ignored. The Tier-1 host's own leg (a jump VM leg is an
   ordinary one) first goes through the step-up, whose provisional shape (pending control-plane#166) is:
   - the app sends `POST <issuer>/step-up {public_key, principal, host}` and gets `{nonce, auth_url}` — a nonce the
     issuer binds to that one-off public key, principal and host;
   - the app opens `auth_url` in the system browser only if it is Google's own authorization endpoint
     (`https://accounts.google.com`), and sets `nonce`, `prompt=login` and `max_age=0` on it itself, so the person
     enters their password again even when already signed in. The app's own window says
     "Google 계정으로 다시 로그인해야 해요" while it waits; closing it gives up and connects nothing;
   - the issuer's redirect hands the browser on to `qplay://step-up?nonce=…&id_token=…`, the app scheme the login
     handoff already uses (no loopback listener). The app takes it only for a nonce it is waiting for, once, and only
     when the token's own `nonce` claim is that nonce;
   - the app sends `POST <issuer>/sign {public_key, principal, host, id_token}` with no bearer: the ID token is the
     identity.

   The issuer is expected to check the ID token (signature, `iss`, its own client as `aud`), that its `nonce` is the one
   it gave for this key, principal and host and has not been spent (it is spent now), and that `auth_time` is within
   **5 minutes**; then it signs a Tier-1 certificate valid **5 minutes**. The two numbers and the single-use nonce were
   decided 2026-11-07 (delegated by the user): 5 minutes is the gap between finishing the login and the issuer checking
   it, not a span in which the login can be reused, and SSH authenticates only at connect, so an open session continues
   after its certificate expires. **The app never caches a Tier-1 certificate**: one login, one certificate, one
   connection. 2-step verification cannot be proven by the ID token, so it is enforced for the people who reach Tier-1
   in the Workspace admin console — control-plane's to set.
8. **Removed:** the device key — its generation, its sealed file, the tray's "이 기기 SSH 키" — the 내 서버 window and its
   tray entry, `GET/POST/DELETE /native/ssh-keys`, 내 SSH 키 on the Q-Play 앱 page, and the `device_ssh_key` table,
   dropped by a migration; and (2026-11-07) "OS ssh로 열기" and the app's launcher of the OS ssh, the pin form's choices
   of a key file, a password, an ssh-agent and keyboard-interactive, the private-key file picker, the proxy user and
   password, and the ProxyCommand first hop with the process it ran.
9. **One page, 서버** (`/servers`), replaces 고객사 서버 (`/customer-servers`) and the 내 서버 window. It lists the
   person's rows of `ssh-reach.json` — internal (`vpn`, `jump`) and customer (`jump`, `customer_vpn`) — marked by kind
   and tier, and, for a manager, every customer domain besides. Each row has [터미널] and [파일]:
   - inside the app they call the bridge with the host name only, and the app opens its own local windows — a Tier-1
     row too, through the step-up;
   - in a browser the row says "데스크톱 앱에서 열 수 있어요".

   Customer rows keep their recent ships, [앱으로 보내기] and the managers' settings. The person's fleet tools switch
   moves here from the Q-Play 앱 page. The rail and 더보기 row is 서버, shown to a manager or to anyone with a reach row.
10. **A 파일 window.** The app gains an SFTP window: browse, upload from and download to the PC, rename, delete with a
    confirmation, make a directory. On a `password` domain it runs on the server's session over the relay socket, and the
    server records each operation — never a file's contents — as a command of a session of kind `files`. Elsewhere it
    runs from the PC with the one-off key and certificate.

## 3. Alternatives

- **Keep the device key.** It is a long-lived key in storage that any process of the person can
  open, and each one needs declaring, rendering and a measured revocation on every box. Dropped, together with the
  quartermaster declaration path it was waiting for.
- **The person's own key** (`~/.ssh`), declared by control-plane as today. The same exposure and the same toil, and the
  toil is what people already complained of.
- **Keep the OS ssh for Tier-1** (the first form of this decision). It keeps exactly the long-lived key file for the
  strongest boxes that the decision removes for the others, and a second door beside the CA.
- **Keep credentials a person pins in the app for a customer-side hop.** A password or a key file sealed by the OS
  keychain is readable by any process of the person, as the device key was. A customer that cannot trust our CA keeps
  `password`, held on the server.
- **TOTP at the issuer for Tier-1** (control-plane's proposal on #166). Not chosen for now: a seed per person to
  provision and recover, where a Workspace login with 2-step enforced already asks for the phone. `prompt=login` with
  `max_age=0` makes the browser's existing Google session not enough on its own. The issuer stays free to require more.
- **One Tier-1 certificate for several connections within its lifetime.** One login would open Tier-1 for minutes to
  anything running as the person. A connection per login.
- **A loopback redirect for the step-up** (the app listening on `127.0.0.1`). The `qplay://` scheme is already
  registered and handled for the login handoff; the nonce bound to the one-off public key makes a token caught by another
  program on the PC useless, since that program does not hold the connection's private key.
- **Tailscale SSH** — SSH admitted by VPN identity alone. Considered and not chosen:
  - one factor instead of two (the VPN device, and a certificate that needs a login);
  - headscale would become the root of SSH authority for the whole fleet;
  - tailscaled would be a root SSH server on every box.
- **q-play in the issuing path** (q-play obtains the certificate and hands it to the app). Downstream → control-plane is
  blocked, and a q-play that can obtain certificates can obtain them for anyone once compromised. The app asks the issuer
  itself, as the person; q-play knows only the address.
- **Write the one-off key to disk** for reuse within its lifetime. Nothing is gained that a new key per connection does
  not give, and a file is what the decision removes.
- **Fall back to a stored key while the issuer is off.** It would keep exactly the key this decision removes; the
  features wait instead.

## 4. Consequences

- **Until control-plane's issuer exists, every certificate connection is off**: internal terminals and files (Tier-1
  included), the fleet tools and customer `key` domains. `password` domains work as before. There is no way into Tier-1
  from the app without the issuer — control-plane keeps its own break-glass path (#166 §3).
- **Below Tier-1 the identity the app sends is still open; at Tier-1 it is the step-up's ID token.** So Tier-1 can work
  before the general identity method is decided, if the issuer supports the step-up.
- **Every Tier-1 connection costs a password entry** (and 2-step where enforced). A file window and a terminal on the
  same Tier-1 host are two logins.
- **The certificate's lifetime bounds a stolen certificate.** A one-off key never outlives its connection on the PC. Two
  factors stay: the VPN device and the certificate obtained by logging in.
- **Reissue and revocation become stopping or resuming issuance.** No per-box key declaration and render, no GCP metadata
  leftovers, no measured revocation for these keys.
- **A compromised q-play can point the app at another issuer** and so learn the person's identity token. It cannot
  obtain a certificate itself. The URL must be `https`. For the step-up the app opens only Google's own login page, so a
  false issuer can at most obtain a Google ID token for its own OAuth client, which the real issuer refuses by `aud`.
- **A pinned `key` domain whose customer has not registered our CA stops working** — including one that used a password
  or a key file before 2026-11-07. It moves to `password` or waits for the customer's `cert-authority` line.
- **A customer `key` domain needs the customer to trust our CA**, one line per account, instead of registering each
  person's key.
- **Open, not decided here:**
  - the issuer's protocol and how the app obtains the person's identity for it below Tier-1 (the HTTP shapes above,
    the step-up included, are provisional);
  - where the CA key lives;
  - the certificate's lifetime below Tier-1;
  - the source of principals;
  - the order in which boxes move to trusting the CA, and the removal of personal keys from moved boxes;
  - whether a person's terminal session is recorded (a Tier-1 one included);
  - whether the fleet tools' judge enforces rather than shadows, and whether it applies to customer tools;
  - when the fleet tools open Tier-1: they refuse it until the sandbox-egress PR (q-play#1568).
