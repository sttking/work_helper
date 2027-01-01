# p1xcde. Sent Notifications gather on one QuFeed Issue per recipient and Trigger, found by value through ReadIssues — Decision Record

> Date: 2026-11-20
> Decision: Every delivery of an agent's Notification is one comment, by the caller, on the open QuFeed Issue of its
>   recipient and the Conversation Trigger that sent it, keeping what was sent (rows structured and in full) apart from
>   the comment's text. The Issue opens with the first delivery and closes when an operator closes it or when its
>   recipient or Trigger goes away; a closed Issue takes no more deliveries — the next one opens a new Issue. Responses
>   are comments on the Issue holding their delivery and reopen it. An Issue holding only deliveries is open but not on
>   a list that picks no kind; QuFeed's "opened" notice fires on each delivery's first response. `ReadIssues` finds sent
>   content by value per delivery, and the same seed tool serves the Orchestrator, whose handler allows QuFeed Issues
>   and the two sent views only, and gives it responses and comments as counts, not words.
> Rejected: one Issue per delivery, opened closed as Completed — closed borrowed to keep the open list clear, so every
>   place that counts or reads closed Issues mixes in deliveries nobody finished, Issue numbers go to deliveries (sends
>   × recipients), and one Notification's history scatters over many Issues; closing the recipient's Issue when the
>   month turns — the month is not an end of anything, so it is the same borrowed close, and what it bounds (an Issue's
>   size) the date and page window of the reads bounds already; closing the Issue after a quiet spell since its last
  delivery — quiet is not an end either, and no one length fits every Trigger; a separate store of sent Notifications owned by their
>   sender — two records for one Notification, a second reader rule and a new store with its own teardown; keeping
>   nothing and reading past Traces — one turn at a time, and gone with workflow retention; a data-surface `ReadIssues`
>   for the Orchestrator — a second definition of the same tool, written in code beside the seed one; giving the
>   Orchestrator responses' words escaped and only in a Trigger turn whose recipients are fixed — a second copy of the
>   records' guards, without their due date.
> 영향 도메인: `issue`, `notification`

## 1. Context

An agent that writes a recurring Notification starts a fresh conversation every run and does not know what it sent
before. It needs that, found by value, to analyse the new rows alongside the old (how long has this item been on the
list?) or to drop what it already said. Operators reviewing an alarm through QuviBot had the same need and read Traces
turn by turn; that was slow and ends with workflow retention.

A QuFeed Issue already existed for one Notification delivery (recipient, table, time sent): the first response through
the mail's response link opened it and every response was a comment. Recent notifications (`notification.md` I8)
keep no content on purpose.

A first version opened one QuFeed Issue per delivery at sending, closed as Completed so a daily Notification would not
fill the open list. Review found three costs: an Issue that was never open became "done", so the closed list, counts
and search carry deliveries; Issue numbers went to deliveries, leaving gaps between the ones people open (a deployment
that shows Issue numbers as VOC numbers shows the gaps to its users); and one Notification's history was spread over
an Issue per run, which needed a separate view to gather by value.

## 2. Decision

- **One Issue per recipient and sending Trigger.** A delivery is a comment by the caller on that pair's open QuFeed
  Issue, keeping subject, message, the table's columns (shown and SQL names), every row sent, the row count,
  recipient, time sent, workflow and caller apart from the comment's text. A delivery not sent from a Trigger's turn
  goes to the recipient's Issue without a Trigger. With no open Issue for the pair, the delivery opens one, by the
  caller, without a card, an assignee or a due date.
- **Closed is a real state.** An operator closes the Issue when they are done following it; its recipient's deletion
  or rename, or its Trigger's deletion, closes it too. A closed Issue takes no more deliveries — the next one opens a
  new Issue.
- **Responses.** A response is a comment on the Issue holding its delivery, by the respondent, and reopens it if
  closed. A delivery no Issue holds (nothing was kept when it was sent) goes to its pair's open Issue, or opens one,
  and its comment carries the delivery's table and SQL. A QuFeed Issue opened per delivery before this decision keeps
  taking that delivery's responses.
- **The open list.** An Issue holding deliveries and no response is not on a list that picks no kind; picking kind
  QuFeed shows it. The first response puts it on the list.
- **The notice.** QuFeed's "opened" notice fires on each delivery's first response, never at sending.
- **Reading.** QuviBot's `ReadIssues` finds sent content by value over the kept rows, one count per delivery (exact
  cell match, column by shown or SQL name, recipient and days sent), and reads a QuFeed Issue as its deliveries in a
  date and page window, newest first, each with its responses. The Orchestrator uses the same seed tool: its handler
  takes only those two views and returns QuFeed Issues only, the kind fixed on the server, not an argument. It gives
  each delivery's response count and the Issue's comment count in place of their words.
- Readers are the Issue-reading roles of the Universe, as for every Issue.

## 3. Why

- **The Issue is the Notification's life, not one run.** What a recipient follows and an operator handles is "the
  stock alert to the production team", not the alert of 11/18. One Issue per pair keeps the history where it is read,
  spends one Issue number per pair, and its close means what close means.
- **Why the pair and not the recipient alone.** One recipient can be fed by several Triggers whose alerts have nothing
  to do with each other; mixing them makes every read filter what it did not ask for. The response records already
  belong to one Trigger (`conversation_trigger.md` I19), so the pair also matches the response side.
- **When it closes.** A Notification has no due date — the due date in the spec is a recorded response's. What ends
  the pair is the pair going away, so deletion closes it; anything else is a person's judgement, so an operator
  closes it. Rotating by month was rejected: it is a close that marks nothing, and the size it bounds is already
  bounded where it costs — reads take a date range and a page, and a delivery's comment keeps the table but the rows
  for search live apart from it.
  Closing after a quiet spell was rejected too: a Trigger that runs once a month is quiet for a month every time, so a
  spell shorter than its cycle closes and reopens its Issue every run, the month's borrowed close again, and nothing
  tells one right length for every Trigger. An Issue nobody responded to is already off the open list, so leaving it
  open costs operators nothing.
- **Why a closed Issue takes no more deliveries.** An operator who closes it has finished with what it held. Appending
  to it would leave new deliveries in a closed Issue nobody looks at; opening a new one keeps what is new where it is
  seen, and responses to the older deliveries still reopen the Issue that holds them.
- **Why hide it, not close it.** An Issue becomes work when a recipient answers. Before that it is a record a person
  need not act on, so it stays off the open list a person works from, without saying it is done. The count stays
  small: one per recipient and Trigger.
- **The notice per delivery.** Subscribers were told of each delivery's first response before; with deliveries
  sharing an Issue the moment stays the same.
- **A value, not a declared key column, finds earlier sends** in any business domain.
- **Reader scope widens, and that is accepted.** The rows were read with the caller's rights and become visible to
  every Issue reader of the Universe for every delivery, not only for answered ones. Those roles already read the same
  table in the QuFeed Issue once anyone responded, and in the turn's Trace; and the Notification itself goes to its
  recipients without being filtered again by their rights. The Orchestrator's tool stays on QuFeed so a person with
  an Issue-reading role does not reach Work and VOC bodies through a Notification-writing agent.
- **Counts, not words, in the Orchestrator.** What a recipient wrote already reaches the next turn of the Trigger
  that sent it, as its records (`conversation_trigger.md` I19): only until their due date, only when the Trigger
  sends to the recipients it chose and not ones the agent picks, and escaped inside tags naming who wrote them — the
  guards that keep a recipient's words from steering where the next rows go. A response comment read through
  `ReadIssues` would reach the same turn past all three, and outside a Trigger's turn too. Escaping it and allowing it
  only where recipients are fixed was rejected: it copies two of the guards, still leaves out the due date, and a
  QuFeed Issue opened per delivery before this decision holds its responses as plain comments, not told apart from
  an operator's, so the cut would have to fall on every comment anyway. The count still tells the agent a delivery was
  answered; the words stay with QuviBot and the Issue screen.
- **One tool definition, not two.** A seed tool with a restricting handler keeps one definition. Outside MCP data
  clients, which never had such a tool, still have none.
- **Nothing on the Issue row.** An Issue now holds many deliveries, so a delivery's values (time sent, row count,
  workflow) have no single place on the Issue's row; they belong to the delivery's comment. What is one per Issue —
  the recipient and the Trigger — is the opening line's mark, read when finding the pair's open Issue and when a
  recipient or Trigger goes away. The time sent is the delivery comment's time, so a date range picks deliveries
  without reading what they kept; the rest is the comment's kept content. No column is added; a column comes when a
  reader needs one.
- **The response link keeps its form.** The link already carries the delivery's key and the recipient and sending
  Trigger, so a response finds the delivery's comment by the key and, when no Issue holds it, the pair's Issue by the
  other two; nothing new needs signing. A response looks first for the Issue holding its delivery, then for the
  Issue an earlier response to the same delivery went to, then for the pair's open Issue, and opens one last, so
  every response to one delivery lands in one Issue even after that Issue is closed and a newer one opened. Keeping
  the form keeps the links already mailed working: a link opens for seven days after sending, and a changed form
  would leave the responses to every link sent before the change with nowhere to go.

## 4. Consequences

- **`issue.md`** — ISS-I14 (one Issue per recipient and Trigger, delivery comments, close and reopen, the open list,
  reader scope), ISS-I13 (the notice on each delivery's first response), ISS-C13 (`ReadIssues` search per delivery and
  the Orchestrator's QuFeed-only read), ISS-C9 (kept content goes with the Universe).
- **`notification.md`** — the asymmetry between recent notifications keeping no content (I8) and the QuFeed Issue
  keeping it points to ISS-I14.
- An Issue's timeline still loads whole on the Issue screen; an Issue fed every weekday grows by about 250 comments a
  year. Paging the timeline is left until a deployment shows it matters.

## Appendix

### Changelog
- **2026-11-20** — Written (one closed QuFeed Issue per delivery).
- **2026-11-24** — The Issue row keeps only values something reads.
- **2026-11-25** — One QuFeed Issue per recipient and Trigger with deliveries as comments, replacing one closed Issue
  per delivery (review on #5375).
- **2026-11-25** — Why no column holds a delivery's values and why the response link keeps its form.
- **2026-11-25** — Why a quiet spell does not close the Issue.
- **2026-11-25** — The Orchestrator reads responses and comments as counts, not words (review on #5375).
