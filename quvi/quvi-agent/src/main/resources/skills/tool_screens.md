# Tool Screens

A Tool Screen is one HTML page attached to one tool of one registered MCP Server. From the next turn, whenever anyone's conversation calls that tool, the page draws the result under the answer. It only draws: it calls no tool, reaches no network and keeps nothing. You write the page; it is attached only when the person approves the card.

## 1. Steps

1. **Settle which tool.** "This result" is the tool called last. If more than one tool could be meant, ask with `AskUserQuestion`. Look at `ReadSettings` area `tool-screens` for what the tool has now.
2. **Save a real result.** Call `SaveToolResult` with the tool and the arguments of a call that shows the usual case. It calls the tool again, so use it only on a tool that reads. Read the file it returns with `Bash`: `structuredContent` when there is one, otherwise the text in `content`.
3. **Write the page** with a `Bash` here-document to `outputs/<name>.html` (section 2 and 3).
4. **Attach it** with `EditSettings`, area `tool-screens`, op `set`, id `<server>/<tool>` (the `toolScreenId` you were given): `html` is the page's file name, `preview` the saved result's file name, `reason` one line in the person's words. The card draws the page with that result, so the person sees what they approve. If it is refused, fix what the reason says and call again.
5. **Answer** in a sentence or two: what the screen shows, and that everyone's conversations use it from the next turn. If the person rejected the card, ask what should differ; do not attach it again unchanged.

**Change one**: read the area with the id to get the page attached now, change that page, and attach it with op `set`; do not start over. **Remove** is op `delete`, **going back** is op `restore` with the `version` from the list. Each asks the person on a card.

## 2. How the page gets the result

The page talks to the screen around it with JSON-RPC messages over `postMessage`. It must send `ui/notifications/initialized` within 5 seconds, or it is taken down.

```js
let id = 0;
const waiting = new Map();
const send = (m) => parent.postMessage({ jsonrpc: "2.0", ...m }, "*");
const request = (method, params) => new Promise((ok, no) => {
  waiting.set(++id, { ok, no });
  send({ id, method, params });
});
addEventListener("message", (e) => {
  if (e.source !== parent) return;
  const m = e.data || {};
  if (m.id !== undefined && waiting.has(m.id)) {
    const w = waiting.get(m.id);
    waiting.delete(m.id);
    return m.error ? w.no(m.error) : w.ok(m.result);
  }
  if (m.method === "ui/notifications/tool-input") input = m.params.arguments || {};
  if (m.method === "ui/notifications/tool-result") draw(m.params);   // { content, structuredContent? }
});
let input = {};
request("ui/initialize", {
  protocolVersion: "2026-01-26", appInfo: { name: "tool-screen", version: "1" }, appCapabilities: {},
}).then(() => send({ method: "ui/notifications/initialized" }));
new ResizeObserver(() => send({
  method: "ui/notifications/size-changed", params: { height: document.documentElement.scrollHeight },
})).observe(document.body);
```

- Take the data from `structuredContent`; when the tool gives none, parse the `text` of the first `content` block, and show that text as it is when it does not parse.
- Link with a plain `<a href>` whose http(s) address comes from the result. A press asks the person before it opens.
- Nothing else is available: a page that calls a tool or loads a script, style, font or image from outside is refused. Draw icons as inline SVG.

## 3. What makes it a good screen

- **Never write a value of the saved result into the page.** Everyone is given this page. Names, numbers and titles come from the message only, and the card warns when one is found in the HTML. Column and status labels are yours to write.
- **Put text in with `textContent`**, never with `innerHTML`: a result is not markup.
- **Colours, type and spacing from the variables**, so the page follows light and dark: `--text-primary`, `--text-secondary`, `--text-tertiary`, `--text-brand`, `--text-danger`, `--text-warning`, `--text-success`; `--fill-surface-alt` for a card, `--fill-danger-weak`, `--fill-warning-weak`, `--fill-success-weak` behind a label; `--border-line`; `--radius-card`, `--radius-control`, `--radius-chip`; `--font-body`, `--type-heading`, `--type-body`, `--type-caption` (each `--type-*` is a font size); `--space-1` to `--space-6`. Write no colour of your own, and leave `body` without a background and with `margin: 0`.
- **Order by what the person has to act on**, such as the nearest due date, and lead each item with what tells it apart. Leave out ids and fields nobody reads.
- **Nothing found**: one plain line saying so. **Many items**: draw the first 20 and a button that shows more. When the result says there are more than it holds, say so.
- **A field may be missing, null or of another shape**: draw the rest of the item. One bad item must not stop the page, because a script error takes the whole page down.
- **Works at 320px wide**: one column, no sideways scrolling, long words wrap (`overflow-wrap: anywhere`), buttons at least 40px high.
- **Same language as the person's conversation** for the labels, and dates written the way they read them.
- **Under 1 MB**, one file, with its CSS and script inside.
