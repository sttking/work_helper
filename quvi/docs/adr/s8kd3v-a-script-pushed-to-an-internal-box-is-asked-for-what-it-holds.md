# s8kd3v. A script pushed to an internal box is asked for what it holds — Decision Record

> Date: 2026-12-27
> Decision: What a shell script pushed to an internal box holds is judged by the command rules before it is written. A line that deletes, raises privilege, changes a service, connects elsewhere or opens a secret is asked once, at the push, with the line shown; nothing else about the content is.
> Rejected: asking when the pushed file is run — the person would meet the ask later, on a file already there, and at each run; judging every file — documents and data hold such words without running them; asking a line the rules cannot read — most scripts have one, and the ask would say nothing.
> 영향 도메인: `remote_dirs`

## 1. Context

Since ADR p5wd2n a push into the start directory is not asked, and RD-I3a runs a script the box keeps whatever it does. A script written and then run met no ask at all. The person who answers the asks chose to keep a dangerous file from arriving over being asked at the run.

## 2. Decision

- **A script** is a file with a shell's extension or a shell's `#!` line. Any other file is judged by its path alone.
- **The commands that count** are a list of its own, taken from the ask list; the ask list's own rule then judges each. The whole ask list would ask nearly every script: copying, installing, building an image and an argument with a variable are on it, and are what scripts are for.
- **What cannot be read is passed over**, the reverse of RD-I3a. There the unread part is the command itself; here the ask is for a mistake seen, and an unread line is not one.
- **The app judges the bytes it writes.** It reads the content before the decision, so quring's word is not enough here either (RD-I2a), and what was judged is what is written.
- **An approval covers the runs.** Running the script stays under RD-I3a.
- **256 KB** of a script are read, and lines up to 4,000 characters: beyond it is data.

## 3. Consequences

- It catches mistakes, not intent. Not seen: code in another language (Python, a Makefile, a playbook, a Dockerfile), `eval` and `trap` code, a command a variable names, a download that is then run, a database client, overwriting by `>`, `mv` or `cp`, a script inside an archive, a file pushed under another name and renamed.
- Of 166 shell scripts in thirteen of the company's repositories, 93 hold such a line. These run servers and deliveries; the share among what an agent pushes is not known, since pushed content is not kept.
- Deleting one's own temporary files is asked, as it is when typed. Of the 166, 6 are asked for nothing else; the person chose to keep asking them, and to look again at what the Audit Log counts after the release.

## Appendix

### Changelog
- **2026-12-27** — Written.
