# brad93. Remote directories are a general function of quring and the desktop shell; only their sources are the deployment's — Decision Record

> ⚠️ **Partially superseded by ADR [fzkken](fzkken-remote-directories-are-attached-through-a-remote-machine-mcp-server-that-asks-the-maker-with-a-form.md)** (2026-12-22) — §2 (1)'s "the setup's remote directories" and §2 (4)'s "checks the setup": a conversation's remote directories are its list, changed during the conversation by the maker — on the chat window or on the card the remote directories server raises when the agent asks — and the remote-call service checks that list. The rest stands.

> Date: 2026-12-21
> Decision: quring and the desktop shell (`quvi-desktop`) carry q-play's remote directories as they are — the auth modes, the
>   server list, the command rules, the secret slots and the delivery — as a general function of the product. Only what was
>   company-only becomes deployment configuration: the certificate issuer's address, the reach file, the customer-domain settings
>   directory and the trusted git organisations. The sandbox's `ssh`, `scp` and `secret` create the calls with the conversation's
>   token, quring judges them with a Java port of the command rules, and the calls ride the PC-call queue.
> Rejected: a company build of the shell (q-play's `quring-desktop` extension kept as a second installer) — two repositories
>   coupled through the shell's seams and one more release line, while the company should run the one installer quvi ships;
>   remote directories as a registered MCP Server beside quring (p3c7vn's path for them) — the deployer's service would carry the
>   command rules, the kept connections and the sandbox commands no customer could do without, and every customer would rebuild
>   them; redesigning the auth modes, the server list or the rules on the way in — q-play's design is proven on the company's own
>   servers and customers', and a redesign would reopen what q-play already settled; one copy of the rules shared byte for byte by
>   the server and the app (q-play's form) — quring's server is Java, so the copy cannot be the same file.
> 관계: partially supersedes [p3c7vn](p3c7vn-quring-carries-a-persons-pc-calls-a-registered-server-asks-the-persons-app-decides-and-runs-it.md) —
>   its "quring ships no kind of call", "quring judges nothing about what a call does" and its rejection of the sandbox creating calls.
>   Builds on [rd7pcn](rd7pcn-remote-directories-and-the-network-through-the-pc-replace-the-via-my-pc-switch.md),
>   [o4wn7s](o4wn7s-remote-directories-log-in-as-the-person-and-the-network-through-the-pc-is-one-switch-of-the-conversation.md),
>   [d0aw9x](d0aw9x-the-app-connects-with-a-one-off-key-and-a-short-certificate-not-a-device-key.md) and
>   [r7xk2p](r7xk2p-a-customer-server-takes-a-device-key-or-a-kept-password-and-control-plane-declares-who-reaches-it.md),
>   whose decisions stand. Issue #11558.
> 영향 도메인: remote_dirs · app_shell · sandbox · mcp_server · quring_identity · console_chat

## 1. Context

In q-play a conversation attaches a server's directory under an alias, and its agent types `ssh <alias> '<cmd>'` and `scp` in
the sandbox. Each command is a relay call the person's desktop app runs over SSH as the person — or, for a domain whose account
q-play keeps, the app server runs — judged by q-play's command rules and asked of the person in the app's own window when the
rules say so. quring and `quvi-desktop` took over q-play's chat and its shell, but not this: the shell has the PC-call queue, the
approval window, the re-judging frame, secret slots, the network through the PC and [지금 모두 중지], and no SSH, no server list
and no command rules. Those lived in the company's own extension (`quring-desktop` in quring-toolbox), built into a second
installer.

Read against that extension, almost all of it is company-neutral: the SSH connections (ProxyJump, the first hop's proxy, the kept
connection), `scp` held inside the directory, host key pins, the work space, the command rules and the sandbox commands. What is
the company's is the *sources*: the certificate issuer and its step-up, the reach file that says who reaches which host as which
user by which route, the directory of customer-domain settings, and one line of the rules that trusts the company's GitHub
organisation.

p3c7vn, decided the same day, had placed every call kind outside quring — on a registered MCP Server and an extension of the
shell — and rejected calls created by the sandbox.

## 2. Decision

1. **Port q-play's design as it is.** The auth modes (`key` with a one-off key and a short certificate, `password` with a kept
   account and the session on the server), the server list (candidates, the setup's remote directories, the 서버 screen's customer
   domains), the command rules (the base rules, always-ask patterns, remembered approvals, the flag), the secret slots and the
   delivery are not redesigned. The numbers stay: 10 minutes for a decision and 30 for a result after the approval (q-play ADR 6d61x3;
   p3c7vn wrote the result wait as 10, which this corrects), 16 KB of output per stream, 20 MB a file, 65,536 characters a command.
   The agent MCP tools `ssh_exec`, `sftp_*` and `fleet_exec` are not ported — q-play retired them (ADR rd7pcn §2 (5)).
2. **Four sources become deployment configuration**, each with an off state that is not an error:
   - the certificate issuer's address — none named, nothing that needs a certificate opens;
   - the reach file — none named or absent, no internal box and no `jump` route; malformed, the server does not start;
   - the customer-domain settings directory (`.env.<domain>` files), a host directory mounted read-only into every instance, as the desktop app's release directory is — none named, no customer domain;
   - the trusted git organisations the command rules let a clone or fetch bring code from, a list — empty, every such fetch is asked. The server reports it to the app, which uses it for its own judgement too; what a deployment trusts differs from site to site, so it is configuration (CTO).
3. **The shell owns the remote directory kinds** — `remote_exec`, `remote_pull`, `remote_push` and the delivery `ship_send` — beside the
   `secret_request` it already owns: SSH and SFTP from the PC, the kept connection, host key pins, the issuer's certificate and
   step-up, and its own judgement by the rules. No extension is needed for them.
4. **The sandbox creates the calls.** Its `ssh`, `scp` and `secret` present the conversation's token to quring's remote-call
   service, which checks the setup, the person's reach and the switches, judges the command with the rules and puts the call on
   the PC-call queue (SHL-C11), and only in a turn of the conversation's maker, whose calls they are. The three command kinds
   and `secret_request` are quring's: a registered server cannot create one. `ship_send` is created by a registered MCP Server —
   the deployer's own packager, which provides the package — through p3c7vn's path, so that part of p3c7vn stands: quring builds
   no package. Registered servers keep creating calls of their own kinds per p3c7vn.
5. **The server's rules are a Java port; the app's stay TypeScript.** One case corpus — a command, the host's kind, the expected
   verdict and the sources of its reasons — is run by both test suites, and a change to either copy runs both. This replaces q-play's
   "the same file byte for byte".
6. **Identity is quring's.** q-play's deploy managers and its configured CTO become holders of two quring Permissions, one for
   customer domains and one for internal boxes; a person's
   address on a certificate is their quring account's; the conversation's person is SHL-C11's.
7. **The kept-account (`password`) session runs in quring-agent**, over the channels the person's app opens on its link (SHL-C8).

## 3. Why

The CTO's reason: the company should use the one installer quvi ships. A separate company build couples two repositories through
the shell's seams and adds a release line to keep in step with the shell's; every shell change would need the extension rebuilt
and re-released before anyone at the company had it.

The design itself is not new. q-play ran it on the company's own boxes and on customers' servers, and its hard parts — the
account as the boundary and the rules as a mistake-catcher (q-play ADR i0qt3s), the ask list on internal boxes (q-play ADR rq4vj8),
the secret slots (q-play ADR v7sq2k), sudo on a kept account (q-play ADR k2sp8w) — were each settled by an incident or a measured
reflex. Redesigning them in the move would reopen those decisions without new evidence. What made them company-only was never
their shape, only where their inputs came from; naming those inputs in the deployment makes them serve every customer from one
build. A customer has servers, a VPN on a person's PC and, often, its own certificate authority — the same four sources.

p3c7vn's reason for keeping kinds out of quring was that a deployer's own tools are separate services. Remote directories are
not one deployer's tool: every customer that attaches a server needs the same rules, the same kept connection and the same
sandbox commands, and a service beside quring would have to be rebuilt by each. Its reason for rejecting sandbox-created calls —
the sandbox is the model's code and quring knows only the registered server by identity — is met by q-play's shape: the token is
the conversation's, it grants only that conversation's remote directories, and every call is judged by quring and again by the app.

A Java port rather than a shared file: quring-agent cannot run the TypeScript, and a sidecar that did would be a second runtime in
every deployment for one function. Equality is what mattered in q-play's "byte for byte", and a corpus both suites run checks the
behaviour, which is what the person relies on, where comparing files checked only that two copies had been pasted.

## 4. Consequences

- **`remote_dirs.md`** (new) — the domain: RD-I1–RD-I24 keep q-play's numbers; RD-I25–RD-I34 hold the sources, customer domains,
  the kept-account session, the trusted organisation, the queue and the delivery; the differences from q-play are its appendix.
- **`app_shell.md`** — SHL-C11 and SHL-C13 name the remote directory kinds as quring's own and the sandbox as their creator;
  SHL-C15 is the shell's part (SSH, SFTP, kept connections, pins, certificates).
- **`sandbox.md`** — SBX-I14 lists the remote-call door; SBX-I18 is the sandbox's `ssh`, `scp` and `secret`.
- **`quring_identity.md`** — PID-I16 gains the two Permissions that manage customer domains and internal boxes.
- **`app_shell.md`** — SHL-C12 gives a result 30 minutes, not 10, for every PC call.
- **`mcp_server.md`**, **`console_chat.md`** — their references to remote directories name RD cards.
- **The shell's extension seam** stays for kinds a deployer adds; the company's extension loses what moved.

## 5. Intended asymmetries / exceptions

- quring now judges the commands of its own kinds while it still judges nothing of a registered server's kinds. The rules are
  part of the function quring carries; a registered server's kinds remain its own (SHL-C11).
- The list of trusted git organisations is the one configurable entry in the rules. Nothing else in a deployment widens them (RD-A4). A compromised server can widen the app's second check by this list; what it loosens is only clone, fetch and pull from the listed organisations on an internal box (RD-I32).

## Appendix

### Changelog
- **2026-12-21** — Written.
