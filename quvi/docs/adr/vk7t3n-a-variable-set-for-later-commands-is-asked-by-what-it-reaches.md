# vk7t3n. A variable set for later commands is asked when it reaches them — Decision Record

> ⚠️ **Superseded by ADR [7mzq4k](7mzq4k-an-assignment-that-stays-is-asked-only-for-names-that-pick-what-runs.md)** (2026-12-27) — an export is no longer asked whatever its name: both forms are asked only for names that pick what runs. Nothing of this record stays in force.
> Date: 2026-12-27
> Decision: On an internal box, exporting a variable is asked unless it shapes only output, as before a command; a bare assignment is asked only for the names the shell reads itself or a login session commonly exports.
> Rejected: asking every bare assignment — `x=1; echo $x` changes nothing outside the shell, and the ask would be a reflex; a list of names for exports too — ADR dehdgh rejected it, since it lets through every name it misses.
> 영향 도메인: `remote_dirs`

## 1. Context

`PATH=/x ls` was asked, but `PATH=/x; ls` and `export PATH=/x; ls` ran unasked: the rules took words that are only assignments, and `export`, as running nothing (issue #11450). Both do to the next command what the asked form does to its own.

## 2. Decision

- **Exports** — `export`, `declare`/`typeset`/`local`/`readonly` with `-x`, and `set -a` — put a name into every later command. They are held to the allow-list of ADR dehdgh: `TZ`, `LANG` and `LC_*` with a plain value. A name without a value is asked, since its value was set elsewhere. `-n`, a name reference, is asked with them: it sets a variable under another name.
- **Bare assignments**, also by `declare` and a loop's header, stay in the shell unless the name is already exported or the shell reads it. Those names are a list: `PATH`, `IFS`, `HOME`, `LD_*`, `BASH*`, `GIT_*`, pagers, proxies and the like. `LANG` and `LC_*` are on it, since a shell takes a new character set at once; a UTF-8 or C value passes.

## 3. Why

The list of names can miss one only when a box's session exports a name that is not on it. Everything the line itself exports is held to the allow-list, so the miss is narrow, and the alternative asks about every shell variable.

## 4. Consequences

- **`remote_dirs.md`** — RD-I3a names both. A customer server is unchanged: RD-I3 asks all of these already.
- More is asked, so the server's copy alone closes the gap (RD-I2a).
- Other builtins that set a variable or register code — `read`, `printf -v`, `mapfile`, `${NAME:=…}`, `trap`, `alias`, `hash -p` — are still not read.

## Appendix

### Changelog
- **2026-12-27** — Written.
