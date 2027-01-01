# k7wbx3. A whiteboard is an Excalidraw file, merged shape by shape — Decision Record

> Date: 2026-12-28
> Decision: a `.excalidraw` file opens in the Canvas in Excalidraw's own editor, bundled with the screen. A person saves by hand; a save over a file that changed meanwhile is merged with it shape by shape before it is written.
> Rejected: tldraw — its SDK needs a license key in production; a whiteboard page the agent writes — nobody else's tool opens it and each would be another editor; last write wins — a person's minutes of drawing are lost to an answer's one line; a lock while someone edits — an answer would wait on a person who left the panel open; automatic saving — every pause would become a version and a file the agent reads half drawn
> 영향 도메인: conversation_model, sandbox

## 1. Context

A person attached a whiteboard and was refused, and had asked before to bring in what they drew elsewhere, see it in the Canvas and change it. Every file opens in the Canvas (CNM-I27), but none was changed there by hand: a workbook, a document and a PDF are changed by asking the agent. So there was no rule for a person and an agent changing one file, only that an earlier version is kept (SBX-I23) and that the workspace's side wins over the container's (SBX-I12).

## 2. Decision

- The file stays an Excalidraw file: JSON, MIT, opened by the maker's own site, an Obsidian plugin and an editor extension, and readable by a model.
- The editor is the maker's React component, loaded when the first whiteboard is opened. Its fonts are served by the deployment. The address it falls back to for a font, a public CDN, is cut out at build, and the build fails when that line can no longer be found.
- Saving names the version that was read. The server writes only over that version; the screen merges, in the browser, from the three versions it holds: the one it read, the person's and the file's.
- Where both changed the same thing the person's stands, because they are looking at it, and the agent's is kept as an earlier version.
- The agent names the shapes to add, change or remove, and the server does it on the file as it stands (SBX-I27). It is never given the JSON to write again. What it drew it sees as a picture made by the person's browser, since the library does not draw on a server; the shapes themselves are read from the file, so a turn with no browser still reads them.

## 3. Why

How others do it, read on 2026-12-28:

- Excalidraw's MCP app saves the person's edit to the browser two seconds after the last stroke and tells the model in a line what was added, removed and moved. The agent continues from a checkpoint and adds or deletes elements rather than writing the whole drawing. An edit of both at once is not addressed.
- Obsidian's Excalidraw plugin merges element by element when the file changes under an open drawing, and takes the higher `version` number. That number counts edits, so a side that changed an element more often silently beats the other.

Merging by element is right and choosing by count is not: with the version both started from at hand, each side's changes are known and only a real clash needs a choice. It is done in the browser because the person's side is there and unsaved.

The fonts are 13 MB of the image, nearly all of it Xiaolai, which draws Hangul and Han by hand in 209 slices; a browser fetches only the slices a drawing uses. Liberation is left out for its licence, as it is of pdf.js; text set in it is drawn in the reader's own Arial or Helvetica.

What other whiteboards can bring, from their makers' own pages on 2026-12-28:

| From | As shapes to edit | Otherwise |
|---|---|---|
| Miro | no way found: a board exports as a picture, a PDF or a CSV of its text | attach the picture or PDF; the agent can draw it again |
| FigJam | no way found: PNG, JPG and PDF, sticky notes and tables as CSV | the same |
| draw.io | not directly: its exports hold no Excalidraw format | PNG, SVG or PDF; its `.drawio` file is XML that the agent reads and can draw again |
| Mermaid | yes: the editor's own Mermaid insert turns a flowchart into shapes | other kinds of diagram come in as a picture |

No importer is built.

## 4. Consequences

- **`conversation_model.md`** — CNM-I29 holds the rules of opening, saving and merging.
- **`sandbox.md`** — a person's save counts apart from a turn in SBX-I23, and SBX-I12 keeps what the container wrote where a person's change won over it.

## 5. Intended asymmetries / exceptions

An attached whiteboard is changed as a new file under `outputs/`, a result in place: a person's original is not rewritten in any tier (SBX-I4), by hand either.
