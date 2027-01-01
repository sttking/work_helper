# p9wq4d. An HTML result opens locked, as docmill's documents do, and the 파일 tab is a tree — Decision Record

> Partly superseded 2026-11-07 by [e3mh8r](e3mh8r-a-result-opens-on-the-canvas.md): (1) — a result chip's 열기 opens the file on the canvas, and the new tab is gone. docmill's archive and the shared lock stand, and so does the tree.

> Date: 2026-11-07
> Affects: partly supersedes [r2fk8n](r2fk8n-the-conversation-panel-finds-files-by-name-and-by-word.md) §2 (1) · `../spec/console_chat.md` (I41) · `../spec/conversation_files.md` · `server/src/common/SandboxedHtml.ts` · `server/src/controllers/{web-chat,docmill-archive,files}.controller.ts` · `web/src/chat/{composer,FilesPanel}.tsx`

## 0. Summary / TL;DR

1. **An HTML result chip has 열기**: the file opens in a new tab, inline, under the same lock docmill's archive already
   opens its HTML documents with — CSP `sandbox` without `allow-same-origin` or `allow-scripts`, nothing fetched but
   data-URI images and fonts and inline styles. The lock is one policy now, in one place, for both.
2. **The 파일 tab starts from the working directory's folder tree**; the two searches stay above it.

## 1. Context

A person asking the agent for an HTML page got a download chip, saved it and opened it — every time. docmill's archive
had already settled that: it draws an HTML document in place, locked in an opaque origin, because the console's origin
holds login sessions and the document is written by a model (an inline script there would be XSS). "docmill 도 그냥 문서
편집이니까" — the two are the same kind of thing, so they should open the same way (2026-11-07). Showing it inside
the panel (an iframe) needs the console's frame policy changed (`web_auth.md` I15) and was not chosen.

For reading files, a tree to walk was asked for beside the searches (2026-11-07).

## 2. Decision

1. A result chip whose name ends in `.html` or `.htm` offers 열기 beside its download; the route serves it inline under
   the shared lock only when asked to (`view=1`) and only for such a name. Every other file, and an HTML file not
   asked to be opened, is still a download.
2. docmill's archive and the result chip take the lock from one place; changing it changes both.
3. The 파일 tab shows the folder tree while its box is empty — the same files the name search looks through, folders
   first, each opened by hand and kept open across a read; a query in the box shows the search's results instead.

## 3. Alternatives

- **In the panel, as an iframe** — the page would sit beside the conversation, scripts optionally running; needs the
  frame policy changed and, done properly, an origin of its own (control-plane's DNS and certificate). Not now.
- **Scripts allowed (`allow-scripts`)** — a mock that reacts to clicks would work; a model's script would run under the
  console's address, which makes a fake login page convincing. Not chosen.
- **A lock of the chip's own** — two policies for one kind of file drift apart. Not chosen (decision 2).

## 4. Consequences

- An HTML result opens as a still page: its scripts do not run, and an image it links rather than embeds does not
  show — as with docmill's documents, which embed theirs.
- The tree lists what the name search lists: a gitignored file and anything past the listing's cap are not in it.
