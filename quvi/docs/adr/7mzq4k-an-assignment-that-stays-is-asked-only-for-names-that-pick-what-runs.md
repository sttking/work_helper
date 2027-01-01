# 7mzq4k. An assignment that stays for the rest of the line is asked only for names that pick what runs — Decision Record

> Date: 2026-12-27
> Decision: On an internal box, `PATH=…; cmd`, `export LD_PRELOAD=…; cmd` and their like are asked when the name picks which program or code runs, or when the shell decides the name. Any other variable is not asked.
> Rejected: asking every such assignment — `D=…; ls "$D"` is how a script line is written, and nothing is guarded by asking it; the allow-list of ADR dehdgh here too — it would do the same.
> 관계: supersedes ADR vk7t3n, which asked every export and a wider list of bare names
> 영향 도메인: `remote_dirs`

## 1. Context

The rules asked `PATH=/opt/x ls` and let `PATH=/opt/x; ls` run: an assignment with no command after it runs nothing by itself, and `export` is on no list. The names after it are judged by what they usually run, so a changed search path makes `ls` another program than the one judged.

ADR vk7t3n closed this the same day by asking every `export` but a time zone's or a locale's. The person who answers the asks then set the measure for all command rules: nearly every ask is approved, so only what matters is worth asking, or the review means nothing.

## 2. Decision

- **The names**: where programs, libraries or modules are looked for (`PATH`, `LD_*`, `PYTHONPATH`, `NODE_PATH`, `PERL5LIB`, `CLASSPATH` …), options that make an interpreter or a tool load code (`NODE_OPTIONS`, `PERL5OPT`, `JAVA_TOOL_OPTIONS`, `TF_CLI_ARGS*`, `ANSIBLE_CONFIG`, `ANSIBLE_BECOME*`), and names whose value another program runs (`BASH_ENV`, `ENV`, `PS4`, `PAGER`, `EDITOR`, `LESSOPEN`, `GIT_SSH_COMMAND`, `GIT_CONFIG*` …).
- **The ways to set one**: an assignment on its own, `export`, `declare`, `typeset`, `readonly`, `local`, `unset`, `read`, `mapfile`, `getopts`, `printf -v`, and the variable of `for` and `select`. A name the shell expands cannot be read, and is asked.
- `export PATH="$PATH:/opt/x"` is asked too: the rules do not tell what a directory added holds.
- A name reference (`declare -n`) is asked, since it sets a variable under another name. `set -a` is not: what it exports is an assignment judged by its own name.
- **Not on the list**: names that only say where data or settings are, such as `HOME`, `KUBECONFIG` and proxies, and `IFS` and the locale, which change how words are split or read and not which program runs. A settings file can name a program, but these are ordinary in a script line.
- An assignment directly before a command keeps ADR dehdgh's allow-list.

## 3. Why

This is a deny-list, which lets through a name it misses; ADR dehdgh rejected one for the assignment before a command. Here every ordinary variable would be asked otherwise, and a person who presses for each of them stops reading (q-play ADR rq4vj8). The rules catch mistakes and are not a sandbox: the same box runs `/opt/x/ls` by its path.

## 4. Consequences

- **`remote_dirs.md`** — RD-I3a names the rule. RD-I3 is unchanged: a customer server asks every assignment and `export`.
- A call the server asks is always asked (RD-I2a), so this holds from the server's deploy, before the app's copy is released.

## Appendix

### Changelog
- **2026-12-27** — Written.
