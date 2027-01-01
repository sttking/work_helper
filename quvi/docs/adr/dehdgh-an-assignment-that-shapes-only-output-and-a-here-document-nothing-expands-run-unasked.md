# dehdgh. An assignment that shapes only output, and a here-document nothing expands, run unasked on an internal box — Decision Record

> Date: 2026-12-27
> Decision: On an internal box, `TZ`, `LANG` and `LC_*` with a plain value before a command are not asked; a here-document whose body the shell leaves as written is read like a quoted one, and is data to any filter, not to `cat` alone. `env` reads its operands as env does.
> Rejected: a list of dangerous names — it lets through every name it misses; the same on a customer server — RD-I3 allows a known set there; asking every assignment — nothing is kept from happening by asking about a time zone.
> 영향 도메인: `remote_dirs`

## 1. Context

A person was asked about `TZ=<zone> date +%T; tail … | cut …` on an internal box, with the reason that an assignment stands before the command (issue #11450). The rules did not look at the name. The same issue listed two here-document asks that guard nothing: an unquoted delimiter over a body with nothing to expand, and filters such as `grep` and `jq` as takers.

## 2. Decision

- **What the ask on an assignment guards**: a variable can make another program run (`PATH`, `LD_PRELOAD`, `PAGER`, `GIT_*`, `BASH_ENV`) or change how a command is read (`IFS`). The names that cannot are an allow-list: `TZ`, `LANG` and the `LC_` categories.
- **The value is an allow-list too.** `TZ` takes a zone's name, never a path, which libc would open. A locale is C, POSIX or one of UTF-8: in some older charsets a character's second byte is a backquote or a backslash, so a shell would read other code than the rules did. An expansion is asked.
- The command after the assignment is judged as if it stood alone, so `sudo`, a removal or inline code is asked by its own name.
- **What the ask on an unquoted delimiter guards**: the shell expands `$`, a backquote and a backslash in the body. A body with none reaches the command as written.
- **Filters** — `cat`, `head`, `tail`, `wc`, `cut`, `tr`, `paste`, `sort`, `uniq`, `grep`, `sed`, `awk`, `jq` — take a body as they take `cat file |`, which already ran unasked. Options that make standard input a program (`-f`) are still asked.
- **`env`**: a lone `-` is `-i`, `-a`/`--argv0` takes a value, and an operand with `=` is an assignment even when quoted. Before this, `env - rm …`, `env -a x rm …` and `env 'LD_PRELOAD=…' ls` ran unasked.

## 3. Why

An ask that guards nothing trains the person to press without reading, which lets the ask that matters through (q-play ADR rq4vj8). Both lists allow what they name, so a missing name costs a press and never a silent run.

## 4. Consequences

- **`remote_dirs.md`** — RD-I3a names both. RD-I3 is unchanged: a customer server still asks every assignment and here-document. By RD-A4 the app's copy ships only with an app release, and until then the app asks what the server lets run.

## Appendix

### Changelog
- **2026-12-27** — Written.
