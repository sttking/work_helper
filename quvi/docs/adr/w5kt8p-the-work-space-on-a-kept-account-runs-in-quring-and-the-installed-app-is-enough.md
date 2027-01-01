# w5kt8p. The work space on a kept account runs in quring, and the installed app is enough — Decision Record

> Date: 2026-12-27
> Decision: quring runs a person's terminals and files panes on a `password` customer domain itself, over the person's app, speaking the messages the app already has. A file has no size limit unless the deployment sets one.
> Rejected: a new version of the app — the messages are in every version since 0.3.0, and a release would only delay it; the package delivery alone (RD-I34) — it carries packages a registered server built, not a file a person has, and gives no terminal; a fixed size limit — people send packages of about 1 GB by hand, and what is too large depends on the site.
> 영향 도메인: remote_dirs

## 1. Context

- The app opens a `password` domain only when the server says `canConnect`, and quring did not say it: such a domain had `ssh` and `scp` from a conversation, `scp` up to 20 MB, and nothing by hand.
- The account must not reach the PC (RD-I31), so the app cannot open the session itself.

## 2. Decision

1. **The session is the one of an approved call** — the same checks, route, host key pins and record — with the kinds `shell` and `files` beside `tool`.
2. **One SSH session for each terminal and each files pane**, tied to the link that opened it.
3. **Every transfer has an SFTP channel of its own.** The client sends writes ahead of their confirmations, so two transfers, or a transfer and a listing, on one channel would read each other's answers.
4. **What is typed is recorded by the echo**, as q-play does: a line the remote did not show whole is recorded as hidden.
5. **The limit is a setting** (`quvi.agent.remote.files-max-bytes`), 0 by default.

## 3. Why

- The path of an approved call was already checked against the ways a customer's server is reached; a second path would have to be kept equal to it.
- A person at a terminal is not the conversation's agent, so the agent switch does not close it. Who may use the domain does (RD-I29).

## 4. Consequences

- **`remote_dirs.md`** — RD-I35, RD-C7, RD-C8.
- The link takes text messages up to 1 MiB, as the web tier in front of it does; a piece of a file is about 350 KB of text.
- A deploy ends no open terminal at once: the instance being replaced keeps the link while a connection runs over it (SHL-C20).

## 5. Intended asymmetries / exceptions

- A person's upload is taken up by its length, as q-play's was; only a package delivery compares sha256 before it does (RD-I34). The person sees the file and can check it in the terminal beside it.
- A piece that failed to be written may be reported with a later piece, or at the end, not with itself.
- A folder whose listing passes one message (some thousands of entries) is refused and is read in the terminal. Showing a part of it as if it were all would be worse.
- A secret whose characters appear in order in the output before the next line break is recorded: the record goes by the screen, not by guessing at prompts.

## Appendix

### Changelog
- **2026-12-27** — Written.
