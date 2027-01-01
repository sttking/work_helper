# z3n8qe. File tools become one shell interpreter over the session workspace — Decision Record

> Date: 2026-12-10
> Decision: `ListFiles`, `ReadFile`, `EditFile`, `MoveFile` and `DeleteFile` are replaced by one tool, `Bash` — a shell
>   interpreter written in quvi that starts no process and whose only world is the session workspace (reads anywhere in
>   it, writes under `outputs/`). Documents and sheets are read as text extracted beside them. `WriteFile` keeps only what
>   the shell cannot make: xlsx, docx, pptx, filled templates and Data Endpoint rows in an `.html`. QuviBot gets the same
>   shell.
> Rejected: `find` and `limit` arguments on `ReadFile` — a one-file grep that grows an argument per verb; programmatic
>   tool calling in an embedded language (Starlark- or Monty-like) — it hides the per-call gates inside code, and the
>   problem is file handling; a container sandbox — removed for its cost (x8k3vn); a library for the shell or its regular
>   expressions — no dependency is added.
> Relation: partially supersedes [x8k3vn](x8k3vn-the-agent-sandbox-is-removed-sql-and-system-functions-do-the-analysis.md)
>   §2.2 and §3 ("nothing in quvi runs a command on behalf of a model"). Issue #9851.
> 영향 도메인: `quvibot.md` (BOT-C31, BOT-C32, BOT-C33, BOT-C34, BOT-C44) · `nl2sql_runtime.md` (I18) ·
>   `mcp_server_forward.md` (MSF-IO8) · `mcp_guardrail.md` · `document.md` (DOC-I8)

## 1. Context

A report bigger than the model window could not be changed in one place. `ReadFile` returned text from an offset up to a
quarter of the window and had no way to find a string or read less; a `limit` the model passed was silently ignored. To
edit one element of a million-character `index.html`, the agent read it from start to end, each read filling a quarter
of the window, until compaction dropped what it had read and it read again (#9851).

The first proposal added `find` and `limit` to `ReadFile`. That is grep over one file with literal text, and the next
requests were already visible: several files (a report is `index.html`, `styles.css`, `data/`, `ui/`), a pattern, a
line count. Each would be another argument. Agents given a shell and files instead of per-verb tools did better on the
same work (Vercel removed 80% of a text-to-SQL agent's tools for bash and files: success 80% → 100%, time 275 s → 77 s),
because the commands are ones models have seen countless times.

quvi had no shell because it had no sandbox: x8k3vn removed the sidecar that ran a real one, for its cost (a second
image, per-account uid switching, a shared volume, unrecoverable writes). Isolation, though, need not be an OS boundary.
An interpreter that implements the commands itself, over a file system that is only the session directory, cannot reach
anything else (the approach of just-bash, and of Monty for Python).

## 2. Decision

1. **One shell.** `Bash` runs a script in an interpreter inside the quvi JVM: quoting, pipes, `&&` `||` `;`, redirection,
   here-documents, globs, `for` loops, and the common file commands (`ls` `find` `cat` `head` `tail` `wc` `grep` `sed`
   `sort` `uniq` `cut` `tr` `diff` `mkdir` `cp` `mv` `rm` …). It starts no process and reaches no network, environment or
   host path. A missing command is refused with the list of those it has.
2. **Its world is the session workspace.** Paths are relative to the session directory; leaving it, links and the
   workspace's record files do not exist. Reads reach the whole session; writes, moves and removals only `outputs/`.
3. **The limits are the isolation.** A time cap per call, a cap on the text one command handles, and a step cap on regular
   expression matching (Java's engine, matched over a counting character sequence, so backtracking stops at the cap),
   and a cap on what one call writes — bytes and files, moved ones included — so a loop cannot fill the shared disk.
4. **Documents and sheets are extracted beside the original**, before a call reads them: `{name}.md` for pdf, docx and
   pptx, `{name}.{sheet}.csv` per sheet of xlsx and xls, line N = row N and field K = column K. Extracts are read-only, an
   upload already holding the name is not overwritten, and a file that cannot be extracted is named once with its reason.
5. **Overlapping tools go.** `ListFiles`, `ReadFile`, `EditFile`, `MoveFile`, `DeleteFile` are removed; their deployed rows
   become `Bash` and the nodes that linked them link `Bash` (`formerNames`). `WriteFile` loses `content`: it makes xlsx,
   docx and pptx, fills templates, and puts Data Endpoint rows into an `.html` the shell wrote — QuviBot's only xlsx.
6. **What the file tools guarded, the shell's writes keep**: csv and tsv get a BOM and formula-looking cells kept as text,
   changed `.html` and `.js` return syntax errors, and the workspace file size cap holds. Images are shown by the shell's
   `view` command for one turn, as `ReadFile` showed them.
7. **No library.** The interpreter, its commands and the regular expression guard are written in quvi.

## 3. Why

The cost x8k3vn removed was the container, not the shell. An interpreter has no image to ship or air-gap, no uid to
switch, no volume to share; writes go only to the agent's own `outputs/`, as `WriteFile` and `EditFile` already did. What
it does not have that a container had is a kernel's resource limits — inside a shared JVM the time, text, step and write caps
are the whole bound, which is why they are a rule (BOT-C44), not a tuning.

Programmatic tool calling was weighed and not taken. It shortens a chain of tool calls whose results would fill the
window, but quvi already keeps rows out of the conversation on the server side (assembly SQL, `SaveResultToFile`,
`placements`, Data Endpoints), and confirmation cards, approval gates, Branch writes, the tool call guard and Trajectory
grading all count one tool call at a time — code that calls tools would hide those calls. The problem here was files.

Data lookup stays SQL. Measured on structured data, a bash-only agent did much worse than SQL (53% against 100%) while a
hybrid that checked SQL results against files did best; the shell is for the workspace's files, not for the customer's
data.

## 4. Consequences

- **`quvibot.md`** — BOT-C31 reads attachments with the shell over extracts; BOT-C32 is the shell's output budget with a
  continuation by narrowing; BOT-C33 names `view`; BOT-C34 writes text files with the shell and keeps the csv guard;
  BOT-C44 is the shell's isolation.
- **`nl2sql_runtime.md`** — I18's built-ins are `Bash`, `WriteFile`, `SaveResultToFile`, `UpdatePlan`, `Skill`,
  `SearchWeb`; "no path runs code" becomes "no path runs a program".
- **`mcp_server_forward.md`** — MSF-IO8: `WriteFile` puts endpoints into a page the shell wrote; `EditFile` is gone.
- **`mcp_guardrail.md`**, **`document.md`** — the tool names follow.

## 5. Intended asymmetries / exceptions

- `WriteFile` stays a tool beside the shell: the formats it writes are binary or need the server (masked rows, AskData
  tables), which no shell command can produce.
- A file the agent wrote under `outputs/` as xlsx, docx or pptx gets no extract — extracts are made for uploads. The agent
  knows what it wrote.
- The shell's output is cut at the end, not windowed from an offset like `ReadFile` was: the continuation is the command
  itself (`sed -n`, `tail -c +N`).

## Appendix

### Changelog
- **2026-12-10** — Written.
