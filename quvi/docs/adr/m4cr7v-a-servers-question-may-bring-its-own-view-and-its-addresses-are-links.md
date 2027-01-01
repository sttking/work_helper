# m4cr7v. A server's question may bring its own view, and the addresses on a card are links — Decision Record

> Date: 2026-12-27
> Decision: A form elicitation may name a view of the server's own in `_meta.ui.resourceUri`, the place MCP Apps uses on a tool. quring draws that page on the confirmation card, above the server's choices, in the frame a Tool Screen is drawn in. An address in any card's words is a link, and `[label](https://…)` is drawn as its label with the host beside it.
> Rejected: a field of quring's own for pictures — it fits only pictures, and every other thing to compare would need another; opening the page in the Canvas — the answer is then in another place than what it is about, and on a phone the two are not seen together; URL-mode elicitation — it sends the person away to answer, which is what was to be avoided.
> 영향 도메인: `quvi_app.md` · `tool_screen.md`

## 1. Context

A server asked a person which of two screens is better. The card held only words, among them an address that was not a link, so the person had to copy it, compare the screens elsewhere and come back to press. Products that ask for such a judgement (visual review tools, a pull request's image comparison) put both pictures where the answer is given.

MCP has two pieces and does not join them. Form elicitation carries a message and a flat schema, and says nothing of pictures. MCP Apps gives a tool a page of its own, `ui://`, drawn by the host in a sandboxed frame, for the tool's result. quring already draws both: a server's form on the confirmation card, and a page in a frame with no network, on a card too when a Tool Screen is being attached.

## 2. Decision

- The question names the page the way a tool does: `_meta: { ui: { resourceUri: "ui://…" } }` on the elicitation's `params`. A client that does not know it ignores it, as MCP asks of unknown `_meta`, so the message must be enough to answer by.
- The page is read from the server that asked, as the person, when the question comes, and held as the preview of a Tool Screen is: for that person only, until the card stops waiting.
- The page shows; it does not answer. The choices stay quring's buttons, outside the frame.
- The card can be widened to the whole window with the choices still on it, for any card with a page.
- Links: the specification says a client SHOULD NOT make an address in a form elicitation clickable, because the person may not know the server. In quring only an admin registers a server, and the card's first line names it from the registration. The host is always shown beside a label, so a label cannot pass for another place. An address is never opened or read ahead by quring.

## 3. Why

The page is the server's, so what is compared can be two screens, two texts or a chart, and quring learns nothing new for each. The frame, its policy and the way it is handed to the browser are those already reviewed for Tool Screens. Keeping the buttons outside the frame keeps the approval in words quring drew from the schema: a page can mislead by what it shows, as a message can, but cannot press.

## 4. Consequences

- **`quvi_app.md`** — QAP-I7: a page the question names stands on the conversation's card; links on cards.
- **`tool_screen.md`** — TSC-I3 and TSC-I4 hold for such a page as they do for a previewed one.
