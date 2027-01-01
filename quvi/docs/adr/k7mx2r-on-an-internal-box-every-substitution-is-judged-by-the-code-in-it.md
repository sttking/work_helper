# k7mx2r. On an internal box every substitution is judged by the code in it — Decision Record

> Date: 2026-12-29
> Decision: On an internal box, backquotes, `<(…)` and `$((…))` are judged as `$(…)` is: the commands in them are judged like any command, and the line is asked when one of them is, or when the rules cannot tell where the code ends.
> Rejected: the same on a customer server — nobody asked for it, and its line of reads is an allow-list; reading `>(…)` — a command that takes output writes or runs something more often than it reads; letting any command take a `<(…)` — an interpreter, `make -f` or `source` would run what it prints; asking for every name in an arithmetic — `((x))` and `[[ x -gt 1 ]]` already run and evaluate the same value.
> 영향 도메인: `remote_dirs`

## 1. Context

The rules read only a `$(…)` whose end they were sure of. Backquotes, a process substitution, an arithmetic expansion and a `$(…)` with another one between quotes were asked for their shape, though they held nothing but reads. Of the 130 commands asked between 2026-12-28 23:07 and 2026-12-29 18:01, 12 were asked for a substitution alone. The record keeps no command, so which shapes they had is not known. The person who decides chose to change it.

## 2. Decision

- **Code first.** Each substitution's code goes to the judgement `$(…)` already has, at any depth the rules follow.
- **Ends are certain or asked.** A `case`, a comment or a here-document in a `$(…)`, a double quote inside quoted backquotes, a `<(…)` joined to a word and anything else in an arithmetic are asked as before.
- **What takes a `<(…)`.** Commands that only read the files they are named, by a list, and an input redirection, where an interpreter is asked already.
- **Arithmetic runs a value.** A name whose value is `a[$(…)]` runs that code when it is read. A line that holds such a text and reads a value in `$((…))` is asked, also when a `]` stands before the substitution (`a[b[1]+$(…)]`). So is a `$((…))` naming a variable that picks what runs (`PATH`), which it could set.
- **Closed on the way.** `${x:-<(…)}` ran its code unasked on an internal box, the code not being looked at. It is asked now, whatever it holds.

## 3. Consequences

- A customer server's judgement, a script's content and the search for `sudo` read as before.
- Not seen: a value built from pieces, or read from a file, that arithmetic then evaluates; the same is so for `((x))`, which was never asked.
- Fewer asks are seen only from the app's next release, which judges with its own copy (RD-I2a).

## Appendix

### Changelog
- **2026-12-29** — Written.
