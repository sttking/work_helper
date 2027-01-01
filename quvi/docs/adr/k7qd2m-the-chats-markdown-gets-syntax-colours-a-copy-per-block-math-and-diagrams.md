# k7qd2m. The chat's markdown gets syntax colours, a 복사 per block, math and diagrams; a diagram is the one drawn markup — Decision Record

> Date: 2026-10-05
> Affects: `../spec/console_chat.md` (I36 · "Text rendering") · `web/src/chat/Markdown.tsx` · `web/src/chat/Mermaid.tsx` · `web/src/chat/Markdown.css` · `web/src/chat/botText.ts` · `web/package.json`

## 0. Summary / TL;DR

- The one markdown renderer of the islands (chat bubbles, summaries, notices, announcements, the PR-of-the-month
  page) now colours a fenced block by the language it names, puts a bar with that name and a 복사 over every block,
  draws `$…$` / `$$…$$` as formulas, and draws a ```mermaid block as a diagram.
- **The safety rule of #621 stage 1 stands — no HTML from the
  message reaches the DOM — with one named exception**: the diagram's SVG, a string a library returns. It is built at
  the library's strict level (text encoded, no click handlers, no raw HTML labels) from the fenced text alone, and the
  renderer, not the message, decides that a block is a diagram.
- The old dialect's conversion keeps the language name on a block (it used to drop it), so a stored message and a
  marked one colour the same way.
- A `$…$` span whose closing `$` is followed by a digit is not a formula — Pandoc's rule — so "$5 와 $10" is a price.

## 1. Context

The renderer was built as the smallest thing that unifies three renderers (deferred to #621 stage 1):
GFM, line breaks, safe links, no raw HTML. A fenced block was a single-colour box with no language on it, and the
dialect conversion even dropped the language name, so there was nothing to colour by. A richer
renderer — syntax colours, a per-block 복사, math and diagrams — was asked for on 2026-10-05.

Two things made this a decision and not a feature: a diagram library draws by handing back markup, which the
renderer's safety stance forbids, and `$` is a currency sign in prose as well as a formula delimiter.

## 2. Decision

1. **Syntax colours by the named language only.** rehype-highlight with its common language set and detection off:
   a block without a name stays plain, and an unknown name stays plain rather than refused. The palette is a set of
   tokens in the renderer's stylesheet — light by default and a dark set under the console's dark themes and the OS
   dark preference — so no theme of the console gets an unreadable block.
2. **A bar over every block** with the language name and a 복사 that copies the block's text (not the bubble's — the
   bubble's 복사 keeps giving the whole original, I36). The bar is the renderer's own element around the `<pre>` the
   markdown tree produced.
3. **Math by remark-math and KaTeX**, with trust off (no `\href`, no `\includegraphics`) and a formula that does not
   parse shown as its text. One rule added on top: a span whose closing `$` is followed by a digit goes back to its
   characters (Pandoc's rule, which remark-math does not have). The server's escaping helper does not escape `$`;
   this rule is what keeps a price in a bot sentence a price.
4. **Diagrams by mermaid, lazily, at the strict level.** The library is a chunk fetched the first time a diagram is on
   the screen (it is several times the size of everything else the chat loads). The block is its highlighted code
   until the picture arrives and stays its code, with a one-line notice, when the source does not draw. The SVG goes
   in as markup — the one place in the islands — and only from a block the renderer itself recognised as `mermaid`.
   The diagram's theme is chosen when it is drawn; a theme switch recolours it on the next render of the message.
5. **The dialect conversion keeps the language name.** `botText.ts` writes ` ```java ` back out as the fence's info
   string, so old rows, card texts and typed messages colour the same way as marked ones.

## 3. Alternatives

- **Colour every block, guessing the language when none is named.** Detection on short snippets is wrong often
  enough to be noise (a shell line read as Perl); a block that names no language is left plain. Rejected.
- **A diagram drawn into an isolated frame (sandboxed iframe)** to keep the no-markup rule whole. Cleaner on paper,
  but a frame cannot size itself to the diagram, inherits no theme, and costs a document per block. Rejected for now;
  the strict level plus "the renderer names the block" is the line, and this ADR is where that line is written.
- **Single-dollar math off** (`$$…$$` only) to make prices safe. claude writes `$x$`; the digit rule makes prices
  safe without taking that away. Rejected.
- **Escape `$` in the server's helper** so no bot sentence can start a formula. It would turn every stored price
  into `\$` for search and previews; the digit rule covers the realistic case. Not done.
- **A full highlight.js language set.** Several times the size for languages the chat does not meet. The common
  set; a missing language is a one-line addition later.

## 4. Consequences

- The islands' shared chunk grows by the highlighter and KaTeX (with its fonts, loaded by the stylesheet on first
  use); the diagram library is paid only by a screen that shows a diagram.
- The no-markup stance has one exception, named here and in I36; a second one is a new decision, not a precedent.
- A theme switch does not recolour a diagram already drawn until its message renders again.
- The highlighter's palette is this repository's, not a vendored theme; a new console theme that is dark has to be
  added to the dark set's selector in `Markdown.css`.
