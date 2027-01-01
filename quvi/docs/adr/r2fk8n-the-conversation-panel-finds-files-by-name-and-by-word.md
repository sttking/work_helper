# r2fk8n. The conversation's panel finds files by name and by word — Decision Record

> Partly superseded 2026-11-07 by [p9wq4d](p9wq4d-html-results-open-locked-as-docmills-and-files-are-a-tree.md): (1) — the tab also shows the working directory's folder tree. The rest stands.

> Date: 2026-11-07
> Affects: `../spec/conversation_files.md` · `../spec/console_chat.md` (I51) · `server/src/modules/files/` · `server/src/controllers/files.controller.ts` · `web/src/chat/FilesPanel.tsx`

## 0. Summary / TL;DR

The conversation's right panel gets a **파일** tab with the two things a person does with code now that the agent
writes most of it: **find a file by its name** and **find a word in every file**, then read the file. It is read only
and covers the conversation's whole working directory. The searches run in the conversation's sandbox with ripgrep.

## 1. Context

People read code more than they write it — the agent writes it. Reading meant asking the agent to show a file, or
opening the PR on GitHub. Asked what an editor would give them inside q-play, the answer was the two searches of an
editor — find a file by name (an editor's quick open) and find a word in every file (its search across files) —
"딱 이 두 기능만 잘 돌아가면" (2026-11-07). Editing code, a debugger, a terminal and language intelligence were not
asked for.

## 2. Decision

1. Two searches and a reader, nothing more: no editing, no keyboard shortcut of its own (the person meant the
   features, not the keys).
2. **The whole working directory** (decided 2026-11-07), not only the conversation's repositories; git's store and
   installed packages (`.git`, `node_modules`) are left out, and inside a repository its ignore file is honoured, as an
   editor's search does.
3. **The word is a fixed string**, case-insensitive unless it has a capital (ripgrep's smart case).
4. **The caps** (decided 2026-11-07, "보통"): a word search returns 1,000 lines; a name search returns 50 candidates out
   of at most 50,000 files listed; a file over 2 MB is not opened. Past a cap the screen says so.
5. A path is read only when it resolves inside the working directory; a file holding a NUL byte is not shown.

## 3. Alternatives

- **A code editor (Monaco, an LSP) or openvscode-server in the sandbox** — far more than was asked; the latter also
  needs an address outside the console, the live-screen problem.
- **The two editor shortcuts (Ctrl+P, Ctrl+Shift+F)** — first read that way; the person meant the searches.
- **Only the picked repositories** — not chosen (decision 2).
- **Caps of 300 lines · 30 names · 1 MB, or 5,000 · 100 · 10 MB** — the smaller and larger choices offered.

## 4. Consequences

- A search wakes a stopped sandbox, as a result file's download does.
- A gitignored file (a build output, a local `.env`) is not found by name or word, as in an editor's default search.
