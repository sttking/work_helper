# yme5iy. What a conversation attaches is a remote server with a start directory — Decision Record

> Date: 2026-12-23
> Decision: what a conversation attaches is called a **remote server** (원격 서버), and the path chosen with it its **start
>   directory** (시작 디렉토리) — in the agent's tools (`ReadRemoteServers`, `EditRemoteServers`), the prompt, the sandbox's
>   commands, the screens and the specs. What it does is unchanged.
> Rejected: keeping "remote directory" — it names the attachment by the part that bounds nothing; renaming the tools alone — the
>   agent and the screen would then call one thing by two names; dropping the directory — a command needs a place to start and
>   `scp` a place to stay in.
> 관계: partially supersedes [fzkken](fzkken-remote-directories-are-attached-through-a-remote-machine-mcp-server-that-asks-the-maker-with-a-form.md) §2 (2) — the names of the two tools. Issue #11558.
> 영향 도메인: remote_dirs · app_shell · console_chat · sandbox · ui_ux · deployment · web_auth

## 1. Context

A conversation attaches an alias, a host and a directory, and quring called the whole a remote directory, the name q-play gave
it. The person who used both the 서버 screen and the attached directories asked why the tool is not named for the server.

## 2. Decision

1. The attachment is a **remote server**. Its directory is the **start directory**: where a command starts and what `scp` stays
   inside.
2. The tools are `ReadRemoteServers` and `EditRemoteServers`. A call under a former name is an unknown tool, as MSF-I6 has it
   for quvi-data's own.
3. Texts that name the attachment to an agent say it is a machine reached over ssh and not an MCP server.

## 3. Why

- **The directory is not a boundary.** The boundary of a command is the account it runs as (RD-I1): it starts in the directory
  and may go anywhere the account may. "Attach a directory" tells the person they lend less than they do.
- **The agent decides by server.** It calls the tool because the work needs a server; the directory is a detail of the answer.
- **One word with the 서버 screen**, which shows the same hosts.
- The cost is that "remote server" is also how one speaks of a remote MCP server, which (3) answers where an agent reads it.

## 4. Consequences

- **`remote_dirs.md`** — the vocabulary defines remote server and start directory; RD-C9 names the tools. No rule changes.
- **`app_shell.md`, `console_chat.md`, `sandbox.md`, `ui_ux.md`, `deployment.md`, `web_auth.md`** — the name only.

## 5. Intended asymmetries / exceptions

- **Names no person or agent reads keep `remote dir`**: the table, the paths `/api/sessions/:id/remote-dirs` and
  `GET <door>/remote/dirs`, the sandbox's `QUVI_REMOTE_DIRS`, the MCP Server's own `serverInfo.name`, the code's classes and
  string keys, and the spec file's name. Installed apps and built sandbox images call the paths and read the variable.

## Appendix

### Changelog
- **2026-12-23** — Written.
