# b5jgva. The agent's own notes stand in one folder that is not attached — Decision Record

> Date: 2026-12-28
> Decision: a file the agent keeps to manage a conversation (a to-do list, progress notes) goes under `outputs/working-notes/`. The server attaches nothing from that folder under an answer and brings nothing from it to another session. The agent is told to say in the answer what changed and how the note stands.
> Rejected: instructions alone, with the notes outside `outputs/` — tier `none` writes only under `outputs/`, and what a container keeps elsewhere never reaches the workspace, so the Canvas cannot open it; leaving out `.md` files or names such as `TODO.md` — it hides the Markdown a person asked for; a tool or an argument that marks a file as not to attach — Claude Code and Codex write files with tools of their own, which take no such mark.
> 영향 도메인: sandbox, orchestrator_adapter

## 1. Context

Every file a turn makes or changes under `outputs/` is attached under its answer. The agent is told that only `outputs/` reaches the person, so it kept its to-do list there too, and each line added to the list put the file under the answer again. The person asked for a short account in the message instead, for every conversation in quring and not only their own.

## 2. Decision

| Decision | Value |
|---|---|
| Where | `outputs/working-notes/`, at the top of `outputs/` only |
| What the server does | leaves the folder out of a turn's result files and of what a sub-session hands over, in the one place both orchestrator kinds go through |
| What the agent is told | the folder, what to say in the answer, and to copy a note to `outputs/` when the person asks for it — in the instructions of Claude Code and Codex, and in the shell's description on the self-run loop |
| What stays | the files, their earlier versions, the carry and the retention of `outputs/` |

## 3. Why

- Only the agent knows for whom it writes a file. A folder lets it say so with any tool that writes files, as `earlier versions` already does for versions.
- A mistake falls on the harmless side: a note written elsewhere is attached, as before. A result put in the folder by mistake is not lost; it can be asked for.
- The instruction alone would leave the attaching to the model's care, and the folder alone would leave the agent not knowing it. Each needs the other.

## 4. Consequences

- **`sandbox.md`** — SBX-I28 is new.
- **`orchestrator_adapter.md`** — AGH-I37 names the notes among the rules an orchestrator is given.

## Appendix

### Changelog
- **2026-12-28** — Written.
