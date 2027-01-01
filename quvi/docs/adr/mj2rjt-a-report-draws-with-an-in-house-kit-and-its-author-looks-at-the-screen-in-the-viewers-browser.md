# mj2rjt. A report draws with an in-house kit, and its author looks at the screen in the viewer's browser — Decision Record

> Date: 2026-12-10
> Decision: Reports draw common charts with an in-house kit (`quvi.chart`, `quvi.format`) that the parent page inlines like
>   Chart.js, with no outside dependency; anything else is drawn directly with SVG, canvas or WebGL, and no outside library
>   is added until a request needs one. The Orchestrator looks at a draft in the same turn with a new tool, `LookAtCanvas`:
>   the viewer's browser measures what a person can see on the screen, what overflows, overlaps or keeps moving, and
>   captures canvas and WebGL only, and the answer comes back over the turn's own connection. A viewer whose Masking is
>   weaker than the agent's sends positions only.
> Rejected: vendoring three.js and D3 for every deployment — each library is a CVE question in every customer's
>   scanner, while almost all charts a report draws are small enough to write and keep ourselves; a server-side headless
>   browser (the retired report-render sidecar, ADR wq3rnd) — heavy, outside the air-gap bundle, and it summarised in
>   words only; a screenshot of the whole page — the browser has no API that turns HTML and SVG into an image, and a
>   rasteriser would be one more library; carrying the look on the next question, as runtime errors are — the author
>   could not draw, look and fix within one turn.
> 영향 도메인: report · chat_workspace · display_masking · ui_glossary

## 1. Context

Issue #9629 asked to widen what a report can draw by inlining more libraries (three.js, D3) and to let the author see
the screen it drew. README (#9859) frames the report as the place where apps that would otherwise hold their own DB
account are built inside quvi's boundary, so what a report can draw is the width of that boundary.

The author never saw its screen: syntax errors came from `Bash`, runtime errors rode the next question, and the only
code that measured the screen inside the iframe served the PPT export. The report-render sidecar that once summarised a
rendered page had been removed with the built-in report agent (ADR 83buhx).

## 2. Decision

1. **An in-house kit, inlined like Chart.js.** `quvi.chart` (bar, line, area, donut, KPI, table) and `quvi.format`
   (numbers with thousand separators and 만·억 units) take rows and write SVG. The kit shows empty and truncated data as
   such and never totals truncated rows. Each chart carries its values on the SVG so the PPT export makes an editable
   chart of it. Chart.js stays for reports that use it.
2. **No new outside library now.** Charts outside the kit are drawn with SVG, canvas or WebGL directly. A library that
   cannot reasonably be written in house (advanced 3D, base-map tiles, BIM or DWG) comes in only on a request, with no
   runtime dependency, a pinned version and hash, a manifest and SBOM entry, and only inside the sandboxed iframe.
3. **`LookAtCanvas`: a look within the turn.** The tool sends a look request on the turn's stream; the screen waits for
   the draft to settle, optionally clicks, scrolls or types, and the iframe measures what a person can see: visible
   elements, overflow, overlapping and clipped text, empty charts, low contrast, runtime errors, and elements that keep
   changing with no input. Only canvas and WebGL are captured as images. The answer returns over the same connection
   the turn runs on. Without a screen (an HTTP question, a Conversation Trigger) the tool says there is none.
4. **Masking decides what leaves the screen.** The agent reads endpoint rows masked for an agent; a viewer who is an
   operator may see less masking on the screen, so a look from such a viewer carries positions and problems only, no text
   and no image.

## 3. Why

A vendored library is cheap to add and expensive to keep: customers' scanners flag its versions whatever the sandbox
contains, and every deployment carries the answer. The charts reports draw most are small, fixed mathematics, and a kit
the product owns can also do what a general library does not — show truncation, refuse totals over truncated rows, and
hand the PPT export its values.

The author's quality comes from drawing, looking and fixing. The viewer's browser already renders the draft, so
measuring there needs no server browser and no new library; reporting what a person can see, rather than the DOM, keeps
the author's attention on what a person would stumble on.

## 4. Consequences

- **`report.md`** — the kit, the look message between parent and iframe, the PPT export of kit charts.
- **`chat_workspace.md`** — `LookAtCanvas` beside `LoadFromCanvas`.
- **`display_masking.md`** — what a look may carry.
- **`ui_glossary.md`** — new terms.

## Appendix

### Changelog
- **2026-12-10** — Written.
