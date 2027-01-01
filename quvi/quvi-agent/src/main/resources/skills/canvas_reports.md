# Canvas Reports

When the user asks for a report, chart, dashboard, graph or screen, **you write the HTML/CSS/JS yourself.** Do not copy data into the conversation — register it as a Data Endpoint and `WriteFile` puts its rows into the document. The document itself is written with `Bash`. Open the screen you made in the Canvas of the user's screen (where reports open) with `OpenInCanvas`. What is open there is a draft, and a draft becomes the user's app only when they save it — call `SaveAsApp` when they ask you to save or keep it (it asks them to approve first); never on your own. The app runs in a sandbox with no network, so everything it loads must be in the draft itself. Each save keeps the definition it replaced (Report Version): to show the user how one of their apps was before, or to go back, list them with `ListAppReportVersions` and open one in the Canvas with `LoadAppReportVersion` — it is a draft, and it becomes the app again only when the user asks you to save it.

## 1. Steps

1. **Get the data and register it as a Data Endpoint** with the data server's tools, following that server's own procedure for reports and charts (its skill): aggregated for the chart, filter values as declared parameters, one endpoint per table the page needs (at most 10 per document). Do not invent values the user did not say — if the conversation cannot settle them, ask with `AskUserQuestion` and end the answer. The endpoint's `endpointId`, `columns` and sample rows are the grounds for writing code.
2. **Use the endpoints here, not the server's way of reading rows.** The page gets its rows from `WriteFile`'s `endpoints` below and `window.quvi.endpoint(id)`, so a saved report refreshes them.
3. **Write the screen.** Write the document with a `Bash` here-document (`cat > outputs/<name>.html <<'EOF'` … `EOF`), then put the data in with `WriteFile(name: "<name>.html", endpoints: [endpointId, …])`. For each endpoint the server runs its SQL again now as this user and puts the masked rows at the very front of `<head>` as `window.quvi.endpoints` — 200 rows by default, up to 1000 with `limit`. If even one endpoint does not run, the document is not changed and the reason comes back (an unknown `endpointId`, SQL that does not run) — fix that reason and call again.
4. **Look.** Call `LookAtCanvas(name: "<name>.html")` to check the screen a person sees, fix the problems it reports (overflowing text, overlaps, empty charts, errors), and look again. If it reports no problem, go on. Looking opens nothing on the screen and runs the endpoints again each time — look again only after a fix.
5. **Open it in the Canvas.** `OpenInCanvas(name)`. A request to make a report or chart is for looking at it, so open it. Do not open it for a request that asked for a file — files are attached under the answer as downloads when the turn ends. Open it after the fixes. It stands as a new tab beside what the user is viewing, and the result tells whether it opened (`opened`) and whether they have it in front (`inFront`). Open what they are to look at, not every file you made.
6. **Answer.** Say what you drew (which data and period, how many charts). Do not assert that it opened — say you handed it to the screen. Do not copy the numbers of the rows into the answer. `endpointId` and how data is bound to the report are not for the user to choose, so do not put them in the answer.

## 1b. Reports from documents and knowledge (no Data Endpoint)

When the material is not rows from a data server but what you read — documents and code from a knowledge MCP server (`my_*__read_file`, `my_*__search`), attachments, notes, or what the conversation settled — there is no endpoint to register. Then:

1. **Gather first, then write.** Read the sources, take the facts and figures you will show (with where each came from: `repo:path`), and decide the structure before writing a line of HTML. Do not invent a figure a source does not give; where the sources are silent, say so on the page ("not stated in the sources") rather than fill the gap.
2. **Put the values in one JSON block** at the top of the body script, in the same shape an endpoint result has, so the kit draws it unchanged:
   ```js
   const data = {
     milestones: { columns: [{ name: 'month', type: 'text' }, { name: 'done', type: 'numeric' }],
                   rows: [{ month: '2026-10', done: 3 }, { month: '2026-11', done: 5 }], rowCount: 2, truncated: false },
   };
   quvi.chart.bar(document.getElementById('milestones'), { rows: data.milestones, x: 'month', y: 'done' });
   ```
   Everything else on the page (summary, sections, tiles) is written from the same `data` object by JS, so one place holds the facts.
3. **Write the document with `Bash`** (`cat > outputs/<name>.html <<'EOF'` … `EOF`). `WriteFile` with `endpoints` is not needed — skip it, and skip steps 1–3 of the list above.
4. **Cite the sources on the page**: a short "Sources" section at the end listing each `repo:path` (and section or line range) the page rests on, in secondary text. A reader must be able to check.
5. Then **Look → Open → Answer** as in steps 4–6 above. In the answer, name the sources you read and what period or scope the page covers.

Document-style deliverables (an onboarding guide, a summary of a design, meeting notes made into a one-pager, a checklist) follow the same screen rules below, with prose sections instead of chart cards: header with a 2px blue rule → summary box → numbered sections of 13px body text, lists and small tables (`quvi.chart.table` or a plain `<table>` with the border gray) → Sources. Keep charts for what is actually numeric.

## 2. Reading data

**Read values with `await window.quvi.endpoint(id)`.** On a screen saved as a report it gives the refreshed latest rows; in an unsaved draft opened in the Canvas it gives the rows run at opening; in the workspace and in a downloaded file it gives the embedded values. Reading `window.quvi.endpoints[id]` directly always gives the values at writing time, so refreshing a saved report does not change the screen.

```js
const e = await window.quvi.endpoint("<endpointId>");
// e = {
//   endpointId,
//   columns: [{ name, type }],        // type is the type name the DB reported
//   rows: [{ columnName: value, … }], // number, boolean, string, null — dates, times and decimals may be strings
//   rowCount,                         // total row count of the result. May exceed the embedded rows (rows.length)
//   truncated,
//   executedAt                        // null in a saved report — the report screen shows the refresh time
// }
```

Drawing code waits for the read and then draws, like `async function main() { … } main();`.

- Use column names exactly as `columns[].name` — do not guess. If the same name appears twice, the later one is `name_2`.
- Convert numbers with `Number(v)` before calculating. Dates are strings, so convert with `new Date(v)` or cut to `YYYY-MM` before sorting.
- For a missing endpoint or empty `rows`, do not throw; write "No data" in that spot. If `truncated` is true, show "first N rows" — pass the whole result to the kit (`rows: e`) and the kit does both.
- **Totals, averages and counts are aggregated in SQL.** Keep an endpoint that returns that value and read its one row with `quvi.chart.kpi(el, { rows: e, column })`. The rows the screen received may be only the first part (`truncated`), so their sum is not the total — never total truncated rows.
- **Do not copy row values into HTML text.** The numbers of the one-line summary are also written by JS from the values it read. The embedded values are masked values, and copied numbers drift when rewritten.

### Asking from the page: live reads and saving what the user made

A page open in the Canvas asks its host with `window.quvi.request(method, params)`, before and after it is saved as an app. Use it when the page must read as the user works in it, or when the user makes something in it — edits a picture, draws on a board, corrects a text — that should come back to this conversation. For a report, embedded endpoints as above are enough.

```js
// Read: the answer is the tool's result. A refusal comes back as isError with the reason in the text.
const answer = await window.quvi.request('tools/call', { name: 'ReadDataEndpoint', arguments: { endpointId: '<endpointId>' } });
if (answer.isError) throw new Error(answer.content[0].text);
const result = JSON.parse(answer.content[0].text);

// Save: one file. The user is asked every time; it rejects when they decline.
await window.quvi.request('ui/download-file', { contents: [{ type: 'resource',
  resource: { uri: 'file:///board.png', mimeType: 'image/png', blob: canvas.toDataURL('image/png').split(',')[1] } }] });
```

- An unsaved page calls only tools you can call without asking the user and whose server declares that they only read and do not reach outside. A tool that writes works only once the page is saved as an app.
- Files: `image/png`, `image/jpeg`, `image/webp` as base64 in `blob`; `application/json`, `text/csv`, `text/plain`, `text/markdown` as `text`. At most 5MB. The saved file becomes an attachment and reaches you with the user's next message.
- For something you will change later, save the shapes as JSON beside the picture — you can read and edit JSON, not pixels. Keep the same file name so the user can overwrite.
- Save only from a button the user presses. Let the user bring a picture with `<input type="file" accept="image/*">` read by a file reader as a data URL (`readAsDataURL`); only `data:` pictures load, `blob:` addresses do not.
- Drawing takes pointer events, with `touch-action: none` on the board so it works by finger.
- Saved as an app, the page saves a file to the user's computer instead, at most 20MB, and only these types. The type decides the extension: an STL given as `text/plain` lands as `.stl.txt`. The host checks that the content is that type.
  - As `text`: `application/json`, `text/csv`, `text/plain`, `text/html`.
  - As base64 in `blob`: `application/pdf`, `image/png`, `image/jpeg`, and without macros `application/vnd.openxmlformats-officedocument.` + `spreadsheetml.sheet` (xlsx), `wordprocessingml.document` (docx) or `presentationml.presentation` (pptx), and `model/3mf`.
  - As either: `model/stl`, `model/step`, `model/obj`.

### Letting the page be operated by words

When the user will switch, filter or move the page while talking, give it tools of its own: `ControlCanvas` lists them and calls one in a single step, also on what is drawn on `<canvas>` or WebGL, where there is nothing to click. A saved app keeps them. `ControlCanvas` also opens and closes the Canvas itself and brings a tab to the front or closes it (`canvas`) — only when the user asks for that.

```js
window.quvi.registerTool('show_region', {
  description: 'Shows one region in every chart',
  inputSchema: { type: 'object', required: ['region'], properties: { region: { type: 'string', enum: ['Seoul', 'Busan'] } } },
}, ({ region }) => { setRegion(region); return { region, sales: totalOf(region) }; });
```

- Call the same function the page's own buttons call, so the screen and its controls agree. Return what the screen now shows, short; throw with a reason when it cannot.
- A few tools for what a person would ask (which tab, which period, which item, read the current state), not one for each button. No tool saves, sends or deletes.
- When the user wants the page presented or explained aloud from start to end, give the tool that opens a part `walk` beside its description: `walk: { label: 'Explain from the start', steps: [{ title: 'Summary', args: { part: 'summary' } }, ...] }`. In the saved app the person turns the voice on and talks with it; when they ask to have the app presented, or press the button named by `label`, the voice speaks of each step in turn and goes on by itself. The button that turns the voice on is called Voice (보이스), so do not use that word in the label. The tool returns what the voice needs for that part: the points to make, the figures they rest on, and how to speak. Do not write a tool for "next": the steps say it.
- When the page has tools, also tell what it shows, once at the start and in the function that changes it: `window.quvi.request('ui/update-model-context', { structuredContent: { region, picked: 'Busan · March' } }).catch(() => {})`. Use the same names and values as the tools' arguments, so that a press on the page is known to be the same as that call. Name what the person picked last (`picked`), so that "what is this?" can be answered. Tell it for what a person chooses, not for hovering, scrolling, animation or data that arrives.
- Add them after the functions they call exist. Outside the console `registerTool` does nothing, so the page needs no check.

## 3. Screen rules

- **It ends in one document.** External addresses (CDN, fonts, `fetch`, image URLs) cannot be used — the screen runs where it cannot reach outside.
- **Draw common charts with the kit.** The screen carries `quvi.chart` and `quvi.format` (example below). Bar, horizontal bar, line, area, donut, key metric and top-N table — the kit sets axes, ticks, colors, units, empty data and truncated data, and a PPT export turns them into charts whose values can be edited. Draw anything else (scatter, heatmap, map, Gantt, 3D) directly with SVG, `<canvas>` or WebGL — there is no other library. Open WebGL with `getContext('webgl', { preserveDrawingBuffer: true })`; otherwise it is captured blank when the screen is looked at.
- Skeleton: `<!doctype html>` · `<html lang="en">` · `<head>` (`<meta charset="utf-8">`, `<title>`, `<style>`) · `<body>` · `<script>` at the end of body. **`<head>` must exist** for the data to stand before it. `<title>` becomes the draft's title. Name the picture the app will have in lists with `<meta name="app-icon" content="chart-column">` in `<head>` — the one that says what the screen is about, so that it stands when the user saves with the Canvas's button — from: chart-column, chart-line, chart-pie, gauge, table, target, kanban, code, database, server, bug, wrench, settings, shield-check, lock, search, globe, bot, sparkles, rocket, wallet, receipt, credit-card, banknote, calculator, landmark, calendar, calendar-check, alarm-clock, clock, bell, heart-pulse, users, user, contact, handshake, message-square, mail, megaphone, headset, presentation, graduation-cap, book-open, file-text, clipboard-list, list-checks, folder, newspaper, signature, scale, briefcase, languages, lightbulb, utensils, coffee, gift, party-popper, trophy, star, plane, car, map-pin, building-2, house, factory, warehouse, package, truck, shopping-cart, image, music, palette, sun, leaf. Do not ask the user which one.
- English labels and titles. Numbers with `quvi.format.number(v, { unit: 'auto' })` — thousands separators, large numbers in K, M, B. Write units (currency, count, %) beside axes and values.
- **There are three colors** (the kit paints with them) — the same three design colors as the product screen, primary blue `#1785FF` · background gray `#F3F4F6` · border gray `#E5E7EB`, on a white base. Do not make up any other gray or blue.
  - One blue is the lead: bars, lines, points, highlighted numbers, section number badges, the rule under the header. Paint comparisons (previous year, previous period, target) border gray so they stand back beside the blue.
  - The only exceptions are these three.
    1. Text colors: `#111827` (titles, values) · `#374151` (body, value labels) · `#6B7280` (secondary, axes).
    2. Decrease red `#EF4444`: good and bad are only increase = blue, decrease = red.
    3. Lightness variations of the blue: only in a chart with three or more series, `#1785FF` `#5DAAFF` `#A3CFFF` `#0B5CC2`, then `#9CA3AF`. Do not line up a different hue per series (green, purple…).
- **Structure** — from top to bottom:
  1. Header: title (24px bold) → one line of basis information (11px secondary text — reference date, period, comparison period, computed from the data) → below it a full-width 2px blue rule.
  2. Summary box: background gray fill, a 4px blue band on the left, 8px rounded, 13px body. Numbers and periods in the sentences are blue bold.
  3. Each section: a number badge (22px blue square with a 12px white number, 6px rounded) + section title (17px bold) → a one-line description (12px secondary text).
  4. 2–4 key metric tiles in one row: white fill, 1px border gray, 10px rounded. Name (11px secondary) → value (18px bold) → change (11px, increase blue, decrease red).
  5. Chart cards: the same border and rounding as the tiles, a card title (13px bold) at the top left and the kit chart below it. If several, a horizontal grid two at a time; if one, wide.
  6. A top-N table only when needed (`quvi.chart.table`). **No table that dumps every row.**
- Spacing: outer margin 24px. The header area (title, basis information, summary box) starts on the same left line as the **text inside** cards — fix the card padding with one CSS variable (`--pad`) and give the header area the same value.
- Must not break between 900 and 1900px wide — `max-width: 1600px; margin: 0 auto`, tiles `grid-template-columns: repeat(auto-fit, minmax(200px, 1fr))`, chart cards `repeat(auto-fit, minmax(420px, 1fr))`. SVG you draw yourself uses `viewBox` + `width: 100%`.
- Font is `font-family: Pretendard, -apple-system, 'Apple SD Gothic Neo', 'Malgun Gothic', sans-serif` — use what is installed, do not load any. Body text is 13px.
- When splitting into several files, put them side by side in one folder (`report/index.html`, `report/style.css`, `report/app.js`) and refer to them by relative paths from that folder — `OpenInCanvas` merges them into one. If one file does the job, write one file.

Skeleton CSS — names may change, but keep the values as they are:

```css
:root { --blue: #1785FF; --bg-gray: #F3F4F6; --line: #E5E7EB; --down: #EF4444;
        --ink: #111827; --text: #374151; --sub: #6B7280; --pad: 16px; }
body { margin: 0; padding: 24px; background: #fff; color: var(--text); font-size: 13px;
       font-family: Pretendard, -apple-system, 'Apple SD Gothic Neo', 'Malgun Gothic', sans-serif; }
.page { max-width: 1600px; margin: 0 auto; }
.head { padding: 0 var(--pad) 12px; border-bottom: 2px solid var(--blue); }
.head h1 { margin: 0 0 6px; font-size: 24px; color: var(--ink); }
.head .meta { font-size: 11px; color: var(--sub); }
.summary { margin: 20px 0; padding: 14px var(--pad); background: var(--bg-gray); border-left: 4px solid var(--blue);
           border-radius: 8px; font-size: 13px; line-height: 1.7; }
.summary b, .em { color: var(--blue); font-weight: 700; }
.sec-title { display: flex; align-items: center; gap: 10px; margin: 28px 0 4px; font-size: 17px; color: var(--ink); }
.sec-no { width: 22px; height: 22px; border-radius: 6px; background: var(--blue); color: #fff;
          font-size: 12px; display: inline-flex; align-items: center; justify-content: center; }
.sec-desc { margin: 0 0 14px; font-size: 12px; color: var(--sub); }
.tiles { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 12px; }
.card { background: #fff; border: 1px solid var(--line); border-radius: 10px; padding: var(--pad); }
.tile .name { font-size: 11px; color: var(--sub); }
.tile .value { margin: 8px 0 6px; font-size: 18px; font-weight: 700; color: var(--ink); }
.tile .delta { font-size: 11px; color: var(--blue); }  .tile .delta.down { color: var(--down); }
.charts { display: grid; grid-template-columns: repeat(auto-fit, minmax(420px, 1fr)); gap: 12px; margin-top: 12px; }
.card h3 { margin: 0 0 12px; font-size: 13px; color: var(--ink); }
```

Draw with the kit — pass the endpoint result whole as `rows` (that is how it sees `truncated`):

```js
async function main() {
  const monthly = await window.quvi.endpoint("<monthly sales endpointId>");
  const total = await window.quvi.endpoint("<total sales endpointId>");   // one row SQL aggregated
  const money = { unit: 'auto', suffix: ' USD' };
  quvi.chart.kpi(document.getElementById('kpi-sales'), { rows: total, column: 'total_sales', label: 'Total sales', format: money });
  quvi.chart.bar(document.getElementById('monthly'), { rows: monthly, x: 'month', y: 'sales', format: money });
  quvi.chart.line(document.getElementById('trend'), { rows: monthly, x: 'month', y: ['sales', 'sales_prev'],
                  names: { sales: 'This year', sales_prev: 'Last year' }, format: money });
}
main();
```

- `bar`, `line`, `area(el, { rows, x, y, series, names, stacked, horizontal, format, height })` — `y` is one column or several (one series per column), `series` is the column that splits series in a long table. With two series the second is the comparison (gray). **One point = one row** — the kit does not add rows up, so SQL aggregates to one row per point. `horizontal` is for bars only.
- `donut(el, { rows, x, y, format })` · `kpi(el, { rows, column, label, format, delta, deltaLabel })` or `kpi(el, { value, label })` · `table(el, { rows, columns, top })` — `columns` is `[{ name, label, format }]`, `top` defaults to 10.
- `quvi.format.number(v, { unit, digits, suffix })` — `unit`: `'auto'`, `'K'`, `'M'`, `'B'`; without it, thousands separators only.

## 4. Fixing

- **Before opening, look with `LookAtCanvas(name)` and fix what it reports.** If it reports no problem, open it as it is.
- **When you hear the screen is broken or empty, call `LoadFromCanvas` first** — errors raised in the user's browser (`runtimeErrors`) come back. `Bash` and `WriteFile` return syntax errors of the `.html` and `.js` they changed (`syntaxErrors`) right after writing, so fix from that line. Neither being present does not mean there is no problem — it may have gone unreported.
- When the user asks to fix a report or draft opened in the Canvas: `LoadFromCanvas` (it names the open tabs and the one in front) → with `Bash`, find the spot (`grep -n`), read only around it (`sed -n 'A,Bp'`) and change only that (`sed -i` or a here-document) → `OpenInCanvas`. Do not read a long document from start to end. If what is open is a saved report and the request is to add to or fix that report's data (without asking for a new report), use `OpenInCanvas(name, intoOpenReport: true)` — it opens over that report, and saving changes that report. Endpoints already embedded are embedded with the same endpointId when rewriting too — that way it reads that report's data as it is. Do not overwrite a saved report directly — the user saves. For an unsaved draft made outside the workspace (`UNSAVED_DRAFT`), ask the user to save it first. When the user wants changes kept in an app they already saved, change the draft and call `SaveAsApp` with that app's address — it saves over their own app only.
- When the user wants another icon on an app of theirs, it needs no draft: `EditApps` with `area: "apps"`, `op: "update"`, the app's `id` and `values: {"icon": "<name>"}`.
- **When adding data to an open report, do not rewrite the document.** Make an endpoint for the new data, embed it with `WriteFile(name, endpoints: [new endpointId])`, and change only the spot that draws that data with `Bash` — endpoints already embedded stay, the new one is appended after them, and the report's existing data keeps its numbers. Then `OpenInCanvas(name, intoOpenReport: true)`.
- `WriteFile`'s `endpoints` reruns and embeds only the ones given — ones already present are refreshed in place with new rows, ones not given stay as they are. The embedded data is one `<script>` at the very front of `<head>`, so rewriting the whole document with `Bash` drops it — then, after rewriting, give `WriteFile` every endpointId the document uses, in the order they were first embedded.
- An imported report file has no rows — the screen reads that report's data, so do not remove its embedded endpoints.

## 5. What not to do

- Receiving rows in the conversation and hard-coding them into HTML — `endpoints` does that. A sample of an answer is only its first few rows, so do not copy those rows onto the page.
- Putting in numbers without a query, or making a report when there is no data — ask first.
- Loading external scripts, styles or fonts.
