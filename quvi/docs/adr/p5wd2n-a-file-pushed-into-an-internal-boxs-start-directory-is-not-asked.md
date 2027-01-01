# p5wd2n. A file pushed into an internal box's start directory is not asked — Decision Record

> Date: 2026-12-27
> Decision: On an internal box, `scp` into the start directory runs at once, over a file that is there too. A path that can change a login, what runs by itself, or a secret is asked, and so is every push on a customer server.
> Rejected: asking only when a file is there already — the person chose not to be asked at all; no exception — a start directory is often the home, where `.ssh/authorized_keys` and `.bashrc` are.
> 영향 도메인: `remote_dirs`

## 1. Context

Every push was asked, about 170 in four days on internal boxes, and every one looked at was approved. The person who answers the asks set the measure: only what matters is worth asking.

## 2. Decision

- **Inside** is read from the path as written, by both copies of the rules. What a link makes of it is known only on the host, so the app, which already refuses a path that leaves the directory there, also refuses one that a link takes to a file the rules ask about, and names the real path.
- **Hidden names are asked as a kind**, not from a list of known files: shells, ssh, systemd's user units, git hooks and most tools keep settings, keys and code to run under one. Four that nothing on a box reads by itself are let through.
- **Names of secrets and keys** (`*.env`, `*.pem`, `credentials.json`, `secrets/` …) are asked: overwriting one breaks or replaces a credential.
- The start directory itself counts: in `~/.ssh` or `/etc` every push is asked.

## 3. Consequences

- **A pushed script can now run with no ask at all.** RD-I3a runs a script the box keeps whatever it does inside; the ask at the push was the one place a person met it, though the window showed the path and size and not the content. What the script does — `sudo`, a deletion, a service restart — is not judged. This is accepted here only as the result of not asking a push; asking a command that runs a file pushed unasked in the same conversation would close it, and is not decided. (Closed by ADR s8kd3v: a pushed script's content is judged at the push.)
- The app shows fewer asks only from its next release; until then it asks what the server lets run (RD-A4).

## Appendix

### Changelog
- **2026-12-27** — Written.
- **2026-12-27** — §3: a pushed script's content is judged (ADR s8kd3v).
- **2026-12-28** — A command that writes a file there is judged the same way (ADR n6wq3f).
