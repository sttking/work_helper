# p3c7vn. quring carries a person's PC calls: a registered server asks, the person's app decides and runs it — Decision Record

> ⚠️ **Partially superseded by ADR [brad93](brad93-remote-directories-are-a-general-function-of-quring-and-the-desktop-shell-only-their-sources-are-the-deployments.md)** (2026-12-21) — (1) the Decision's "quring judges nothing about what a call does and ships no kind of call", §2 (8)'s judgement as the creator's alone, and the rejected "sandbox creating calls with its own token": the remote directory kinds (`remote_exec`, `remote_pull`, `remote_push`, `secret_request`) are quring's own, created by the conversation's sandbox with the conversation's token and judged by quring's command rules, and the shell runs them without an extension; (2) §2 (5)'s ten minutes for a result, which is thirty; (3) §4's company remote-directory service, which is quring's now. Still standing: the queue — §2 (1)–(4), (6), (7) and (9): the call, whose it is, a registered server's turn token and scope, the app's wire, stop-all, the record and the storage — every kind a registered server creates, and the delivery `ship_send`, which the deployer's registered packager creates through this path.

> ⚠️ **Partially superseded by ADR [r6h3zd](r6h3zd-an-agent-runs-commands-on-a-persons-pc-and-the-app-alone-says-which-are-asked.md)** (2026-12-31) — the rejected "built-in tool of quring-agent that runs commands on the PC": quring has one, for the conversation maker's own PC, granted and judged in the app.

> Date: 2026-12-21
> Decision: quring keeps a queue of **PC calls** — one unit of work a registered MCP Server asks of the person's own desktop
>   app, on that person's PC. The server creates a call with a token quring gives it for that turn; the app lists the person's
>   waiting calls, the person approves or refuses (the first device to decide wins), the app runs it and returns the result, which
>   the server reads. quring judges nothing about what a call does and ships no kind of call: the kinds, their arguments and their
>   rules belong to the server that creates them and the app extension that runs them.
> Rejected: no queue in quring, only a message channel to a registered server — every deployer's service would rebuild approval,
>   expiry, first-device-wins, caps and the audit line, and the person's app would trust each of them separately; a built-in tool
>   of quring-agent that runs commands on the PC — quring would own command rules and company-neutral kinds it has no customer for,
>   and would contradict "a deployer's own tools are separate services"; the sandbox creating calls with its own token (q-play's
>   shape) — the only caller quring knows by identity is the registered server of a tool call, and a sandbox process is the
>   model's code; judging calls in quring with a rule set — the rules are the creator's and the app judges again anyway, so a
>   third judge only adds a place for the three to disagree.
> 영향 도메인: app_shell

## 1. Context

The desktop app's shell (`quvi-desktop`) already reads waiting calls (`GET /relay/pending`), takes the person's decision
(`POST /relay/:id/decision`), runs them and posts the result (`POST /relay/:id/result`), and lets the person flag a call that ran
unasked as one that should have been asked. The shell has no kind of call of its own: a company extension supplies each kind and
refuses what no kind claims. What the shell needs of the server is therefore only the **queue** — and quring has none (#11454).

q-play built that queue into a server that also created the calls (a remote directory's `ssh`, a delivery). quring does not put a
deployer's tools in its code: they are separate services attached as registered MCP Servers, called with the person's consent. A
registered server therefore needs a way to say "run this on this person's PC", and the person's app a place to find it.

## 2. Decision

1. **A PC call** is: a *kind* (a short name the creator and the app extension agree on), a *target* (a label the app shows, the
   creator's), *arguments* (one JSON object, at most 64 KB, opaque to quring), the creator's *judgement* (run unasked, or ask, with
   the reasons it gives), the person and the conversation it belongs to, and its state: `pending` → `approved` → `done` | `failed`,
   or `pending` → `rejected` | `expired`. Each step is one conditional update, so two devices cannot both decide one call.
2. **Whose call it is.** The person is the conversation's maker — the person whose PC the conversation's switch and sandbox already
   use (SHL-C10). Only that person's app lists, decides or answers it. A call is created only for a conversation that can still run.
3. **Who creates one.** A registered MCP Server, with a *turn token*: quring signs, for each tool call it makes, a value that names
   the person, the conversation and the server, and sends it in a header of that call. The server presents it to quring to create a
   call, read its state and result, and cancel it. It is good for the tool call's own time plus the call's wait, and for nothing
   else. A server may do this only if its registration holds the scope for it, the way any other Permission is held (PID-I36).
4. **The app's side keeps its wire.** `GET /relay/pending` (with the app's capability header), `POST /relay/:id/decision`,
   `POST /relay/:id/result`, `POST /relay/:id/flag`, `GET /relay/:id/content` and `POST /native/remote/stop-all` are served by
   quring-web and the agent, authenticated as the app's other calls: the sign-in cookie sent by hand, and for a write an `Origin`
   that is this site's own. The shell's `/events` stream is replaced by one message on the app's link (`/native/relay`) that says a
   call is waiting, since that link already exists and is already as live as the sign-in.
5. **Waits and bounds, as q-play fixed them:** a call waits ten minutes for a decision and for its result; what reaches the
   creator of a result's text is at most 16 KB, head and tail; a refusal's words are at most 500 characters and go back to the
   creator as the outcome; a file travels apart from the call (`content`), at most 20 MB.
6. **Stop all.** `POST /native/remote/stop-all` turns the network through the PC off in every conversation of the person and
   refuses their waiting calls; their presets are not touched.
7. **Record.** Each create, decision, result and flag is one Audit Log line naming the person, the conversation, the creating
   server, the kind and the state — never the arguments or the output, which are the customer's.
8. **Judgement stays the creator's and the app's.** The server says `auto` or `ask` and why; the app judges again with its own rules
   and runs unasked only when both agree (`quvi-desktop` README). A "remembered" approval is the app's own; the server never
   trusts or stores it.
9. **Storage.** One table for the call's short fields and its state; the arguments, the judgement's reasons, the result and a
   refusal's words are long text and go to the text store (DL-I20). No foreign key; deleting the conversation deletes its calls.

## 3. Why

The queue is the part that must be the same for every kind and every deployer: who may decide, that only one device does, that a
call dies, that output is bounded, that a line is left behind. Everything that varies — what a command is, whether it is
read-only, which server it targets — is already on the two ends. Keeping quring free of kinds is what lets one build serve every
customer (a name written for one company is shown to the others), and keeping the judgement out of quring means a rule changes in
one place, the creator's, with the app's own check as the backstop that does not depend on the server.

A turn token rather than the person's own access token: the server must not hold a token that works on the person's whole account,
and must not need one — it needs to act as the turn's person in the turn's conversation, for the turn's time.

## 4. Consequences

- **`app_shell.md`** — SHL-C11 – SHL-C14 hold the rules (the call and whose it is, the decision, who may create one, stop-all and
  the end of the link).
- **`quring_identity.md`** — a registered server's declared scopes include the one that lets it create PC calls (PID-I36).
- **The shell** — `events.ts` listens on the app's link for the "call is waiting" message instead of `/events`.
- **quring-toolbox#2201** — the company's remote-directory, delivery and fleet services become registered servers that create
  calls of their own kinds; the shell's extension runs them.

## 5. Intended asymmetries / exceptions

- quring never rejects a call for what it contains. A kind nobody claims is refused by the app, in words, and that refusal is the
  outcome the creator reads.
- The conversation shows nothing of a PC call by itself: whether and how a call appears to the person is the creating server's
  tool result.

## Appendix

### Changelog
- **2026-12-21** — Written.
