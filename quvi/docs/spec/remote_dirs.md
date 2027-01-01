# Remote servers, the command rules and the servers behind them — Business Intent

> ID prefix: RD
> Related: `app_shell` (SHL-C8 the app's link · SHL-C10 the network through the PC · SHL-C11–SHL-C15 PC calls and the shell's part) · `sandbox` (SBX-I14 · SBX-I18) · `console_chat` (CCH-I53) · `mcp_server` · `quring_identity` (PID-I16) · ADR brad93 · ADR rd7pcn · ADR o4wn7s · ADR d0aw9x · ADR r7xk2p · ADR fzkken · ADR yme5iy · ADR 6am553 · ADR wpdbe7

## 1. Purpose / Why

A conversation's agent runs in a sandbox that reaches no customer server and no internal box, and that sits on no customer's
VPN. The person's desktop app does: it runs on a PC with the deployer's own network and, for some customers, theirs. A
**remote server** is one server attached to a conversation under an alias, with the directory its commands start in. In the sandbox the agent types
`ssh <alias> '<command>'` and `scp` as if it had logged in — and it logs in as the person, with the account and the certificate
of their own terminal, so the person does not log in by hand. Each command is a PC call (SHL-C11) the person's app runs, or
quring runs for a domain whose account it keeps, and its output and exit status come back as the command's own. The sandbox gets
no network path and no credential.

Every command on a server passes **the command rules**: one rule set in quring. On a customer server a line that runs only
read-only commands of a fixed list runs at once; on an internal box a command with nothing in it on the ask list does; anything else is
asked of the person in the app's own window, one call at a time — and the app judges every call again with the same rules. The
rules catch an agent's mistakes; they are not the boundary. The boundary is the account a command runs as, enforced by the
server's own operating system and set by its owner.

A command may also need a secret the agent must use but never see. The **secret slots** of a conversation hold such values in
the person's app, on their PC, and give one to a command the person approved, on its stdin.

Which servers there are, who reaches them and how they authenticate come from four sources the deployment names — the reach
file, the certificate issuer, the customer-domain settings directory and the trusted git organisations — so one build serves the
deployer's own servers and every customer's (ADR brad93). The design is q-play's, ported (ADR rd7pcn, ADR o4wn7s); what differs
and why is the appendix's table.

Card IDs keep q-play's numbers, so the copied ADRs' citations read correctly. Of q-play's numbers this file does not hold,
I9 and I14 are empty, and I15, I16 and I16a are SHL-C10, SBX-I14 and SHL-C17.

## 2. Vocabulary

### States

| State | Of | Meaning |
|---|---|---|
| `internal` | host kind | A reach row with a user, on the `vpn` or `jump` route — one of the deployer's own boxes. Shown as 사내. |
| `customer` | host kind | A customer domain. Shown as 고객사. |
| `key` | authentication | The customer's account trusts the deployment's certificate authority; the session runs on the person's PC. The default. |
| `password` | authentication | The customer's account is kept sealed by quring; the session runs in quring-agent. |
| `auto` | verdict | The call runs at once. |
| `ask` | verdict | The person approves or refuses this one call. There is no deny. |
| `waiting` · `asking` · `running` · `done` · `failed` · `rejected` · `expired` | remote call | Its status as the sandbox's command reads it; the queue's own states are SHL-C11's. |

### Actions

| Action | Meaning |
|---|---|
| attach | Add a remote server to a conversation's list, at any point of the conversation. |
| judge | Give a call its verdict, its reasons and why it runs at once, by the command rules. |
| ask | Show a call in the app's approval window and wait for the person's decision. |
| run | Execute a call's command, read or write on the host. |
| refuse | Answer the sandbox's command, before any call is made, with words and no call. |
| collect | The sandbox's command reads a call's final outcome. |
| tell | Put a call's outcome into the conversation as the next message, marked as the app's. |
| mask | Replace every occurrence of a slot's value in a command's output with `***NAME***`. |
| remember | Keep an approval of one exact command string so it runs at once again (RD-I6). |
| flag | The person's word that a call which ran at once should have been asked (물어봤어야 해요). |
| keep | Hold one SSH connection for a conversation and a server while the app's link is up. |
| stop | [지금 모두 중지]: end every call running on the app, every kept connection and every secret slot. |

### Other terms

**Remote servers**

- **remote server**: one entry of a conversation's list — an alias, a host and the start directory on it; shown as 원격 서버. It is
  a machine reached over ssh, never an MCP Server (ADR yme5iy). One host may be attached more than once, with other directories. The
  host's kind is what the host is now, not part of the entry.
- **alias**: what the agent types, `ssh <alias>`: lower-case letters, digits and `-`, starting with a letter or a digit, at most
  32 characters, unique in that list.
- **host**: a customer domain or an internal box, by the name the reach file or the domain's settings give it.
- **start directory** (the directory): shown as 시작 디렉토리 — an absolute or `~`-relative path on the host (`/…`, `~` or `~/…`), with no line break or control character. A
  command starts there and may go anywhere its account may (RD-I1); `scp` stays inside it.
- **the account**: what a remote server's commands log in as — the person's own (RD-I8a).
- **agent account**: a `password` customer domain's second kept account, narrower than the people's shared one, which a remote
  server's commands on that domain log in with where it is kept. No other host has one.
- **candidate**: a host the person may attach now, or one shown dimmed with why not.
- **remote servers MCP Server**: the MCP Server quring ships, registered in quring's registry like any other, through which the
  agent reads a conversation's remote servers and asks its maker to attach or detach one (RD-C9).
- **remote call**: one PC call a remote server makes — `remote_exec` (a command), `remote_pull` (a file from the host into
  the sandbox) or `remote_push` (a file from the sandbox onto the host).
- **the sandbox's `ssh`, `scp` and `secret`**: quring's own commands in the sandbox's standard image and the orchestrator's, in the
  place of OpenSSH's (SBX-I18). Each makes one call and waits for its outcome.
- **the person**: the conversation's maker, whose app runs its calls (SHL-C11).
- **linked**: the person's app has its link (SHL-C8) to any instance of quring.
- **kept connection**: the one SSH connection the app keeps for a conversation and a server, over which the conversation's
  calls on that server run.
- **conversation's token**: the value quring gives a conversation's sandbox for that conversation alone (SBX-I14); the sandbox's
  commands present it.

**Servers and their sources**

- **reach file**: the deployment's declaration of which SSH hosts each person reaches, as which user, by which route, at which
  tier — a JSON file at a path the deployment names. Its writer is the deployment's own access system; quring only reads it.
- **reach row**: one row of a person in the reach file: host name, address, port, user, route, tier, and for the `jump` route
  the jump host's address, port and user.
- **route**: `vpn` — the person's own network, straight to the address; `jump` — through the deployment's jump host, a forward
  only; `customer_vpn` — through the customer's VPN on the person's PC.
- **tier**: a reach row's number. A row of tier 1, or with no tier or anything but a number of 2 or more, is a **Tier-1** row.
- **certificate issuer**: the deployment's service that signs short-lived OpenSSH user certificates. The app asks it directly, as
  the person; quring knows only its address.
- **one-off key**: an ed25519 key pair the app makes in memory for one connection and never writes to disk.
- **certificate**: a short-lived OpenSSH user certificate for a one-off key whose key ID is the person's quring account address.
- **step-up**: the approval a Tier-1 connection needs before its certificate — on the issuer's own page in the system browser, a
  sign-in and then an approval on the PC itself (WebAuthn with user verification), answering a nonce bound to that connection.
- **customer-domain settings directory**: a host directory the deployment names and mounts read-only into every instance of quring, holding one `.env.<domain>` file per customer
  domain.
- **customer domain**: one customer server's settings — target host, target directory, optional jump host, authentication and
  agent switch — named after the reach file's host name for that customer.
- **agent switch**: the customer domain's switch 대화 에이전트 허용. Off unless set.
- **kept account**: a `password` domain's account, kept sealed by quring: a user name and a password or a private key (with its
  passphrase), an optional sudo password, and the customer-side jump host's account when the domain names one.
- **host key pin**: a host key the person confirmed — on the PC for a connection the app makes, in quring per domain and role
  for a `password` domain.
- **box switch**: an internal box's switch that stops every call on it. On unless set.
- **person switch**: a person's switch that stops every call of theirs on any internal box. On unless set.
- **domain manager**: a person holding the Permission that manages customer domains (PID-I16) — q-play's deploy manager.
- **box manager**: a person holding the Permission that manages internal boxes (PID-I16) — q-play's CTO, who set the box and person switches.
- **trusted git organisation**: a git host and an owner the deployment lists, in plain text. On an internal box, `git clone`, `git fetch` and `git pull` from the repositories of a listed organisation run without asking; any other source is asked.

**The command rules**

- **command rules**: the base rules plus the host's always-ask patterns.
- **base rules**: quring's fixed rules, in code — the read-only list, the ask list and the shell constructs each reads.
- **read-only list**: the commands that run without asking on any server, each with the constraints on its arguments: reading
  files, listing, searching, filtering text, process and disk state, a repository's status, log and diff, and a service's or a
  container's state.
- **line of reads**: a command line that writes no file and whose every command — of a pipeline, a list, a group, a loop, a
  condition or a command substitution — is a read-only command of the list, or only holds the line together (RD-I3).
- **ask list**: on an internal box, what makes a command asked — raising privilege; deleting, overwriting or moving a file, or
  writing one by redirection (but to a file directly under `/tmp`, or in the start directory or one the line enters as RD-I3d says); changing a box through a deployment tool, a service, a
  process, a package, a firewall, a disk or an account; connecting elsewhere or sending data; a database client or a secret
  tool; and code the rules cannot read. Each command a command line runs is looked at — those of a pipeline, a list, a loop or
  a group, and the one a wrapper (`timeout`, `env`, `nohup`) or `ansible -m shell` runs.
- **reason**: why a call is asked — the part of the command that triggered it, the person's words, and its source: `base` or
  `always-ask`.
- **why it runs at once**: `read-only`, `internal` (an internal box's command with nothing on the ask list) or `remembered`.
- **the app's judgement**: the app's own judgement of a call, by the same base rules, with no always-ask pattern and only the
  remembered approvals made on that PC.
- **always-ask pattern**: plain text, not a regular expression, added for one host; shown as 항상 승인받기. A command or a path
  containing it is asked.
- **case corpus**: the shared list of commands, each with a host kind, the expected verdict and the sources of its reasons, that
  both copies of the base rules are tested against (RD-I2a).

**Secret slots**

- **secret slot**: a name in one conversation under which the app keeps one value; shown as 비밀값 칸. An upper-case letter,
  then upper-case letters, digits and `_`, at most 64 characters. The command reads it as `$NAME`.
- **secret request**: the call the sandbox's `secret` makes (`secret_request`) — a slot's name, the agent's description of it and
  an optional prefix the value should start with. It is on no server.

**The network through the PC**

- **not public**: an IP literal in a private range (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`), the shared range
  (`100.64.0.0/10`) or the IPv6 unique-local range (`fc00::/7`); or a name every address of which, where the connection starts,
  is one of those, or that does not resolve there at all. An IPv4 address written as IPv6 is judged as the IPv4 address.
- **local**: loopback, link-local, the unspecified address, `localhost`, or a name that resolves to one. Never sent through the
  PC.
- **never opened (on the PC)**: a mesh VPN's ranges (`100.64.0.0/10`, `fd7a:115c:a1e0::/48`), the PC itself (`0.0.0.0/8`, loopback,
  the unspecified IPv6 address and every address of its own interfaces), link-local, and every subnet of the PC's own non-tunnel
  interfaces — its LAN, a Wi-Fi, a container or VM bridge.
- **tunnel interface**: an interface of the PC the app recognises as a VPN by its name or, on Windows, its adapter's description.
  One it does not recognise counts as the PC's own network.
- **net approval**: the person's approval, in the app's own window, that one conversation may open one host:port through that
  PC. Kept on the PC.
- **net channel**: one channel over the app's link to one host:port, through which one connection's bytes travel.

## 3. Invariants

### The boundary and the rules

#### RD-I1 · The boundary of a command on a server is the account it runs as
- **Applies to**: every agent command on a server
- **Rule**: the boundary of an agent's command on a server is the account it runs as — the person's own (RD-I8a) — set by the server's owner, and nothing quring does stands in for it.
- **Why**: the command string can be written by an adversary — the agent reads logs, pages and files that can steer it — and every rule over a string can be passed by rewriting it; a judge that runs on the server side falls with it (q-play ADR i0qt3s). The account is the person's because the agent works there for them (ADR o4wn7s §2 (1)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I2 · One rule set, quring's, judges every command when the call is made
- **Applies to**: every remote call, on a customer domain and on an internal box alike
- **Rule**: quring judges every agent command on a server by one rule set when the call is made. There is no per-host policy, no rules file the deployment supplies, no list of forbidden commands, no mode that skips the judgement, and no agent tool reads or writes the rules. The list of trusted git organisations (RD-I32) is the one value a deployment gives them.
- **See**: RD-I3 · RD-I3a · RD-I4
- **Why**: rules catch mistakes, so they are kept where the people who use the servers can see and tune them; a forbidden list lets through every command it does not name; a conversation that could change its rules would have none (q-play ADR i0qt3s); the gateway is always on (ADR o4wn7s §2 (2)).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRulesService.java`
- **Tests**: none
<!-- /generated -->

#### RD-I2a · The app judges every call again, by a copy that one case corpus keeps equal
- **Applies to**: every remote call the app lists
- **Rule**: the person's app judges every call again by its own copy of the base rules. The server's copy (Java) and the app's (TypeScript) are kept equal by the case corpus: both test suites run every case, and a change to either copy, or to the corpus, runs both suites. A call runs without asking only when quring listed it `auto` and the app's judgement is `auto` too; of remembered approvals the app counts only those made on that PC, and quring only those whose copy stands (RD-I6). A call quring listed `auto` that the app's judgement asks is asked, and the window says the app overruled quring; every call quring asked is asked, with the app's reasons first and quring's other ones — its always-ask patterns — after.
- **See**: RD-I6 · SHL-C15
- **Why**: the rules run on the server, and the person's own account is the one a compromised or wrong server would run a write as; a second judgement on the PC holds where the server does not (ADR o4wn7s §4). The two copies cannot be one file across two languages, so equality is checked on behaviour, which is what the person relies on (ADR brad93).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-desktop/contracts/fixtures/command-rules.cases.json` · `quvi-desktop/src/core/commandRules.ts`
- **Tests**: none
<!-- /generated -->

#### RD-I3 · On a customer server only a line of reads runs at once
- **Applies to**: a command on a customer domain
- **Rule**: a command is `auto` only when it is a line of reads. The line is read as a shell reads it — quotes, backslashes, comments, newlines, groups, here-documents — and every command found, those of a `$(…)` included, must have a name that is exactly an entry of the read-only list, with no path, and arguments inside that entry's constraints. Every other command, and every line the rules cannot read with certainty, is `ask`: a backquote, a process substitution, an unclosed quote, an invisible character, a name the shell decides. **Beside the list** runs what only holds a line together: `for` over written words, `while read`, `if`, `test`, `[` and `[[` without arithmetic and with no word the shell could make into `-v`, `true`, `false`, `sleep`, `set` with the error options, `printf` that sets no variable; `timeout` before a read; `xargs` and `find -exec` before an entry with no constraints. **Uses that only show something** run too, by an allow-list of their options: `command -v`, `ss` without `-K` and `-D`, `ssh-keygen -l`, `openssl version`, `openssl x509 -noout`, and `openssl s_client` whose `-connect` is `localhost`, `127.0.0.1` or `[::1]` and whose input is `/dev/null` or an empty `echo`. **Redirections**: a descriptor joined to another, output to `/dev/null`, an input file named literally that is no device, and a here-document the shell leaves as written, into a filter; any other is asked, and so is a command left in the background (`&`). **Variables**: one the line itself sets is not asked, under a lower-case name or one of a few short ones that no shell or program gives a meaning; reading any other but `HOME` is asked, and so is setting any other but the output-only ones of RD-I3a. **An entry whose options are checked** is asked when an argument the shell expands could be an option: a variable, unless its value is written at the start of the line and is judged in its place; a substitution or a brace list; a wildcard, unless the names it becomes begin with a written character or, for `find`, end as no action does — for `uniq`, `date`, `hostname`, `ssh-keygen` and `openssl`, whose arguments are told by their place, any wildcard. A quoted variable is a file's name, not an option, right after `openssl x509 -in` or `ssh-keygen -f`.
- **See**: RD-I3a · RD-I3b · RD-I4
- **Why**: allowing a known set and asking the rest makes a missing read-only command cost a press, never a silent run; the account there is the customer's and often shared, and the rules are the only thing between an agent's mistake and the customer's system (q-play ADR i0qt3s). An ask is for what a command does or for a line that cannot be read, never for how it is written: an ask that guards nothing teaches the person to approve without reading (ADR hv3n8c).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-desktop/src/core/commandRules.ts`
- **Tests**: none
<!-- /generated -->

#### RD-I3a · On an internal box a command runs unless something in it is on the ask list
- **Applies to**: a command on an internal box, every tier
- **Rule**: a command is `auto` when it is a line of reads, or when no command it runs is on the ask list and it writes no file by redirection or by curl but one named literally directly under `/tmp` or one RD-I3d lets it write. It is `ask` when one is, and when the rules cannot read it — a substitution (`$(…)`, backquotes, `<(…)`, `$((…))`) whose code the rules cannot delimit, a `>(…)`, a here-document whose body the shell expands or that a command other than a filter, `tee` or a POSIX shell takes, a variable assignment before a command, an unclosed quote, an invisible character, a command whose name the shell decides, code given to an interpreter inline or on its standard input, a Jinja expression ansible renders that is not a string literal. The literal code of a POSIX shell's `-c` and of a substitution, one inside another and one between double quotes included, is judged like any command, and its result is an argument the shell expands. `<(…)` is taken by a command that only reads the files it is named (`diff`, `comm`, `sort`, `grep` …) or by `<`; any other command given one is asked, since it may run what it reads. `$((…))` is read when it holds only numbers, names, operators and substitutions, and is asked when it names a variable that picks what runs, which it could set, or when it reads a value while the line holds an array subscript with a substitution in it, which that value could make the shell run. a here-document's body the shell leaves as written — its delimiter quoted, or no `$`, backquote or backslash in it — is data to a filter that only reads its standard input, and judged like any command when a POSIX shell takes it. An assignment before a command, `env`'s included, is not asked when it shapes only the output — `TZ` with a zone's name, `LANG` or an `LC_` category with C, POSIX or a UTF-8 locale, each written literally — and the command after it is judged as if it stood alone; any other name or value is asked, and so is `env` calling a program by another name (`-a`). An assignment that stays for the rest of the line — on its own, by `export`, `declare` and the like, by `read` or a loop's variable — is asked only when its name picks what runs: where programs or libraries are looked for (`PATH`, `LD_*`, an interpreter's module path or options), or a program or code that another program runs (`BASH_ENV`, `PAGER`, `EDITOR`, `GIT_SSH_COMMAND` …), or when the shell decides the name; an ordinary variable is not. ansible's become is named beside what runs as root, never in its place, and code `sh -c` does not read is asked naming what can be read of it. A command whose options decide what it does (git, terraform, ansible, docker, curl, sed …) is judged by them, and asked when an argument the shell expands could become one (terraform's after a literal subcommand cannot). git asks only what loses work, leaves the box, runs a program or brings code from outside the trusted git organisations (RD-I32). A script the box keeps runs at once whatever it does inside — but when the line names `/tmp` or runs in a directory under it, every command in it off the read-only list is `ask`. The rules are the same on every internal box and tier, Tier-1 included.
- **See**: RD-I32
- **Why**: on internal boxes nearly every asked command was approved and the asks had become a reflex; asking only what the rules can see changing something keeps each ask worth reading (q-play ADR rq4vj8). Each refinement of what is read followed either an ask that bought nothing or a change that would have run unasked — a log written to `/tmp`, a reboot behind become, an apply behind an unread `sh -c`, a clone from anywhere that then ran, a time zone before `date` (ADR dehdgh), a `PATH` set one command earlier (ADR 7mzq4k) — and asking every read on Tier-1 was declined, since a read changes nothing and the remedy for a credential readable there is an account that cannot read it (ADR o4wn7s §4).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-desktop/src/core/commandRules.ts`
- **Tests**: none
<!-- /generated -->

#### RD-I3b · `sudo` and a secret slot are asked on every server and never remembered
- **Applies to**: a command that runs `sudo`, and one that names a secret slot
- **Rule**: such a command is asked on every server, whatever RD-I3 and RD-I3a say, and is never remembered.
- **See**: RD-I22 · RD-I31
- **Why**: raising privilege, and a value the agent must not see, are each the person's call every time (q-play ADR k2sp8w, q-play ADR v7sq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-desktop/src/core/commandRules.ts`
- **Tests**: none
<!-- /generated -->

#### RD-I3c · A file pushed into an internal box's start directory is written at once
- **Applies to**: `scp` to an internal box, every tier
- **Rule**: a push is `auto` when its path, as written, is a file under the start directory, whether or not a file is there now. It is `ask` when the path can change a login or what runs by itself — a hidden name (`.ssh`, `.bashrc`, `.config` …; but `.github`, `.gitignore`, `.dockerignore`, `.editorconfig`), a home's `bin`, a system directory such as `/etc` — or is named like a file of secrets or keys. It is `ask` too when the rules cannot tell that it is inside: `..`, an absolute path in a `~` directory or the reverse, a start directory `/`. The app refuses one that is outside once resolved on the host (RD-I11), and one that a link takes to a file asked by its real path: it says that path, and a push to it is asked. A shell script — by its extension or its `#!` line — is `ask` too when a line of it raises privilege, deletes, stops a process, changes a service, a container, accounts or disks, sends data or connects elsewhere, or opens a secret, by the rules a typed command is judged by; the reasons show up to eight such lines. A line the rules cannot read is passed over, so is what runs in another way than as a shell command — code in another language, `eval`, `trap`, a command a variable names, a download, a file overwritten — and what is past the first 256 KB; no other file is asked for its content. The app judges the bytes it is about to write, and asks when it cannot read them. Running a file pushed so is judged as any command (RD-I3a). The Audit Log line of an asked push names the kinds of all such lines, those not shown included (RD-I5), so on a push a kind other than `always-ask` and the `push` ones is its content's. An unasked push leaves the same Audit Log lines as any other call.
- **See**: RD-I3a · RD-I4 · RD-I11 · RD-A8
- **Why**: every push seen in the record was approved, so the ask was a reflex; what changes who can log in, what runs unseen or a secret is what the ask is for (ADR p5wd2n). A script would otherwise be written and run with no ask at all; asking for the lines seen at the push keeps a mistake off the box, and is no guard against a hidden one (ADR s8kd3v).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-desktop/src/core/commandRules.ts` · `quvi-desktop/src/main/relay/fleetCalls.ts` · `quvi-desktop/src/main/relay/remoteRun.ts`
- **Tests**: none
<!-- /generated -->

#### RD-I3d · A command writes into an internal box's start directory, or one its line enters, as a push does
- **Applies to**: a command on an internal box, every tier, that writes a file by a redirection (`>`, `>>`, `>|`, `&>`), `tee`, `curl -o`, `cp` of files, `mv` or `sed -i`
- **Rule**: the write is not asked when a push to the same path would not be (RD-I3c): a literal path under the start directory, over a file there too, that is not a hidden name, a home's `bin`, a system directory or a secret's name. A relative path is read from every directory the line may be in: the start directory and each one a `cd` or `pushd` of the line names literally, whether or not that `cd` runs, succeeds or is in a subshell. Every such place must pass, and one is passed under the start directory or under that very directory, wherever on the box it is — but not `/`, nor `/tmp`, `/var/tmp` or a directory under them, unless the start directory holds it; a redirection, `tee` or `curl -o` directly into `/tmp` after a `cd` there is judged as one that names the file whole (RD-I3a). A path written from `/` or `~` must be under the start directory, whatever the line enters. The write is asked when the rules cannot tell the place: a `cd` to `..`, to `-` or to what the shell decides, `env -C`, a `trap` or an `alias`, a line that names `HOME` or `CDPATH` other than to read it, a `~` that is not the home's, an expansion, or no start directory known. **Content**: what a here-document the shell leaves as written, `echo` or `printf` with literal words puts into a shell script is judged as a pushed script's. A shell script whose content the rules cannot read is asked — by its extension, or because the same line gives it to a shell or runs it by a path — whatever makes the content: a download, a filter, a program, `sed -i`, or a `cp` or `mv` from a name that is not a script's. What a line takes with `curl` from another host is asked too, unless the file has a data name (`.json`, `.csv`, `.txt`, `.log`, `.md`, `.html`, `.xml` …) and the same line gives it to no program that may run it: an interpreter, as its script or in an option, or any program that is not a reader, by a word that holds the file's name or that the shell decides. What an interpreter's script is given is data. **`cp`, `mv` and `sed -i`** are read only with options that say how and not where: a directory's copy (`-r`), `-t`, a link, a wildcard and a secret as `cp`'s source are asked; what `mv` takes away must be a file it could write. In a line that names `/tmp`, `cp` and `mv` are asked (RD-I3a). Before such a command runs unasked, the app resolves on the host each file it may write; when a link takes one out of the directory it was passed under, that directory is itself a link to one of those asked, or the file is asked by its real path, the command does not run and the answer names that path; nor does it when `mv` moves such a link and another command of the line may write through it. A deletion, `ln`, `chmod`, `dd`, `rsync` and `install` stay asked, and nothing here applies to a customer server.
- **See**: RD-I3a · RD-I3c · RD-I2a
- **Why**: a file written by `scp` and the same file written by `>` are one act, and only the first ran unasked (ADR n6wq3f); a `cd` written out says as plainly as the start directory where the line works (ADR q8zt5d).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-desktop/src/core/commandRules.ts` · `quvi-desktop/src/main/relay/fleetCalls.ts` · `quvi-desktop/src/main/relay/remoteRun.ts`
- **Tests**: none
<!-- /generated -->

#### RD-I4 · A host's always-ask patterns only add asks
- **Applies to**: a host's always-ask patterns
- **Rule**: a command — or a fetched or written path — containing one of the host's patterns is asked whatever else holds, the read-only list and a remembered approval included; so is a command run on a remote server whose start directory contains one, though the command does not. A customer domain's patterns are added and removed by a domain manager, an internal box's by a box manager; each add and remove is one Audit Log line, which holds the pattern's size, and one Limit Version, which holds the patterns (BND-I3). A pattern is at most 200 characters.
- **Why**: a server may add, never remove; what is sensitive on one server — a configuration directory, a customer's data path — is known to the people who manage it (q-play ADR i0qt3s); the directory counts because `ls` in a directory a manager marked reads what the pattern is about.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/AlwaysAskArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/AlwaysAskPatterns.java` · `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRulesService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServerManagers.java` · `quvi-web/frontend/src/servers/CommandRules.tsx`
- **Tests**: none
<!-- /generated -->

#### RD-I5 · A call's judgement is stored with it when it is made
- **Applies to**: every remote call
- **Rule**: a call's judgement is stored with it when it is made, and what the app and the conversation show is that judgement. A call the rules ask also leaves one Audit Log line, `asked:` and the kinds of its reasons — names fixed in the rules' code, such as `delete`, `redirect-work` or `env-set` — never a part of the command, a path or a value; kinds that do not fit the line are left out, and it ends in `more`. The line of the decision says whether the person pressed, a remembered approval let it run, or no rule asked (BND-C1).
- **See**: BND-I5
- **Why**: the person decides on what the rules said at the moment of the call, and the record keeps why it ran or was asked. The judgement quotes the command, so it cannot be counted without reading commands; the kinds can, and tell which rule asks without cause.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I6 · A remembered approval is one exact string, one conversation, one host, one PC
- **Applies to**: 다시 묻지 않기 on an approval
- **Rule**: a remembered approval is made only by the person approving an asked command in the app's own window, for that exact string; it lets only that string run at once again, for that person, in that conversation, on that host, from the same start directory — and, by RD-I2a, only on the PC where it was made and while quring's copy of it stands (BND-A3). The person withdraws it in a conversation (BND-C3); a deployment sets a period or keeps none, and then it is not offered (BND-C4). It is never a pattern, never crosses a conversation, and never covers a file written. A failure to keep it loses only the memory: the approval stands, and the next identical call is asked.
- **Why**: "approve everything like this" is where a reflex begins; the exact string is what the person read (ADR rd7pcn §2 (6)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I7 · A call that ran at once carries one action, 물어봤어야 해요
- **Applies to**: feedback on a call's verdict
- **Rule**: an asked call's decision is its record: there is no other feedback on a verdict. A call that ran at once carries one action, 물어봤어야 해요 — in the app's tray and in the conversation — which only its person gives, once, with a note of at most 500 characters, and which changes nothing about the call.
- **Why**: an approval or a refusal already says whether asking was right; only a call that ran at once has no decision to learn from (ADR rd7pcn §2 (7)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

### Remote servers

#### RD-I8 · A conversation's remote servers are attached and taken off while it goes on, only while the host may be used
- **Applies to**: attaching a host to a conversation, and every remote call
- **Rule**: a conversation's remote servers are its maker's, attached and taken off at any point of the conversation, a running turn included — by the maker confirming on the card the remote servers MCP Server raises when the agent asks (RD-C9), or with the desktop app's picker that card opens (RD-I13); never by the agent alone, and by no control on the chat screen (CCH-I53). Each change holds from the next remote call: a call already made keeps its directory, and the next `ssh`, `scp` or `secret`, in the running turn too, acts on the list as it is then. A host is attached only while the person may use it: a customer domain they may use whose agent switch is on (RD-I29, RD-I28); an internal box of theirs while its box switch and their person switch are on (RD-I30). The same is asked again at every remote call; a directory attached earlier on a host that can no longer be attached stays in the list with why, and no call is made on it. One list holds a host's directory once: the same directory of the same host under a second alias is refused. A remote call is made only in a turn of the person's own: in another participant's turn the sandbox's `ssh`, `scp` and `secret` make no call and say in words that the conversation's remote servers are its maker's.
- **See**: CCH-I53 · SHL-C11 · RD-C9
- **Why**: attaching is lending this conversation one server; what the person may use is still the reach file's declaration and the switches (ADR rd7pcn §2 (1), ADR o4wn7s §1, §2 (6)). quring has no setup sheet and no presets, so a conversation's servers are changed in the conversation itself, and a change the person makes while the agent works must reach that work, not wait for the next turn (CTO, #11558). The agent is the one that finds it needs a server, so it asks through a tool, and the maker, who lends their account, chooses on a card (ADR fzkken); the chat's window beside it is gone, for the screen holds as little as it can (ADR wpdbe7). A call is the maker's and runs as the maker's account (SHL-C11, SHL-C13), so only the maker's turn may make one; another participant's would act on the maker's servers as the maker.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sandbox/remote-shim/remote.mjs` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallUses.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallUses.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirsMcp.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/SessionRemoteDirs.java`
- **Tests**: none
<!-- /generated -->

#### RD-I8a · A remote call logs in as the person's account and no other
- **Applies to**: the account a remote call logs in as
- **Rule**: on an internal box it is the person's reach row's user, with the certificate of their own terminal; on a `key` domain the account the app pinned for the person; on a `password` domain its agent account where one is kept, else its shared account. A reach row's agent account field is not read, and nothing falls back to another account when one is missing.
- **Why**: the feature exists so a person does not log in to their servers by hand; an agent account of its own was a second login with a different reach, and left every box without one out of reach (ADR o4wn7s §1, §2 (1), §3).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptSessions.java`
- **Tests**: none
<!-- /generated -->

#### RD-I8b · Any tier can be attached, and a conversation keeps one connection per server
- **Applies to**: the connections a conversation's calls run on
- **Rule**: an internal box of any tier can be attached, a Tier-1 box and a row with no tier included. The app keeps one connection per conversation and server while its link is up — made by the conversation's first call there, or by the picker browsing that server for the conversation — and runs the conversation's later calls on that server over it; two aliases of one conversation on one server share it. A Tier-1 box asks the issuer's step-up once per connection (RD-I27), never per command. A kept connection ends when the app stops its link (the person is no longer signed in), the app quits, [지금 모두 중지] is pressed, the person forgets the server's pin, or it drops; a restart into a new version is such a quit, which waits for a connection a call used within five minutes only while the person is away and the version has waited less than twenty hours (SHL-C16); the link's socket dropping (a deploy, a network blip) does not end it, and the calls resume on it once the app has linked again; it has no idle timer. The next call after an end connects again, and a Tier-1 box asks the step-up again. A `password` domain's calls run in quring (RD-I31) and are not kept by the app.
- **Why**: a host the person reaches is a host their conversation may attach; a step-up per command is not usable (ADR o4wn7s §2 (3)); a connection runs from the PC, not over the link, and nothing reaches it while the link is down, so a dropped link costing a step-up bought nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I10 · Nothing attached runs while the person's app is not linked
- **Applies to**: the sandbox's `ssh`, `scp` and `secret`
- **Rule**: while the person's app is not linked, the sandbox's command is refused before any call is made, saying the app is not linked. An app that said it restarts into a new version counts as linked until it is back, for at most three minutes: the call waits for it (SHL-C16). An app linked to the other instance, while one replaces the other, counts as linked too. A command is refused as well for an alias the conversation does not have, and on a host the person may not use now (RD-I8).
- **Why**: the app is the hands, and the person at it the control (ADR rd7pcn); a call is a row the app reads from any instance, so the link may be held by another.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java`
- **Tests**: none
<!-- /generated -->

#### RD-I11 · The sandbox holds no path and no credential; one command is one call
- **Applies to**: the sandbox's `ssh` and `scp`
- **Rule**: the sandbox has no OpenSSH, no key and no network path to a server. Its `ssh` and `scp` make one remote call per command with the conversation's token and wait for the outcome: the command's stdout and its stderr, each cut as RD-A20 says, and its exit status come back as the command's own. A command starts in the directory, and its stdin ends at once — after a secret slot's values when it names any (RD-I23) — so a command that reads stdin finishes as it would under a script. A command whose channel closes with no exit status and no signal comes back failed with the app's sentence that it ended without one. A path `scp` names is resolved against the directory, and the app refuses one that is not inside it once resolved on the host, symbolic links included. `scp` moves one file at a time, at most 20 MB into the sandbox and 20 MB out of it. The account, the port, a jump host, forwarding and an interactive terminal are not the agent's to choose.
- **See**: SBX-I18 · SHL-C12
- **Why**: a real ssh or a tunnel would give the sandbox a path to the server and put a credential where the agent runs; a command per call keeps the judgement, the record and the account on quring's side (ADR rd7pcn §2 (3), §3).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sandbox/remote-shim/remote.mjs` · `quvi-agent/sandbox/remote-shim/scp.mjs` · `quvi-agent/sandbox/remote-shim/ssh.mjs` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemotePaths.java`
- **Tests**: none
<!-- /generated -->

#### RD-I12 · A remote call waits as any PC call, and an outcome nobody collected is told
- **Applies to**: the waits and the outcome of a remote call
- **Rule**: a remote call waits 10 minutes for a decision and 30 minutes for its result after its approval (SHL-C12); a result that has not arrived by then closes the call as failed, with "no result arrived; whether the command ran is unknown". An outcome the sandbox's command collected is not told to the conversation; one it did not collect — it gave up waiting, on a signal, the tool's timeout or the turn's end — is told a minute after the call ended, as the maker's next message marked as the app's: it starts the maker's turn or joins the one running, in a conversation of several people too, with no @mention, and stays as a message when no turn can start. Where several people read the conversation, that message is seen by the maker alone, in the room, its unread count and what the others' agents read alike, and sharing the answer shows the others the answer, not the message (MSG-I21). In a room closed to agents nothing is put in. A refusal is the exception: it is told at once as well as answered to the command. Each outcome is told once, whichever instance ends the call or sweeps, and an uncollected one only by an instance that opens turns (DEP-D26); a conversation that can no longer run is not told. The turn it starts has every tool the maker's own message would give it, and an outcome that could not be told is told again by a later sweep, given up after five tries.
- **See**: SHL-C12 · MSG-I21
- **Why**: the command's own output is the outcome the agent reads, and telling it again would repeat it as a new turn; an outcome nobody read must still reach the conversation (ADR rd7pcn §2 (4)), and in q-play it started the speaker's turn; a refusal carries the person's own words, and the agent's command can filter the line they were printed in. The minute only has to outlast a read in flight and the shell tool's own end: the command reads every second. Five is arbitrary: a failure can come after the turn stood, and each try may open one more.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sandbox/remote-shim/remote.mjs` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/AppNotices.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/OutcomeNotices.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/OutcomeTeller.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/QuringPcCallRepository.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### RD-I13 · The console page never lists a customer's directory and never runs anything on a server
- **Applies to**: the chat screen, where the card the agent's attach raises asks for a remote server (RD-C9)
- **Rule**: inside the desktop app the console asks the app's own picker for the conversation and gets nothing back; the picker lists the candidates, browses the chosen host through the app and adds the choice itself; what was added the console reads from the conversation's own list. Otherwise the directory is typed, or prefilled from the person's own past picks (자주 쓴 곳, RD-C9) — never read from the server.
- **See**: CCH-I53 · RD-C9
- **Why**: an XSS in the console must not become a command on a customer server (ADR rd7pcn §2 (1), §3).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/core/remotePicker.ts` · `quvi-desktop/src/main/remotePicker.ts` · `quvi-desktop/src/preload/web.ts` · `quvi-web/frontend/src/session/chat/useRemotePick.ts`
- **Tests**: none
<!-- /generated -->

### The network through the PC

#### RD-I16b · A connection that needs the PC is never sent direct
- **Applies to**: a connection the network through the PC would carry, while the person's app is not linked to the instance it needs
- **Rule**: while the switch is on and the person's app is not linked to the instance a connection needs, a connection that would go through the PC is refused with words saying so — the sandbox's before the upgrade, an MCP Server's call at once — and is never sent direct instead.
- **See**: SHL-C10 · SBX-I14 · SHL-C17
- **Why**: an address that is not public reached from the sandbox or the server would be another network's, or nothing (ADR o4wn7s §2 (4)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I17 · The app opens a net channel only straight from the PC, and only to what the person approved
- **Applies to**: every net channel the app is asked to open
- **Rule**: the app never opens an address it never opens (§2): a name is resolved on the PC and checked by every address it resolves to, and the connection goes to the first address checked, never to a second lookup. Any other host:port it opens only after the person approved it for that conversation in the app's own window — asked once per conversation and host:port as asked, the approval kept on that PC and removable from the tray; connections that wait on the same approval share one window, and a refusal is not kept. A channel whose conversation, origin, host or port it cannot read is refused.
- **See**: SHL-C8 · SHL-C10
- **Why**: whatever quring says, the PC must not be turned into a path to a VPN the deployer runs, to its own networks or to an address the person did not see (ADR o4wn7s §2 (5)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

### The app

#### RD-I18 · A remote call is listed only to an app that says it runs one
- **Applies to**: the waiting calls an app reads
- **Rule**: a remote call is listed only to a desktop app that says it runs remote calls, and an internal box's call that is asked only to one that also says it can ask one; a delivery only to one that says it runs deliveries; a secret request, and a remote call that names secret slots, only to an app that says it keeps slots. An app that does not say so is not listed them, and such a call waits and expires as any call nobody takes up (RD-I12). Nothing the app says is asked before a net channel: an app that does not know the channel's shape refuses it.
- **See**: SHL-C11
- **Why**: an older app would run an internal box's call without asking, and cannot run a remote call (q-play ADR i0qt3s, ADR rd7pcn §4); a net channel is opened only by the app, so the app's own refusal is the gate (ADR o4wn7s §4).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ShipSends.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java` · `quvi-desktop/src/main/relay/fleetCalls.ts` · `quvi-desktop/src/main/relay/shipCalls.ts`
- **Tests**: none
<!-- /generated -->

### Secret slots

#### RD-I19 · A slot's value lives only in the app's memory, for one conversation
- **Applies to**: a secret slot's value
- **Rule**: a value is typed only into the app's own window and lives only in the app's memory on that PC, for one conversation: never written to disk, and never sent to quring, the sandbox, the conversation, a log or a call's record. What leaves the PC about it is the slot's name, whether a value is in, its length in characters and whether it starts with the declared prefix.
- **Why**: a value that reached the chat, the sandbox or the model would stay in a history, a context and traces; the app is already the hands the person approves (q-play ADR v7sq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I20 · Slots empty when the app quits, on stop, and when the person is signed out
- **Applies to**: the life of a conversation's slots
- **Rule**: the slots are emptied when the app quits, when the person presses [지금 모두 중지], and when the app stops its link because the person is no longer signed in; nothing else empties them, and there is no timer. A request for a name the conversation already holds replaces the value only once the person typed a new one; a refusal keeps the old one.
- **Why**: per conversation like a remembered approval, in memory like the issuer's token; the ends that bound a kept connection bound a slot, and a timer would be a number no one decided (q-play ADR v7sq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I21 · A secret request is made only while linked and answered in its own window
- **Applies to**: the sandbox's `secret`
- **Rule**: a secret request is made only while the person's app is linked; otherwise it is refused before any call, telling the agent to tell the person not to paste the value in the chat. The app answers it in a window of its own, not the approval window: the conversation, the slot's name, the agent's description under a heading that says it is the agent's, the declared prefix and whether the value starts with it, the value masked unless the person asks to see it. A value that is empty or holds a line break or a NUL is not taken. No key puts a value in; the person may refuse, with words that come back to the agent.
- **Why**: an injected page must not draw or read the prompt, and the agent's words may themselves be an injection; a request with no app to answer would only tempt a paste (q-play ADR v7sq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I22 · A command that names slots is always asked and never remembered
- **Applies to**: a remote call that names secret slots
- **Rule**: the call carries the slots' names only. It is asked always — whatever the rules, the app's judgement or a remembered approval say — with the slots' reason first, and never offers or keeps 다시 묻지 않기. The approval window names the slots, and says that the output is masked, that a transformed value is not, and that a value put into another program's arguments shows in the server's process list while it runs.
- **See**: RD-I3b
- **Why**: the person's approval is the last line against a command that would send the value elsewhere (q-play ADR v7sq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java`
- **Tests**: none
<!-- /generated -->

#### RD-I23 · Values go in on stdin only, and come out masked
- **Applies to**: running a command that names slots
- **Rule**: the app gives a command its slots' values on its stdin only, never in its command line: before the line that enters the directory, one line per name reads that value into a shell variable of the name and exports it, and a missing value ends the command before it runs; stdin ends after the values. Before the result leaves the PC, every occurrence of each value in stdout and in stderr — across the stream's chunks — is masked. A slot the app holds no value for in that conversation fails the call before it is asked, telling the agent to request it first.
- **Why**: a command line shows in the server's process list and its histories, stdin does not; masking catches the value that leaks by accident; the approval asks for a decision, never for a value (q-play ADR v7sq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I24 · Slots are used only where the command runs on the PC
- **Applies to**: a remote call that names slots, by host
- **Rule**: such a call runs only on an internal box or a `key` customer domain. On a `password` customer domain it is refused by quring before any call is made, by the app, and by quring again where it would run it.
- **Why**: that domain's session runs in quring, which the value would have to reach (q-play ADR v7sq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptRemoteRun.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java`
- **Tests**: none
<!-- /generated -->

### Servers and their sources

#### RD-I25 · A person's hosts are their rows of the reach file the deployment names
- **Applies to**: the reach file, and every answer that says which hosts a person reaches
- **Rule**: a person's hosts are their rows of the reach file at the path the deployment names, answered as written, with the file's generation time; a malformed row is left out. A deployment that names no path, or whose file is not there, has no rows: no internal box, no `jump` route and no Tier-1 host. A file that is there but unreadable or not in its format stops the start; a read that fails after the start is logged and reads as no rows — fail closed — and the 서버 screen says the declaration could not be read, until the file reads again. A row with a user, on the `vpn` or `jump` route, is an internal box; quring holds no key for one and opens no session to it.
- **See**: RD-I26 · RD-I29
- **Why**: who may reach which box is the deployment's own declaration, written by the system that grants access, and quring is not that system; a deployer without one (most customers) still attaches its customer domains, while a file placed but broken is a configuration nobody meant (ADR d0aw9x, ADR brad93).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/NativeRemoteController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ReachFileReader.java`
- **Tests**: none
<!-- /generated -->

#### RD-I26 · No key on the PC opens a connection; the issuer the deployment names signs a certificate for each
- **Applies to**: every connection the app makes to an internal box or a `key` customer domain
- **Rule**: no SSH key and no credential on the PC opens any connection. For each connection the app makes a one-off key and asks the certificate issuer for a certificate per leg for that key, for the login account the leg needs, each leg's for that leg's host. No personal key, key file, ssh-agent, stored password, keyboard-interactive answer or proxy password is used, asked for or kept, and no ProxyCommand is run; a pin keeps addresses, ports, account names and host keys only. Before using a certificate the app checks that its key is the one-off key, that it is valid now, and that its key ID is the signed-in person's address. quring is not on the issuing path: it tells the app only the issuer's address and who is signed in, never signs, never calls the issuer and never sees a private key, an ID token or a certificate. The address is the deployment's and must be a plain `https://` URL — no credentials, query or fragment — or the start stops; a deployment that names none opens nothing that needs a certificate, and says so where a host would open. Below Tier-1 the app keeps the issuer's ID token in memory only, for one issuer and one person, until shortly before it expires. Nothing falls back to a stored key.
- **Why**: anything stored on a PC is readable by any program running as the person, while a certificate of minutes is soon useless; a quring that could obtain certificates could obtain them for anyone once compromised (ADR d0aw9x).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/NativeRemoteController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirSettings.java`
- **Tests**: none
<!-- /generated -->

#### RD-I27 · A Tier-1 host's certificate follows a step-up, one per connection
- **Applies to**: a connection to a Tier-1 row
- **Rule**: the app's own panel says a Tier-1 approval is needed (SHL-C26). When the person presses its button, and not before, the app asks the issuer for a nonce bound to that connection's one-off key, account and host and opens the page the issuer names — only when it is on the issuer's own `https://` address — in the system browser. Every further press, for as long as the panel stands, asks for a new nonce and opens a page the issuer still knows; an answer to a page opened before is taken all the same. A press the issuer does not answer says why in the panel, which stays for another. It reaches the host only after the certificate is signed. It takes the answer through the app's scheme only for a nonce it is waiting for, once, and only when the ID token names that nonce; and sends it with the signing request. The app never keeps a Tier-1 certificate, approval or ID token for another connection; a session already open continues after its certificate expires. Closing the panel, or an answer that is not the one waited for, connects nothing. The step-up applies to the Tier-1 host's own leg; a jump leg takes an ordinary certificate.
- **See**: RD-I8b · SHL-C26
- **Why**: a Tier-1 box needs a person present at that moment and not only a browser session malware could ride, so the presence is the PC's own approval, checked by the issuer that signs; one approval, one connection (ADR d0aw9x). A browser that opened by itself took the keyboard from what the person was doing, and a nonce ends five minutes after it is given, so both wait for the press (ADR p6vk3n).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-I28 · Customer domains are the settings files of the directory the deployment names
- **Applies to**: the customer domains of a deployment
- **Rule**: each `.env.<domain>` file of the customer-domain settings directory is one customer domain; a deployment that names no directory has none. A domain holds a target host and a target directory, an optional jump host, its authentication (`password`, else `key`) and its agent switch, off unless set. An address is written `[user@]host[:port]`, an IPv6 one in brackets when a port follows, with or without `ssh://`, port 22 when none is named; the user in it is the login of a `key` domain, stated with the address wherever the address is stated, and a `password` domain, whose kept account names its own user, states and compares the address alone. A domain whose address cannot be read is listed and refuses to connect. A domain without a target host and directory cannot be saved; a directory may start with `~`, the login account's home. While the agent switch is off no call is made for that domain, it cannot be attached and the agent's commands answer nothing about it. The directory is mounted read-only into every instance, so all instances read the same domains; its files are the deployer's to write and quring never writes them. What quring keeps for a domain — its kept accounts, host key pins, always-ask patterns and its list of who may use it — a domain manager sets on the 서버 screen, and removes there with the domain's records, each change one Audit Log line.
- **See**: RD-I29 · RD-I30
- **Why**: whether a customer's command output may leave its server for the conversation and the model is the customer's question, so the default is that it does not; the settings keep q-play's form so a deployer moving from q-play copies its files in, and a read-only mount, as for the desktop app's release directory (SHL-C5), is the same on every instance (ADR r7xk2p, ADR brad93).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/CustomerDomainStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServerManagers.java`
- **Tests**: none
<!-- /generated -->

#### RD-I29 · Who may use a customer domain is quring's list on it; the route is the reach file's
- **Applies to**: whether a person may use customer domain D, asked at the moment of every call
- **Rule**: a person may use D only while quring's list on D lets them: every domain manager, and the people a domain manager added to it. An account that can no longer sign in reaches nothing. A call still waiting when its person may no longer use D is closed as not run. The reach file says only the route: a domain anyone has a `jump` row for goes through the jump host; any other through the customer's VPN on the person's PC. Who may enter the jump host is the deployment's access system's, refused by the jump host at connect. A domain manager adds and removes people on the 서버 screen, each change one Audit Log line and one Limit Version (BND-I3). This covers the agent's commands on D, the calls on D, their decision and result, a terminal on D, and D's deliveries.
- **See**: RD-I25 · RD-I30
- **Why**: who uses a customer's server is the managers' decision, made where the domain is set; the jump host is a deployer's box used for more than customers, so who enters it stays the access system's (ADR r7xk2p).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/DomainUsersArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/CustomerDomainAccess.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/QuringDomainUser.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallUses.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServerManagers.java`
- **Tests**: none
<!-- /generated -->

#### RD-I30 · Customer domains and internal boxes are managed under two Permissions
- **Applies to**: registering, editing and deleting customer domains, their kept accounts, lists, host key pins and always-ask patterns; an internal box's switch and always-ask patterns; a person's switch
- **Rule**: a domain manager manages customer domains — their kept accounts, the people who may use each, host key pins and always-ask patterns; a box manager manages internal boxes — each box's switch and always-ask patterns, and each person's switch. A person may hold both (PID-I16). A box switch and a person switch never set are on. Turning a box switch off refuses every call on that box; turning a person switch off refuses every call of that person on any internal box, and their internal boxes are offered dimmed, saying so. Both are asked when a call is made and when the app takes it up, and a refusal at take-up closes the call as not run. A person does not set their own switch. Each change is one Audit Log line; a change of a switch, of the people of a domain or of the always-ask patterns is one Limit Version too (BND-I3).
- **See**: PID-I16
- **Why**: who answers for a customer's servers and who answers for the deployer's own boxes were two different people in q-play, and which people those are is the deployment's to say through quring's roles (ADR brad93); a switch is a way to stop, not a grant, and one that waits for the next turn is not one. The person switch stops one person's agent on every box at once; the person's own ways to stop are [지금 모두 중지] and taking the box off the conversation, so a switch of their own has nothing left to do.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/AlwaysAskArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/BoxSwitchesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/BoxSwitches.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/QuringBoxSwitch.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/QuringPersonBoxSwitch.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallUses.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServerManagers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/SessionRemoteDirs.java`
- **Tests**: none
<!-- /generated -->

#### RD-I31 · A `password` domain's account is kept sealed and its session runs in quring
- **Applies to**: a `password` customer domain's kept accounts and sessions
- **Rule**: a kept account's secrets are stored only sealed with the key quring seals its stored secrets with, opened only to log in a session, and never answered back: a domain manager is shown the user names and which kind of secret is kept. The session runs in quring-agent over channels the person's app opens on its link — on the `customer_vpn` route from the PC only to the domain's own target or its one customer-side jump host, on the `jump` route by the app entering the jump host as the person and forwarding to the row's address only — and the app relays only to an address it pinned for the domain. quring verifies every host key before any secret is sent: with nothing pinned the person confirms the fingerprint in the app, a different key or the pinned key at a different address is refused, and only a domain manager forgetting the pins lets a new key be confirmed. `ssh-rsa` is offered last, for a customer's old server that has nothing newer, as the app offers it on a `key` domain. A login question (an OTP) is shown to the person and their answer sent; a password question is answered with the kept password, once per login: a second one ends the login, saying so. A socket waits 30 seconds to open and a person 2 minutes to confirm or answer. A domain manager types an account's secrets, or approves on one card the shared accounts of several domains that a command on an attached server printed encrypted to quring's own public key: quring takes the text only from the output of that person's own successful command in the same conversation within the last hour, the card shows each domain with its account now and the new user name, the server and the command, and nothing is opened to the model, the conversation or the app; the Audit Log line names the manager, the server and the call. A kept account may carry a sudo password, set by a domain manager apart from the login secret: a command running `sudo` then runs on a terminal and sudo's own prompt is answered with it, and without one nothing is answered. An approved call is run once, claimed before it starts, after the agent switch, the authentication and the person's use are asked again. A session record keeps its opening and closing, each call's exact command and each file operation as a command — never the output — and a shell line only when the remote echoed all the text typed or pasted into it, else `[숨김 입력]`; a line recalled or edited with keys such as the arrows is marked `[키로 불러오거나 고친 입력]` before the text typed into it, since that text is not the command that ran, and no key's escape sequence is recorded; records are deleted after 90 days.
- **See**: RD-I3b · RD-I8a · RD-I24
- **Why**: people must not pass a customer's shared secret around, and who did what on it is the reason the account is kept; the account must not reach the PC and the app must see neither it nor the plaintext; a secret typed at a prompt that turns the echo off must not be stored (ADR r7xk2p, q-play ADR k2sp8w). Accounts another store already holds move without passing a screen or a clipboard (ADR h4vq7s).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/KeptAccountsArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/atrest/AgeIdentity.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/LinkQuestions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeRelaySocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/DomainHostKeys.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/DomainSessionRecords.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptAccounts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptRemoteRun.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptSsh.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/SealedAccounts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServerManagers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServersController.java` · `quvi-web/frontend/src/servers/ServerAccount.tsx`
- **Tests**: none
<!-- /generated -->

#### RD-I32 · The trusted git organisations are the deployment's list, and an empty list trusts none
- **Applies to**: a `git clone`, `git fetch` or `git pull` on an internal box, by the rules of RD-I3a
- **Rule**: the deployment names a list of trusted git organisations, each a git host and an owner, in plain text. A clone, fetch or pull that names a repository of one of them, literally, brings code in without asking on that count; any other source is asked. An empty list, which is also the default, asks every one. quring's judgement uses the list, and quring tells the desktop app the same list (RD-C7), which the app's own judgement uses too, so the two judgements agree on what is trusted. The list is the one value a deployment gives the base rules (RD-A4); nothing else about them is configured.
- **See**: RD-I2 · RD-I2a · RD-I3a · RD-C8
- **Why**: command rules like these differ wherever the desktop app is used — what a deployment trusts differs from site to site — so this one belongs to configuration, not to code (decided by the CTO, ADR brad93). The risk is real and bounded: a compromised server can widen the app's second check too, since the app takes the list from it; what the list can loosen is only the clone, fetch or pull from those organisations on an internal box, where the person's account is still the boundary (RD-I1) and everything else on the ask list is asked as before.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRulesService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirSettings.java` · `quvi-desktop/src/core/commandRules.ts`
- **Tests**: none
<!-- /generated -->

#### RD-I33 · The remote server kinds are quring's, made only by the sandbox's commands
- **Applies to**: who creates a call of kind `remote_exec`, `remote_pull`, `remote_push` or `secret_request`
- **Rule**: quring makes such a call only when the conversation's sandbox asks with the conversation's token, in a turn of the maker's own, for that conversation's own remote servers, after RD-I8 and RD-I10 hold and the rules have judged it; it then waits on the PC-call queue as any call (SHL-C11, SHL-C12) and leaves the same Audit Log line, never the command's arguments or output. A registered MCP Server cannot create a call of these kinds; it creates calls of its own kinds (SHL-C13).
- **See**: SHL-C11 · SHL-C13 · SBX-I14
- **Why**: a call of these kinds runs as the person's own account on their servers, so only quring, which judges it, may make one; the token is the conversation's, so it grants nothing beyond that conversation's remote servers (ADR brad93).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallCreatorController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java`
- **Tests**: none
<!-- /generated -->

#### RD-I34 · A delivery's package is a registered server's file; the app sends it, always asked, and checks it
- **Applies to**: `ship_send` — sending a package to a customer domain's target directory
- **Rule**: quring builds no package. A package is a file a registered MCP Server — the deployer's own packager — provides, and that server creates the `ship_send` call as any of its PC calls (SHL-C13), with its own judgement, which is `ask`; a call it marks to run unasked is refused. quring makes the call only for a customer domain the person may use whose agent switch is on, refusing any other in words, and asks both again when the app takes the call up (RD-I8). The call names the package's address, its sha256 and its size; quring takes an address only on the creating server's own origin as it is registered, follows no redirect from it, and never shows it to the PC: the app reads the package from quring's own origin alone, behind the person's sign-in, while the call is approved, and quring reads it from the packager and passes it on, a byte range included, so a cut download is taken up. The app runs a `key` domain's delivery (SHL-C15) and quring a `password` domain's (RD-I31), always asked: the package is checked by its size and its sha256 before a byte goes to the target. An upload cut short is taken up again 8 MiB behind the end of what is on the target, only after the part before that point has the same sha256 there as in the package; otherwise it starts from 0. The finished file is checked by its size and its sha256 on the target — a target with no `sha256sum` is checked by its size alone and so is never taken up — so a wrong resume ends failed and never done. For a customer whose VPN cuts the PC off from quring the person may download now and send later from the tray, with quring out of reach. Each stage — downloading, downloaded, uploading, verifying, done, failed — is reported to quring as it happens, the last two final, and a report that cannot reach quring waits on the PC and goes in order when it can; an upload that does not end done while the app keeps the package for the tray is reported downloaded again and not failed, the call's own outcome saying that it failed; the stages outlive the call's own wait for a result, so the creating server reads how a package sent later ended beside the call's outcome.
- **See**: RD-I28 · RD-I29 · RD-I31 · SHL-C13
- **Why**: what goes into a deployer's release is the deployer's, so the packager is a service beside quring (ADR brad93); an address the PC fetched would be one a registered server could point anywhere the PC reaches — the customer's VPN, the deployer's network — and q-play's package left the server only behind the person's sign-in, never as a link; what reached the customer, with which hash and by whom is what the record exists to say; a cut 1 GB upload repeated from 0 cost the time already sent, and a length proves nothing about content.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ShipSendArgs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ShipSends.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptShipUpload.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallUses.java` · `quvi-desktop/src/core/reportQueue.ts` · `quvi-desktop/src/core/shipDir.ts` · `quvi-desktop/src/core/shipUpload.ts` · `quvi-desktop/src/main/relay/ship.ts` · `quvi-desktop/src/main/relay/shipCalls.ts`
- **Tests**: none
<!-- /generated -->

#### RD-I35 · The work space on a `password` domain is a session in quring for each terminal and files pane
- **Applies to**: a terminal or a files pane a person opens in the desktop app's work space on a `password` customer domain
- **Rule**: each is an SSH session of its own that quring runs with the people's shared account, on the path and under the checks of RD-I31, asked at every opening: the authentication, the person's use (RD-I29), a kept account, a usable route, the host key. The domain's agent switch is not asked: it is about the conversation, and this is the person. The app is told beforehand whether a domain can be opened and, if not, why (RD-C7). A session belongs to the link that opened it and ends with it, or with its connection, and the app is told. A terminal is as large as the app says, now and after each change. The files pane starts in the domain's directory, or in the login's home when that is not there; it lists, reads one entry, makes, renames, removes, sets permissions, and moves files both ways in pieces of at most 256 KiB, with no limit on a file's size unless the deployment sets one (RD-C8). A cut transfer is taken up at the place the app names: an upload only in a file that holds at least that many bytes and at most the whole size, so that neither a hole nor a tail stays; no upload goes past the size it stated, and one that ends short of it fails. A listing larger than one message of the link is refused in words. The record (RD-I31) has each line typed into a terminal, and each file operation with its paths, sizes and the place it was taken up at, never a piece of a file, a listing or a screen.
- **See**: RD-I29 · RD-I31 · RD-C7 · RD-C8
- **Why**: people work on a customer's server by hand as well, and without this they would need the shared secret on their own PC, which RD-I31 exists to avoid; packages of a gigabyte go up this way over lines that drop (ADR w5kt8p).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/LinkWorkSpace.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NativeRelaySocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/KeptWorkSpace.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/NativeRemoteController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ShellInputLines.java`
- **Tests**: none
<!-- /generated -->

#### RD-I36 · A changed host key is refused, and only the person takes the new one, in the app's window
- **Applies to**: a connection the app makes to an internal box or a jump host whose host key is not the one pinned on the PC
- **Rule**: the connection is refused before any sign-in. The app's own window shows the pinned fingerprint and the one received side by side, says that the server may have been made anew or that someone may stand in between, and how to check the new fingerprint by another way than this connection. Its default, and what closing it means, is to change nothing. Only the person's press there pins the received fingerprint, the very one shown, and it holds from the next connection. When it can not be saved, the window comes back, says so and that the pin is unchanged, and the person may press again. The window opens at each refusal of a connection the person opens, and once per changed key for a conversation's calls; until the person decides, the tray offers it. The error the person and the conversation get names both fingerprints and where the person changes them.
- **Also**: no call, card or setting of the server changes a pin on the PC. A customer server's key is not taken this way: a `key` domain's pin is forgotten in the tray and confirmed again, and a `password` domain's is quring's (RD-I31).
- **See**: RD-I26 · RD-I31 · SHL-C15
- **Why**: a server made anew and someone in between look the same to the app, so a person who can ask elsewhere decides. Without a way to decide, people edit the file of pins by hand, where nothing warns them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-desktop/src/main/hosts/changedKeys.ts` · `quvi-desktop/src/main/hosts/hosts.ts` · `quvi-desktop/src/main/hosts/knownHosts.ts` · `quvi-desktop/src/main/relay/ssh.ts`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### RD-C1 · The chat's routes for a conversation's remote servers
- **Applies to**: the person's own conversation, `:id` being its session as quring-web names it
- **Rule**:
  - `GET /api/remote-candidates` → the servers the person may attach: for each its host, kind, tier, route, whether usable and why not, the account commands would log in as, and a customer domain's target directory as the default directory. Customer domains first, then the person's `jump` reach rows no domain is registered on — dimmed, saying a domain manager must have a domain registered for that address — then internal boxes.
  - `GET /api/sessions/:id/remote-dirs` → whether the maker's app is linked, and the conversation's remote servers — each its alias, host, kind, directory, tier, account, and why it cannot be used now (null when it can). Every participant reads the same.
  - `POST /api/sessions/:id/remote-dirs` `{alias, host, dir}` adds one, from the app's picker, by the maker only. It answers `{ok: true}`, or `{ok:false, reason}` in words for the person (a conversation that cannot be opened, a bad or taken alias, no directory or one that is not absolute or under `~` or is too long, the same directory of the same host already in the list, a host that is not a candidate or not usable now). Taking one off has no route: it is RD-C9's.
  - A change made through this route, or through the remote servers MCP Server's write (RD-C9), marks the conversation on every participant's list stream, which says `session.changed` with its id on every instance, so a card that opened the picker reads the list again (RD-C9). The server's write adds and removes through the same validation as this route.
- **See**: CCH-I53 · RD-C9
- **Why**: the app's picker and the MCP Server's write change the same list by one validation, and a refusal is said in words the person can act on. An installed desktop app reads these routes, so they keep their addresses and the names it reads (ADR wpdbe7).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/SessionRemoteDirController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/SessionRemoteDirs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### RD-C2 · The sandbox's `ssh` and `scp`
- **Applies to**: the commands the sandbox's standard image and the orchestrator's image carry, and the remote-call door they speak to
- **Rule**:
  - the sandbox is given the door's address and the conversation's token, and each shell command the conversation's remote servers (alias, host, directory) as they are when it starts. `GET <door>/remote/dirs` → `{dirs: [{alias, host, dir}, …], words}`, the list as it is now (401 as below) and the sentences the commands say themselves, in the language of the conversation's maker (UX-I18); the commands read it first and act on it, and on their own copy of the list, with the English sentences, only when the door does not answer. With none attached, and for an alias the conversation does not have, they say that the agent asks the maker with the remote servers MCP Server's write (RD-C9). The system prompt of a turn that starts with a remote server names each — its alias, host, directory and the host's kind — from the list and the host's kind alone, never from the link, and says how the commands are used and judged, and that a server or directory not listed is asked of the maker with the remote servers MCP Server's write.
  - `ssh <alias> '<command>'`, or `ssh <alias>` with the command on stdin → `POST <door>/remote/exec` `{alias, command}`. `scp <alias>:<path> <local>` → `POST <door>/remote/pull` `{alias, path}`; `scp <local> <alias>:<path>` → `POST <door>/remote/push` `{alias, path, contentBase64}`. Each answers at once with the call's id, status and judgement, or `{ok:false, refused}` in words of the maker's language the agent is shown as they are, before any call: 401 for a token that does not carry the conversation's remote servers, 403 for a refusal of the gates (RD-I8, RD-I10), an empty command, one with a NUL or one too long, a path outside the directory or that names no file to write, and a file that is not base64 or is over 20 MB; 400 for a body that is not a JSON object; 413 for a body over its bound (RD-A20).
  - the command then reads `GET <door>/remote/calls/:id` → its status, its judgement, and once it is final the exit code, output, the bytes cut, an error, a refusal's words and, for a pull that is `done`, the file. Reading a final answer is collecting it (RD-I12). 404 for a call that is not a remote call of this conversation; 401 as above.
  - while asked it says once on stderr that it waits for the app, with the reasons. A refusal ends it with the person's words and status 255, an expiry with "the outcome is unknown" and 255. Its last stderr line is always `⟦remote <id> <auto|ask> <status>⟧`, which the conversation screen reads to show the call's verdict and status and to offer 물어봤어야 해요 on one that ran at once.
  - OpenSSH's options that change nothing here (`-T`, `-q`, `-n`, `-o`) are accepted and ignored; `user@alias`, a port, a key, a jump host, forwarding, a terminal, `scp -r` and a copy between two servers are refused with what to do instead.
  - `ssh --secret NAME[,NAME…] <alias> '<command>'` (the option repeatable, before the alias) → `POST <door>/remote/exec` `{alias, command, secrets}` with the slots' names, each once; 403 besides the above for a name that is not a slot's name and for a `password` customer domain (RD-I24).
- **See**: RD-I11 · SBX-I18
- **Why**: the agent uses the commands it already knows, and everything that is not one remote command on one attached directory is refused before a call exists.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sandbox/remote-shim/remote.mjs` · `quvi-agent/sandbox/remote-shim/scp.mjs` · `quvi-agent/sandbox/remote-shim/ssh.mjs` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemotePaths.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/SandboxRemoteDirs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerArgs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerExecutor.java` · `quvi-agent/src/main/resources/prompts/nativeloop.remote-dirs.prompt` · `quvi-web/src/main/java/com/daquv/quviweb/agent/RemoteDoorController.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/RemoteDoorListenerConfig.java`
- **Tests**: none
<!-- /generated -->

#### RD-C3 · The sandbox's `secret`
- **Applies to**: `secret <NAME> --about '<what it is>' [--starts-with <prefix>]`
- **Rule**: → `POST <door>/remote/secret` `{name, about, startsWith?}`, answered as `exec` is: 403 for a name that is not a slot's name, a description that is empty, longer than 500 characters or more than one line, a prefix longer than 64 characters or with a control character, and the app not linked (RD-I21). Its outcome is read the same way; `done` carries on stdout one line naming the slot, the value's length, the prefix check and how to use it — never the value; a refusal carries the person's words. While asked it says once that it waits for the person to put the value in the app.
- **See**: RD-I19 · RD-I21
- **Why**: the agent learns that the value is in and how to use it, and nothing it could leak.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sandbox/remote-shim/secret.mjs` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java`
- **Tests**: none
<!-- /generated -->

#### RD-C4 · The calls a remote server puts on the PC-call queue
- **Applies to**: the remote server kinds as the app reads them from `GET /relay/pending`, listed by its capability header (RD-I18)
- **Rule**:
  - `remote_exec {command, dir, alias, secrets?}` — run the command with the directory as its working directory; with `secrets`, as RD-I23 says.
  - `secret_request {name, about, startsWith}` — on no server; no use of a domain is asked of it. The app answers with a decision (`approve: true` once the person put a value in, else a refusal with their words) and then `POST /relay/:id/result` `{ok, length, startsWithOk}`; quring keeps those two values and reads nothing else of the body.
  - `remote_pull {path, dir, alias}` — read the file at the path, already resolved against the directory, and send it back with the result, at most 20 MB; a larger file, or one that is not base64, makes the call `failed` with why.
  - `remote_push {path, dir, size, alias}` — write the bytes read from `GET /relay/:id/content` to the path. The person's app may read them from the moment the call is listed, since it judges a script before the decision (RD-I3c).
  - `ship_send {name, size, sha256, tag?}` — created by a registered server, never by the sandbox, with the package's `url` besides, which the app is not shown: send the package to the domain's target directory (RD-I34). Listed only to an app that says `ship`. The app reads the package with `GET /relay/:id/package` (`Range: bytes=N-` passed on: 206, or 416 when the part is not a prefix any more) and reports each stage with `POST /relay/:id/report` `{stage, device, error?, remoteVerified?, sentBytes?, resumedFrom?}` → `{ok, stage, final}`, 409 once a final stage was taken; the creating server reads the last one as the call's `ship` `{stage, device, reportedAt, remoteVerified, sentBytes, resumedFrom, error}`.
  - a command is judged by the rules (RD-I3, RD-I3a); a pull is judged as a read, which runs at once unless an always-ask pattern is in its path; a push is judged as a write, asked but where RD-I3c lets it run, and a delivery is always asked. The app judges each again (RD-I2a). A call names an alias or a domain, never a host or a user: the app resolves them, and for a `password` domain quring does.
- **See**: SHL-C11 · SHL-C12 · RD-I33
- **Why**: a value the model writes can be made to name any host, so the call carries only what the conversation's list already bounds.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRulesService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/ShipSendArgs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/CustomerDomainTargets.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java` · `quvi-desktop/contracts/src/ship.ts`
- **Tests**: none
<!-- /generated -->

#### RD-C5 · The decision, the flag and stop
- **Applies to**: the app's routes for a remote call, and [지금 모두 중지]
- **Rule**: `POST /relay/:id/decision` `{approve, device, reason?, remember?}` — `remember` on an approval is kept by the app on the PC and copied by quring (RD-I6); a call the app took up by a remembered approval that has ended meanwhile is closed as not run; a refusal's words, at most 500 characters, come back to the agent as the command's outcome. `POST /relay/:id/flag` `{note?}` → `{ok:true}` when flagged now; `{ok:false}` for a call that was asked, not taken up yet, or flagged already. [지금 모두 중지] stops every call running on the app, closes every kept connection and empties every secret slot (RD-I20), then sends `POST /native/remote/stop-all`, which SHL-C14 owns.
- **See**: SHL-C12 · SHL-C14
- **Why**: the person's decisions and their stop act on the PC first, where the commands run.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-C6 · The 서버 screen and its routes
- **Applies to**: the 서버 screen's servers, for a signed-in person
- **Rule**: the screen lists the person's hosts — their reach rows, internal and customer, marked by kind and tier, the first row of a host standing for it — and, for a domain manager, every customer domain besides; anyone else reads only the domains they may use, read-only, and who may use each is shown to everyone. A customer row carries its target and jump host as RD-I28 states them, its agent switch, its authentication, its agent account (user name and kind, never a secret), whether an account is kept and a host key pinned, its always-ask patterns and its list of people; the people's shared account by user names and kinds goes to a domain manager only. An internal box's row carries its always-ask patterns. A manager's writes — a domain manager's on a customer domain, a box manager's on an internal box — answer `{ok:true, …}` or 400 `{ok:false, reason}` (`empty`, `too-long`, `duplicate`, `not-found`) and 403 for anyone else; deletion is `POST …/delete`. `GET /api/servers/account-recipient` answers, to anyone, the public key (an age recipient) a server encrypts accounts (RD-I31) and the secrets of settings (AGH-I35) to. A domain's own settings are read-only on the screen (RD-I28). When the reach file cannot be read now the screen says so. Inside the desktop app the screen opens the work space, whose host list is the same rows and opens them. The app draws it above the whole page, so nothing of the page may stand under it: a dialog or a menu takes it down, the voice's logo and the notices stand in the head row, notices that do not fit there push its top down, and while the voice's panel is there the work space leaves the bottom to it. In a browser a row says it opens in the desktop app.
- **See**: RD-I25 · RD-I28 · RD-I29 · RD-I30
- **Why**: one place for every server a person reaches, opened by the app that holds the connection, never by the page.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServerManagers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServersController.java` · `quvi-desktop/src/core/workspace.ts` · `quvi-desktop/src/main/workspace/sessions.ts` · `quvi-desktop/src/main/workspace/workspace.ts` · `quvi-web/frontend/src/servers/CommandRules.tsx` · `quvi-web/frontend/src/servers/ServerAccount.tsx` · `quvi-web/frontend/src/servers/ServersScreen.tsx` · `quvi-web/frontend/src/servers/api.ts`
- **Tests**: none
<!-- /generated -->

#### RD-C7 · What the app reads to connect
- **Applies to**: the app's reads of its hosts and its issuer
- **Rule**: `GET /native/hosts` → `{available, generatedAt, hosts:[{host, address, port, user, route, tier, jump?}]}`, the signed-in person's rows only, as the reach file writes them; `available:false` with no rows when the file cannot be read now. `GET /native/ssh-issuer` → `{url, email}`: the issuer's base address without a trailing slash, and the signed-in person's address every certificate's key ID must be; an answer without both is a deployment that names no issuer, and the app connects nothing that needs a certificate. The issuer's own contract is `POST <url>/sign` `{public_key, principal, host}` → `{certificate}`, with the person's ID token as a bearer token below Tier-1; `<url>/login?nonce=<nonce>` for the ID token below Tier-1; `POST <url>/step-up` `{public_key, principal, host}` → `{nonce, auth_url}` at Tier-1, then `POST <url>/sign` with `id_token` in the body. A 401 drops the kept token; a refusal of either call stops the connection with the issuer's HTTP status in its words. `GET /native/command-rules` → the trusted git organisations the deployment lists (RD-I32), read by the signed-in person's app after sign-in; an empty list, or an answer the app cannot read, leaves the app asking every clone, fetch and pull. `GET /native/ssh-domains` → `{domains:[{name, auth, target, jump, reach, canConnect, unavailable?}]}`, the customer domains the person may use: `canConnect` is true only for a `password` domain whose work space can be opened now (RD-I35), and `unavailable` says in words why another `password` domain cannot.
- **See**: RD-I25 · RD-I26 · RD-I27 · RD-I32
- **Why**: a deployment that brings its own issuer implements this one contract, and the app needs nothing else from quring to connect.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/NativeRemoteController.java`
- **Tests**: none
<!-- /generated -->

#### RD-C8 · The deployment's six settings
- **Applies to**: a deployment's configuration of remote servers
- **Rule**: the reach file's path; the certificate issuer's address; the customer-domain settings directory, a host directory mounted read-only into every instance; the list of trusted git organisations, plain text, one host and owner each; the largest file, in bytes, that the files pane of a `password` domain moves (RD-I35); the address the remote servers MCP Server is registered at (RD-C9). Each is optional; the absence of the first four is the off state RD-I25, RD-I26, RD-I28 and RD-I32 name, and without the fifth, or with 0, there is no limit; without the sixth it is the address at which the shipped compose file reaches quring-agent; only a value that is present and malformed — a reach file not in its format, an issuer address that is not a plain `https://` URL, an entry of the organisations list that is not one host and one owner, a size that is not a number of bytes, an MCP Server address that is not an `http(s)://` URL of its path — stops the start. Nothing else of remote servers is configured: the rules, the waits and the bounds are the product's.
- **See**: RD-I25 · RD-I26 · RD-I28 · RD-I32 · RD-C9
- **Why**: the first four were the company's own in q-play, and how large a file may pass is a site's own matter of its lines and its customers; the address differs where a site reaches quring-agent by another name, and only the deployment can say it — a request can claim any; everything else is the same for every deployer (ADR brad93).

<!-- generated: spec-links — do not edit -->
- **Code**: `docker-compose.quring.yml` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirSettings.java` · `quvi-agent/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### RD-C9 · The remote servers MCP Server: a read, and a write the maker confirms on a form
- **Applies to**: the MCP Server quring ships for remote servers, its tools `ReadRemoteServers` and `EditRemoteServers`, and the form it asks the maker with
- **Rule**:
  - the server is registered in quring's registry at the address it is reached at inside the deployment, and its protected resource metadata names quring as the authorization server and declares `pc.call`. It reads who calls only from the turn value quring gives it for a turn of the conversation's maker who holds that scope's Permission (SHL-C13), and takes a value only when it was made for this server's own address — the one the deployment gives (RD-C8), never one the request states. A call with none — another participant's turn — reads and changes nothing and says in words that the conversation's remote servers are its maker's.
  - `ReadRemoteServers` → whether the maker's app is linked; each attached server with its alias, host, start directory, kind and why it cannot be used now; the candidates with their kind, tier, whether usable and why not, and default directory; and 자주 쓴 곳 — the `server:dir` pairs the maker's conversations hold, counted once per conversation, the most used first and a tie by the latest attach, at most twenty; one on a server no longer offered is not listed.
  - `EditRemoteServers {op: attach, host?, dir?, alias?}` asks the maker with a form: `host` one of the maker's usable candidates, titled with its kind and tier; `dir` prefilled with the agent's `dir`, else the maker's most used place on that host, else the host's default directory; `alias` prefilled with the agent's when well formed and free, else the host's name with `-2`, `-3`… when taken. Its message says commands need the desktop app when it is not linked, says 둘러보기 is there inside the desktop app when it is, and lists up to five of 자주 쓴 곳. The form names the app's picker on `dir` (QAP-I7), so inside the desktop app the card has 둘러보기: it opens the picker (RD-I13), and the remote server the app then adds to the conversation answers the card, as an approval with its host, directory and alias. With no usable candidate nothing is asked, and the result says why.
  - `EditRemoteServers {op: detach, alias}` asks the maker to confirm taking that alias off; an alias the conversation does not have is refused naming the ones it has.
  - on the maker's confirm the change runs through RD-C1's validation, the list is marked (RD-C1), and the result names the alias, host, directory and kind and says the next `ssh <alias>` and `scp` use it, this turn's included; a place attached already — in the app's picker or on another card while the card waited — is taken as confirmed under the alias it has, and any other failed validation attaches nothing and says why. On a decline nothing changes and the agent is told in words not to ask again in that turn unless the person does. A client that does not declare form elicitation is refused and nothing changes.
- **See**: RD-I8 · RD-C1 · SHL-C13 · QAP-I7 · AGH-I29
- **Why**: the agent finds it needs a server and the maker lends their account, so the agent asks and the maker chooses; the question is MCP's own, defined by the server, so every client meets it the same way and quring's card stays one card for every server (ADR fzkken).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallTokens.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirsMcp.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteDirsMcpController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/SessionRemoteDirs.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### RD-A1 · An always-ask pattern asks even after a remembered approval
- **Applies to**: a remembered command whose host has a matching pattern
- **Rule**: it is asked.
- **Why**: the pattern is the server's word that something there is always a person's call; the memory is a conversation's.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A2 · The app's judgement has no always-ask pattern
- **Applies to**: the app's judgement
- **Rule**: it uses the base rules alone.
- **Why**: a call quring asked is asked whatever the app thinks (RD-I2a), and the patterns are the server's to keep.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A3 · A remembered approval made on one PC asks again on another
- **Applies to**: a person with two PCs
- **Rule**: the second PC asks again.
- **Why**: the app trusts only what was approved on it (RD-I2a).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A4 · The read-only list and the ask list are code, in two copies
- **Applies to**: a change to the base rules
- **Rule**: changing either list is a reviewed change to both copies and the case corpus; the app's copy ships only with an app release, and until then the app asks what the server lets run. Nothing — a server, a conversation, a setting but the list of trusted git organisations — widens them. On a customer server a read-only command missing from the list is asked.
- **Why**: that is the cost accepted for a list that only allows what it names (q-play ADR i0qt3s).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/commandrule/CommandRules.java` · `quvi-desktop/contracts/fixtures/command-rules.cases.json` · `quvi-desktop/src/core/commandRules.ts`
- **Tests**: none
<!-- /generated -->

#### RD-A5 · On an internal box what the ask list does not name runs, and a script's insides are not read
- **Applies to**: an internal box's command
- **Rule**: a command the ask list does not name runs at once, and a script the box keeps is not read; what the rules cannot read is asked (RD-I3a).
- **Why**: what is asked is what the rules can see changing something (q-play ADR rq4vj8).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A6 · A Tier-1 box's command is judged as any internal box's
- **Applies to**: a command on a Tier-1 box
- **Rule**: the same rules apply; the step-up is per connection, not per command.
- **Why**: the person's press on what the ask list names is the per-command control (RD-I3a, RD-I8b).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A7 · The agent can reach the person's sudo after the person approves that call
- **Applies to**: `sudo` on a server the person's account may raise on
- **Rule**: the call is asked (RD-I3b) and, approved, runs as any write.
- **Why**: the boundary is the account, and the person's approval is the control for that one call (ADR o4wn7s §4).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A8 · A pull of a customer's file runs at once, while a push is always asked
- **Applies to**: `scp` on a customer domain
- **Rule**: a pull is a read; a push is a write.
- **Why**: reading is what the agent switch lets the agent do on a customer domain, and that switch covers a customer's file coming into the sandbox; a write changes the server.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A9 · The sandbox's command waits longer than the agent's shell tool may
- **Applies to**: a remote call outlasting the tool call that made it
- **Rule**: a tool timeout shorter than the decision's wait ends the command, which says the outcome will come to the conversation, and it does (RD-I12). Nothing runs twice: the call stays one call.
- **Why**: a decision may take 10 minutes, and the agent's tool limit is not the person's.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A10 · A remote call, a net channel and a file go through the instance that holds the person's link
- **Applies to**: the gates of a remote call, of a net channel and of `scp`'s file
- **Rule**: all three ask that the person's app is linked, and are refused in words when it is linked nowhere. Two instances run only while one replaces the other (DEP-D26). Then an instance without the person's link asks the other live one: a new call is made there, a connection is opened there and its bytes pass between the two over a door only the instance key opens, and what a screen or an agent is told of "linked" counts both. An instance's own link comes first. One that does not answer within three seconds holds no link. Every later request about a call — the app's decision, its result, its read of a pushed file, the sandbox's read of a pulled one — is answered by the process that took the call, whichever instance it reaches, for as long as that process lives; once it is gone, a file it held (RD-A15) is gone and that call fails in words. When that process does not answer, the sandbox's question for a call's outcome is answered from the DB by the instance it reached; it starts nothing, and no other request is. A call that has ended still counts against stopping its process (DEP-D26) until its command has read the outcome, for at most the minute of RD-I12.
- **Why**: a turn that began on one instance runs there for hours while the person's app may be on the other, and binary is not persisted (DL-I14), so both the bytes and the file must go where the link is. A stopped process looks alive for a while, and a question refused then showed a command that had run as failed, which an agent may run again. The identity stays the request's own token and is checked again there: passing it on adds no right.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/LinkHolder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NetRelayAdmission.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NetRelaySocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/PeerChannel.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/PeerLinks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallOwner.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/NewPcCallOwner.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java`
- **Tests**: none
<!-- /generated -->

#### RD-A11 · A mesh VPN's ranges are sent to the PC, which never opens them
- **Applies to**: an address in a mesh VPN's ranges (`100.64.0.0/10`, `fd7a:115c:a1e0::/48`)
- **Rule**: it is not public, so neither the sandbox nor the server reaches it directly; the PC refuses it (RD-I17).
- **Why**: they are a mesh VPN's standard ranges, and the PC must not become a way into the VPN it may itself be on. They stay in code, as in q-play, since they are not a deployer's value.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A12 · A name that resolves to a public address where the connection starts goes direct
- **Applies to**: a host name, judged where the connection starts — the sandbox for its own, the server for a registered MCP Server's
- **Rule**: it goes direct, even if it means another host inside the VPN. The person reaches that host by its address, or by a name that resolves only there.
- **Why**: only where the connection starts can the name be judged before any byte leaves (ADR o4wn7s §4).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A13 · The PC's own network is told by its interfaces' names
- **Applies to**: the PC's interfaces
- **Rule**: an interface the app does not recognise as a tunnel counts as the PC's LAN and its subnet is never opened; a non-tunnel interface whose prefix cannot be read closes its whole address family.
- **Why**: a missed tunnel costs a refusal, never an opened LAN.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A14 · The network through the PC and remote servers are independent
- **Applies to**: a conversation's network through the PC and its remote servers
- **Rule**: a conversation may reach one API inside a customer's VPN with no server attached, or work on a server with no network open. An API's key, if it needs one, is in the sandbox as for any API; a service whose key must stay out of the sandbox is registered as an MCP Server instead (PID-I36); a key a command on a server needs is a secret slot (RD-I19).
- **Why**: each lends the PC for a different thing, and the person chooses each.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A15 · A file a call carries is not kept with its record
- **Applies to**: a pushed or pulled file
- **Rule**: a file waits in the local scratch of the instance that received it, never in the database (DL-I14), and a restart of that instance drops it. A pushed file waits beside the call until the call is over; a pulled one until the sandbox's command collects it — deleted then — or the conversation is told the outcome instead, or 30 minutes after the call ended; a sweep deletes what is left. The told outcome says the file did not enter the sandbox.
- **See**: RD-A10
- **Why**: a customer's file beyond what the conversation took has no reason to be kept.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java`
- **Tests**: none
<!-- /generated -->

#### RD-A16 · A secret request is a call on no server
- **Applies to**: `secret_request`
- **Rule**: it names no domain and asks no use of one: it is the person's own. Its outcome goes to the sandbox's command first and is told only if nobody collected it, as a remote call's.
- **Why**: the value is the person's and the PC's, not a server's.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A17 · A slot keeps the value from the agent, not from the server it is used on
- **Applies to**: a value given to a command on a server
- **Rule**: whoever controls the server can read what the command reads, and a value the command transformed — base64, hex, split across lines — is not masked; the person's approval of the command is the last line (RD-I22).
- **Why**: the command runs as the person's own account there (q-play ADR v7sq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A18 · A slot is on one PC
- **Applies to**: a person linked on two PCs
- **Rule**: the slot is on the one whose window took the request; the other fails a command that names it (RD-I23).
- **Why**: the value never leaves the PC it was typed on (RD-I19).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A19 · The console's picker is the app's, and a browser types the directory
- **Applies to**: choosing a directory
- **Rule**: the app's picker browses a customer's directories, which the console page may never list; in a browser the directory is typed (RD-I13).
- **Why**: the picker is the app's own page on the app's own session, drawn where an injected page cannot reach.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### RD-A20 · Bounds on display, memory and timing, not policy
- **Applies to**: the numbers of this domain
- **Rule**:
  - the tray lists the 10 most recent calls that ran at once, newest first; older ones are in quring's record;
  - a command is at most 65,536 characters, a directory at most 512;
  - stdout and stderr reach the sandbox's command at most 16 KB each, and the conversation at most 16 KB, head and tail with the cut marked by its size;
  - the sandbox's command reads its call about once a second; an answer of 4xx ends it at once, and it gives up after more than 10 failed reads in a row (no answer, or 5xx), saying the outcome will come to the conversation;
  - a settled call whose outcome was not collected within 60 seconds is told by a sweep that runs every 30 seconds — so 60 to 90 seconds after it settled — and a command still reading is not told over;
  - a kept connection sends SSH keepalives every 15 seconds on every hop and counts as dropped after 3 go unanswered;
  - the door reads a sandbox's request body up to 1 MiB for a command or a pull, and up to the base64 of a 20 MB file plus 64 KiB (about 26.7 MiB) for a push; the app's result is read up to 28 MiB on its route alone;
  - the app has 2 minutes to open a net channel, the bound a person has to confirm a host key;
  - the app's picker looks into at most 200 links of one directory to tell a directory from a file;
  - a secret request's description is at most 500 characters and its prefix at most 64; a slot's value at most 8,192 characters.
- **Why**: each is a bound a person or a machine needs; none decides what may run.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCallAppController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallController.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyController.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/RemoteDoorController.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **The PC-call queue** — the call, whose it is, the decision, the waits, stop-all and the record: `app_shell` (SHL-C11–SHL-C14).
- **The network through the PC's switch, the sandbox's door for it and a registered server's channel**: SHL-C10, SBX-I14, SHL-C17.
- **The app's link and sign-in**: SHL-C7, SHL-C8.
- **What the chat screen shows of a conversation's remote servers**: `console_chat` (CCH-I53). The screen wording: `ui_glossary.md`.
- **The sandbox's wall and its image**: `sandbox`.
- **Who may reach which server, the tiers, the accounts on internal boxes and what they may read, and the certificate issuer's own workings** (its keys, how it checks an ID token and a step-up, a certificate's lifetime, which boxes trust which authority): the deployment's access system, outside quring.
- **The work space's terminal and files** beyond the connections they share with a conversation and a `password` domain's sessions (RD-I35): the desktop app's code.
- **The agent MCP tools `ssh_exec`, `sftp_list`, `sftp_read`, `sftp_write` and `fleet_exec`**: q-play retired them for the sandbox's `ssh` and `scp` (ADR rd7pcn §2 (5)); quring does not carry them.
- **Building a package**: the deployer's packager, a registered MCP Server (RD-I34).

## Appendix

### Open questions

None.

### q-play 와 다른 점

| q-play | quring | Why |
|---|---|---|
| The server's command rules and the app's are one TypeScript file, equal byte for byte (RD-I2a) | quring's copy is a Java port; one case corpus that both test suites run keeps them equal | quring-agent is Java and cannot run the TypeScript; equality is checked on behaviour |
| Calls wait in the ship-relay store, created by q-play's MCP relay | Calls wait on quring's PC-call queue (SHL-C11–SHL-C14), created by quring's remote-call service when the sandbox asks with the conversation's token (RD-I33) | quring already has the queue the shell reads; one queue, one decision, one Audit Log line |
| The reach file (`/etc/q-play/ssh-reach.json`) and the issuer's address are required; without them the server does not start | Both are deployment settings; absent means no internal box and no certificate (RD-I25, RD-I26, RD-C8) | most customers have neither, and still attach customer domains |
| The customer-domain directory is q-play's own path, its files edited by managers on 서버 | A host directory the deployment mounts read-only into every instance; none means no customer domain; the 서버 screen keeps only what quring stores for a domain (RD-I28) | the domains are the deployer's, and several instances must read the same ones |
| The package is q-play's own, built by `package` and kept on its server; the app downloads `/ship/app/jobs/:id/package` | The package is the registered packager's: the call names its address, sha256 and size, quring reads it there and the app reads it from `GET /relay/:id/package` (RD-I34) | quring builds no package (ADR brad93); the address stays off the PC as q-play's package stayed behind the sign-in |
| The app reports each step of a delivery to the ship record (`/ship/app/jobs/:id/report`), which the agent's `ship_job_status` reads | They go to the PC call (`POST /relay/:id/report`), whose creator reads them with the call's state | the record is the creator's; quring keeps only the call |
| The app's upload starts from 0 (`fastPut`); only the server's resumes from a checked part | The app's resumes the same way (RD-I34) | the rule is the delivery's, whoever uploads |
| [내려받기만] is offered on 서버's button only; an agent's `ship_send` asks [보내기] or [취소] | The call's own window offers [보내기], [내려받기만] and [취소] | quring has no button: every delivery is a call |
| git trusts the company's GitHub organisation, hard-coded in both copies of the rules | The deployment lists its trusted git organisations, an empty list trusts none, and the app takes the list from quring (RD-I32, RD-C7) | what a deployment trusts differs from site to site, so it is configuration (CTO) |
| "Company VPN", "control-plane", "the company's GitHub organisation" | "the deployer's network", "the deployment's access system", "the trusted git organisations" | no name of one deployer in the product |
| Deploy managers manage customer domains; the configured CTO sets the box and person switches | Holders of two quring Permissions, one each (RD-I30, PID-I16) | identity is quring's |
| A person switch the person set themselves before their own switch retired reads as on | Every person switch is a box manager's | quring never had a person's own switch |
| An outcome nobody collected starts the speaker's turn | It starts the maker's turn, with no @mention even when the conversation has several people, and stays a message, seen by the maker alone, when no turn can start; a room closed to agents gets nothing (RD-I12) | a quring conversation has several participants, and its remote servers are the maker's |
| The certificate's key ID is the person's company Google address | It is the person's quring account address (RD-I26) | identity is quring's |
| The speaker's turn makes the call and the speaker's app runs it | Only the maker's own turn makes one and the maker's app runs it; another participant's turn gets no call and is told in words (RD-I8, SHL-C11) | a quring conversation has several participants; its sandbox, PC network and calls are the maker's |
| Two slots; "linked on either slot" | Any instance; "linked" anywhere, the net channel on the instance holding the link (RD-A10) | quring runs as instances, not blue/green slots |
| A file a call carries waits in the database beside the call, read from either slot | It waits in the receiving instance's local scratch, and `scp` is made only on the instance holding the link (RD-A10, RD-A15) | binary is not persisted in quring (DL-I14), and quring routes nothing between instances |
| `DELETE /webchat/sessions/:id/remote-dirs/:alias`, under `/webchat/` | No route: the remote servers MCP Server's `EditRemoteServers {op: detach}`, confirmed by the maker on its card (RD-C9) | the screen has no control for remote servers (ADR wpdbe7) |
| The sandbox's door is `/mcp-relay/remote` on the app server | A listener of its own on the web tier, on the sandbox's closed list (SBX-I14) | the sandbox reaches only listed destinations |
| The remote kinds live in the company extension of the shell | The shell runs them itself (SHL-C15) | the company uses the one installer quvi ships (ADR brad93) |
| `password` sessions run in q-play's Node server, sealed with `QPLAY_QUVI_TOKEN_KEY` | They run in quring-agent, sealed with quring's own key (RD-I31) | quring is the server |
| Setting or removing a kept account and forgetting a host key pin leave no admin audit line, since the request's body is a secret | Each is one Audit Log line naming the domain and which account or pin, never the body (RD-I28) | quring's Audit Log line carries names and codes only, so it can record the change without the secret |
| The admin audit line of an always-ask pattern's add or remove carries the request body, the pattern itself | The line names the server and add or remove, and carries the pattern's size only (RD-I4) | quring's Audit Log carries no text a person wrote, only its size |
| Kept accounts, host key pins and always-ask patterns change only on 서버 | Also by a confirmation card in the conversation, on the same service and Permission, its secrets typed into the card; a private key typed into the card's one-line field is folded back into its lines (UX-I20) | every console write of quring is also a card the person confirms; the card's secret field is one line |
| The domain sheet tells a person who is not a manager whether they can connect with the kept account | Not said; the window shows whether an account is kept and who may use the domain (RD-I29) | quring's 서버 view holds no per-person connection state for a kept account |
| The stderr marker reads `⟦q-play remote …⟧` | It reads `⟦remote …⟧` (RD-C2) | no product name is said to the model (QRG-I7) |
| The sandbox's `package` assembles a release on q-play's server and `upload` sends it | quring builds no package; a registered MCP Server (the deployer's packager) provides the file and creates the `ship_send` call on the PC-call queue (RD-I34, SHL-C13) | what a deployer's release holds is the deployer's |
| A result waits 30 minutes after its approval (RD-I12) | The same, for every PC call (SHL-C12) | a wait for a command that ran belongs to every kind, not to remote servers alone |
| The agent once had the MCP tools `ssh_exec`, `sftp_*` and `fleet_exec` | Not ported | q-play retired them for the sandbox's commands (ADR rd7pcn §2 (5)) |
| Remote servers are part of the conversation's setup: picked in [새 대화] before the first message or in the setup sheet, saved with its presets and carried by a new conversation started from one | The maker attaches and takes them off during the conversation, a running turn included, each change holding from the next remote call (RD-I8) | quring has no setup sheet and no presets (#11018); a change made while the agent works must reach that work (CTO) |
| A turn's sandbox is given the setup's remote servers, which its commands use | Each command reads the conversation's list from the door as it is now (`GET <door>/remote/dirs`, RD-C2) | the list can change during the turn |
| 자주 쓴 곳 counts every session of a conversation whose setup held the place, and lists all of them | It counts the maker's conversations that hold the place now, and answers at most twenty (RD-C9) | a quring conversation is one session and has no setup to keep a past pick; a bound keeps what the agent reads short |
| The person picks a conversation's remote servers in the setup sheet; the agent, when it needs a server, asks the person in prose | The agent asks through the remote servers MCP Server's write and the maker chooses the server and directory on a form on the conversation's card; the screen has no other control for it (RD-I8, RD-C9, CCH-I53) | quring has no setup sheet, the agent is the one that finds it needs a server, the maker lends their account (ADR fzkken), and the screen holds as little as it can (ADR wpdbe7) |
| The console stream's `remote` signal says the remote servers, the PC network's switch or the app's link changed, or [지금 모두 중지] | The list stream's `session.changed` for the conversation, sent only when its remote servers change; the screen shows neither the link nor the switch (CCH-I53, RD-C1) | quring's list stream reaches every instance through the participants' marked rows; the app's link lives in the memory of the instance holding it and has no row to mark |
