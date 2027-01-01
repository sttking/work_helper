# Conversation files — Business Intent

> ID prefix: CFL

## 1. Purpose / Why

The agent writes most of the code now; a person reads it — to see where a word comes from, to open the file a step named, to check what a change touched. Before this, reading meant asking the agent to print a file or opening GitHub. The 파일 tab of the conversation's right panel gives the working directory as a folder tree, the two searches of an editor — a file by its name, a word in every file — and the file itself, without leaving the conversation (ADR r2fk8n).

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| name search | Find the files whose path holds the query's letters in order, best first. |
| word search | Find every line of every file that holds the word. |

### Other terms

- **Working directory**: the conversation's own directory in its sandbox — the repositories it cloned, its attachments, its results and whatever else the agent wrote there.
- **Tree**: the working directory's folders and files, as the name search lists them.
- **Reader**: one file shown as numbered lines, coloured by its language where the colouring knows it.

## 3. Invariants

#### CFL-I1 · The tab only reads
- **Applies to**: the 파일 tab
- **Rule**: nothing in it writes, moves or deletes a file.
- **Why**: two searches and a reader were asked for; editing is the agent's (ADR r2fk8n).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CFL-I2 · Only one's own working directory
- **Applies to**: every search and read
- **Rule**: a person searches and reads only their own conversation's working directory, inside its sandbox; a path is read only when it resolves inside that directory. The query and the path reach the sandbox as arguments, never as script text.
- **Why**: the sandbox is the conversation's; a link that points out of the directory is not followed.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CFL-I3 · The whole working directory is covered
- **Applies to**: the tree and both searches
- **Rule**: they cover the whole working directory, leaving out git's store and installed packages, and honour a repository's ignore file: a build output or a local `.env` inside one is not found.
- **Why**: as an editor's search across a folder does (ADR r2fk8n).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CFL-I4 · The word is a fixed string
- **Applies to**: word search
- **Rule**: the word is matched as a fixed string, ignoring case unless it has a capital letter.
- **Why**: a person looks for a phrase or a name, not a pattern.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CFL-I5 · Caps
- **Applies to**: the searches, tree and reader
- **Rule**: a word search returns at most 1,000 lines, a name search at most 50 candidates from at most 50,000 files (the tree lists the same), and a file over 2 MB or holding a NUL byte is not shown; past a cap the screen says so.
- **Why**: the response and the page stay small (ADR r2fk8n).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CFL-I6 · A conversation's files are kept a number of days after their last use
- **Applies to**: the files of a conversation quring keeps — what a person attached and what the agent made, earlier versions included
- **Rule**: they are deleted together once none of them was added, read or changed for longer than the period; the conversation's text stays. The period is what a System Admin saved in conversation (AGH-I35, area `workspace-retention`), else the deployment's own value, else 90 days; 0 deletes nothing. A saved value stands from the next cleanup, without a restart, and clearing it gives the deployment's value back. The confirmation card of a change that deletes more says that files already past the new period go at the next cleanup. A change is an Audit Log line.
- **Also**: a file sent to a room goes with its message (MSG-I2). How long the conversation itself is kept is TR-C5.
- **Why**: how long results stay is a choice customers differ on (QRG-I1). A person returns to a result weeks later, so the first value is 90 days and not a week.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/WorkspaceRetentionArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/WorkspaceRetentionSettings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/SessionWorkspaceService.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### CFL-C1 · The tab's four reads
- **Applies to**: the four reads under `GET /webchat/files/`
- **Rule**:
  - **Tree** (`tree?thread=`): every listed file in path order, and whether the listing stopped at its cap.
  - **Name search** (`names?thread=&q=`): the best candidates, best first: a match in the file's own name, at the start of a word and in a run counts more, and a shorter path wins a tie; an empty query gives the first paths in order. Says when the listing stopped at its cap. A conversation with no sandbox yet says so.
  - **Word search** (`grep?thread=&q=`): path, line number and line text of each hit; says when it stopped at its cap. An empty word finds nothing.
  - **Read** (`read?thread=&path=`): the file's text and size, or that it is too large, not text, or cannot be read.
- **Why**: an editor's two searches and a tree to walk (ADR r2fk8n, ADR p9wq4d).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CFL-C2 · The tab
- **Applies to**: the 파일 tab
- **Rule**: 파일 이름 · 단어 검색 and one box. While the box is empty the tree stands under it — folders first, each opened by hand, kept open while a file is read, and 새로고침 reads it again; a query shows results as the person stops typing. A word's hits are grouped by file with the word marked; a hit opens the reader at its line, a name opens it at the top; 검색 결과 goes back. The reader scrolls sideways inside the panel with the line numbers held at the left, and 줄바꿈 — or Alt+Z or Ctrl+Z, as VS Code's word wrap, but not while typing in a box — wraps long lines, kept across files.
- **Why**: the box searches what the tree lists (ADR p9wq4d).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CFL-C3 · A path in an answer
- **Applies to**: an inline code in the conversation's messages naming a file (a path with a folder or an extension, maybe `:line`)
- **Rule**: it is a link to the 파일 tab, opening that file at its line. The path is taken relative to the working directory, absolute under it, or with a leading `./`. A path that is no file of the working directory is looked for as a result file (`outputs/<path>`), then as a file of a repository (`<folder>/<path>`), then as the tail of a longer path, a bare file name included; the first step that finds exactly one file opens it, and one that finds several lists some of them in path order and opens none. A search that stopped at the listing's cap opens nothing and says so, while a result's name and a full path do not depend on the listing. Each is read under CFL-I2. Nothing found says the file cannot be read, and a sandbox that could not run the read says that instead. The panel shows, and a drag carries, the file's own path relative to the working directory. An inline code that only looks like a path (`console.log`) is a link too, and opening it says the file cannot be read; a fenced block and an inline code that is not a path stay plain, and a notice or a card outside the conversation does not link.
- **Why**: a name seen once in a partial listing is not known to be the only one, and a name not seen is not known to be absent (ADR 4tj44o).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CFL-C4 · Dragging a path into the message
- **Applies to**: a file of the tree, a name's candidate, a word's hit, the open file's path
- **Rule**: dragged onto the conversation, it lands in the composer where the caret stood, as `path` — or `path:line` for a word's hit — with a space either side, and is sent only when the person sends. Only on a pointer screen: a phone has no drag, so there it is copied or typed. A file dragged in from the computer is still an attachment (CCH-I17).
- **Why**: a dragged path is part of the draft, like typed text.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### CFL-A1 · Searching wakes a stopped sandbox
- **Applies to**: the searches
- **Rule**: searching wakes a stopped sandbox, as a result file's download does; a conversation whose sandbox was never made has nothing to search.
- **Why**: the files are read inside the sandbox (CFL-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- The right panel and its other tabs: CCH-I51. What the agent shows a person to look at: `canvas`. Result files' download chips: CCH-I41.
