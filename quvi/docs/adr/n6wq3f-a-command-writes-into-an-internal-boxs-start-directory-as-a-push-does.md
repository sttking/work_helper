# n6wq3f. A command writes into an internal box's start directory as a push does — Decision Record

> Date: 2026-12-28
> Decision: On an internal box, a redirection, `tee`, `curl -o`, `cp`, `mv` and `sed -i` that write a file under the start directory are judged as a push of that file is. Where the rules cannot tell the place, or cannot read what goes into a shell script, the command is asked.
> Rejected: letting quring's judgement alone decide, so that no app release is needed — the second judgement on the PC is what holds when the server does not (RD-I2a); following `cd` as a shell does — whether one succeeds or is in a subshell is not in the text; letting a script of unknown content through because running it is not asked either — the write is the only ask it meets.
> 영향 도메인: `remote_dirs`

## 1. Context

ADR p5wd2n lets `scp` write into the start directory with no ask, and ADR s8kd3v judges a script's content there. The same file written by `cat > file` was asked every time. The person who answers the asks had decided that a file's write is judged by its path and content, and not asked.

## 2. Decision

- **One judgement for a file.** Path and content are asked about by the functions a push uses, so the two cannot drift.
- **The place is a set.** Each `cd` of a line adds a directory and removes none; a relative path must be inside from all of them. It asks a little more than a shell would need and is never wrong about a `cd` that failed. A line that can move `~` or `cd` itself is not read.
- **A script the rules cannot read is asked.** A download saved as `.sh` is the case in mind. The window says how to write it so that its content is judged.
- **A download under a name that is not data's is asked**, since code brought from outside runs unasked afterwards, as with a clone from an organisation that is not trusted. A data name does not help when the same line gives the file to an interpreter as its script, or to a program the rules do not know (`make -f`, `java`, `go run`). `python3 parse.py a.json` is not asked: there the file is what a script of the box reads.
- **`cp`, `mv`, `sed -i`** overwrite a file as a push does and lose no more. They are taken only in the plain form; `cp -r` can lay hidden files over a home.
- **Links** are seen only on the host, so the app looks there first, as it does for a push — also at what `mv` moves, when another command of the line may write through it.

## 3. Consequences

- The app judges with its own copy, so fewer asks are seen only from its next release; until then it asks what the server lets run.
- An unasked command that writes a file costs a few SFTP round trips before it runs. A box without SFTP refuses it, as it does a push.
- Not seen: a link the same line brings by a program or by git (`git pull`, `git merge`, `git stash pop`), whose code would run unasked too; a downloaded file with a data name that a later command runs; a `cd` hidden in a function's redefinition, a file without a script's name that a later line runs with a shell.
- Little is saved by this alone. Of the 64 calls asked on 2026-12-28 until 07:50, 26 were pushes the server had let run and an app older than ADR p5wd2n asked; five held a redirection or a file command, and four of those are asked for something else too. Containers were 26.

## Appendix

### Changelog
- **2026-12-28** — A relative path may also be under the directory a `cd` of the line names (ADR q8zt5d).
- **2026-12-28** — Written.
