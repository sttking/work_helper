# hv3n8c. A customer server's reads are judged by what they do, not by how they are written — Decision Record

> Date: 2026-12-28
> Decision: The read-only list is judged on the command line as a shell reads it — the reader the internal boxes already use — so quoting, a wildcard, a loop, a condition or a command substitution around reads is not asked. What ties a line together is allowed beside the list, and so are the showing uses of four commands.
> Rejected: letting one more character through in the old reader — the next ask is for the next character; the ask list on a customer server — there a missing name must cost a press, never a silent run; a backquote — the reader does not delimit it.
> 영향 도메인: `remote_dirs`

## 1. Context

A person was asked about a search in a file, piped to `cut` and `head`, because its pattern held a backslash inside double quotes. The reason named a character, not an act. On a customer server the rules refused every construct the first reader did not model: any `$`, backslash, newline, comment, parenthesis or wildcard before a checked command. Internal boxes had a reader that models them since ADR ks4p2m and ADR b9rx4e.

## 2. Decision

- **One reader.** `readShell` finds every command of the line, those inside a substitution included; each must be on the read-only list and keep its constraints, and none may write a file. The old reader is removed.
- **Beside the list**, what only holds a line together: `for` over written words, `while read`, `if`, `test` and `[`, `true`, `false`, `sleep`, `set -euo pipefail`, `printf`, and `timeout`, `xargs` and `find -exec` when the command they run is a read. `xargs` and `-exec` hand over names, so only a command no option can make write is allowed there.
- **Four commands in the uses that only show something**, each by an allow-list of its options: `command -v`, `ss` but to kill a socket or dump, `ssh-keygen -l`, and `openssl version`, `x509 -noout` and `s_client`. They were asked and approved on a customer server for reads. `s_client` connects, so it is allowed to the server itself, written as `localhost`, and only when it is given no input: what it reads it sends to the service, which may act on it. A name the rules cannot tell to be the server's own is asked. They stand apart from the read-only list, which the internal boxes' rules read too: there the same names are judged as before.
- **A variable** is not asked when the line itself sets it, under a name that means nothing to a shell or a program. Any other may be a secret of the environment, and is asked. For a command judged by its options, a variable is accepted only when its value is written at the start of the line; then the value is judged in its place.
- **A wildcard** is not asked when no name it becomes could be an option: the word begins with a written character, or, for `find`, ends as no action does.
- **Still asked, by name**: `sudo`, a write or a removal, a service, a connection (`/dev/tcp` by redirection too), a command off the list, a command left in the background, an environment variable, and what the reader cannot follow.

### What the same review closed

Each of these ran unasked, or would have under the shared reader; they are now asked on both kinds of server.

- `$'…\'…'` ends in one place for bash and in another for a plain shell, so a command could stand outside the quotes the rules saw.
- A lone `{` or `}` among the arguments cut the command there, hiding an option after it.
- `$[…]` is arithmetic that can run a command.
- A `sed` script the rules cannot read was let through when it held a `$`; `awk` can call a function by a name put together in the program.

## 3. Why

An ask that guards nothing is approved without reading, and then so is the one that matters (q-play ADR rq4vj8). The list still allows only what it names (q-play ADR i0qt3s), so the customer's system is as guarded as before: what changed is that the rules read the line instead of refusing to.

## 4. Consequences

- **`remote_dirs.md`** — RD-I3 is rewritten; the glossary's pipeline of reads becomes a line of reads.
- An internal box runs such a line at once as `read-only` rather than `internal`.
- A read of a secret file by a listed command is judged as before: not asked, unless the domain's always-ask pattern names it (RD-I4).
- By RD-A4 the app's copy ships only with an app release; until then the app asks what the server lets run.

## Appendix

### Changelog
- **2026-12-28** — Written.
