# q8zt5d. A command writes under the directory its line enters too — Decision Record

> Date: 2026-12-28
> Decision: On an internal box, a relative path a command writes to is judged under each directory a literal `cd` of the line names as it is under the start directory. Every place the path may be must still pass.
> Rejected: following `cd` as a shell does — whether one succeeds, or is in a subshell, is not in the text; letting an absolute path anywhere on the box through as well — nothing in the line then says where it works; taking the entered directory as the only place — after `cd x;` the next command runs where it was when `cd` failed.
> 영향 도메인: `remote_dirs`

## 1. Context

ADR n6wq3f lets a command write under the start directory with no ask, and already reads a relative path from every directory a `cd` names. But each of those places had to be under the start directory, so a line that begins with a `cd` to a neighbouring directory and keeps its output in a log there was asked, though the same line started in that directory was not. The directory is the agent's own choice in both.

## 2. Decision

- **The places stay a set; what a place must be under changes.** A path read from the directory a `cd` names must be under that directory. The start directory is always in the set too, so a `cd` that failed is covered.
- **What a file is still decides.** A hidden name, a system directory, a home's `bin`, a secret's name and a script's content are judged on the whole path, after `//` and `/./` are taken out of it.
- **`/tmp` is not entered.** Any account can leave a link there, and a write follows it. A file directly under it is let through where naming it whole already was.
- **Links.** The app asks the host where the entered directory really is. A file that leaves it by a link, or a directory that is a link to a place that is asked, stops the command before it runs.
- **All writers alike**: redirections, `tee`, `curl -o`, `cp`, `mv` and `sed -i` share the judgement.

## 3. Consequences

- Fewer asks are seen only from the app's next release, which judges with its own copy (RD-I2a).
- A command may now write under any directory of the box that the login can write to and that is not asked for by name, such as another service's data directory. An overwrite there is judged as in the start directory.
- Still asked: a `cd` to `..`, `-`, a variable or a substitution, `env -C`, and a line that sets `HOME` or `CDPATH`.
- On 2026-12-28 until 20:00, about 40 of 206 asked commands on internal boxes held a write to a file, and 11 of them nothing else. The record keeps kinds and no command, so how many of the 11 were asked because of a `cd` is not known; one was seen.

## Appendix

### Changelog
- **2026-12-28** — Written.
