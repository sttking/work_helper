# p6wd3k. A question's page may stand in for its words while it is drawn — Decision Record

> Date: 2026-12-28
> Decision: A question that names a page may also give a shorter text, in `_meta["com.daquv.quring/message-with-view"]`. While the page is drawn the card shows that text in place of the message; otherwise it shows the message, whole.
> Rejected: the server shortening its message — it does not learn whether the page was drawn, and a page that failed would leave the person nothing to answer by; hiding the message whenever there is a page — a page may show only a part, as two screens to compare do; leaving both — the same words twice push the buttons off a phone's screen.
> 영향 도메인: `quvi_app.md`

## 1. Context

ADR m4cr7v lets a server's question bring a page, and asks that the message be enough to answer by, for a client that draws none. A server that draws its whole message as a page is then shown twice on one card.

## 2. Decision

- The text is the server's own, beside the page's address, and a client that does not know it ignores it.
- It goes to the screen with the page's place, and only while the card waits. The message stays the card's record.
- quring's own line that names the server stands over either text.
- A page that cannot be read, does not come up or whose script fails brings the message back at once.

## 3. Why

Whether the page stands is known only where it is drawn, so the choice between the two texts is made there. A server can mislead by a page no more than by a message (ADR m4cr7v), and the buttons stay quring's.

## 4. Consequences

- **`quvi_app.md`** — QAP-I7: which of the two texts a card shows.
