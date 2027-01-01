# w8pw39. A Tool Screen draws one tool's kept result — Decision Record

> Date: 2026-12-24
> Decision: an admin attaches an HTML page, a Tool Screen, to one tool of one registered MCP Server. quring keeps the result the server gave and hands it to the page; it never calls the tool again to draw it.
> Rejected: a screen for one server in quring's code — QRG-I1; calling the tool again from the page, as a server's own screen does — a write would run twice, and an ordinary tool does not say a screen may call it; one screen per person — nobody could say what a tool's result looks like in this deployment.
> 영향 도메인: `tool_screen` · `quring` · `orchestrator_adapter` · `quvi_app` · `quring_identity` · `ui_glossary`

## 1. Context

Each customer registers its own MCP Servers, and few of them come with an MCP Apps screen. Without one, the model retells the result in text and tables. quring cannot hold a screen for a particular server in its code (QRG-I1), and until now it drew no tool differently by its name (AGH-I29).

A screen a server names itself does not receive the result. It calls the tool again as the person who is looking, which works only for a tool its server opened to screens.

## 2. Decision

- A Tool Screen is configuration: one per registered server and tool for the whole deployment, attached, changed, removed and restored by whoever may register a server, through the conversation's settings tool and its confirmation card.
- The result is kept beside the call when the tool has a Tool Screen, whole and apart from the text the model is given, and the page is handed that. The page calls no tool and reaches no network.
- The kept result is given only to the person who started the turn.
- The confirmation before a write is not drawn by a Tool Screen.

## 3. Why

- **Why drawing by tool name is allowed here.** AGH-I29 keeps quring's code from treating one server unlike another. A Tool Screen is not in the code: an admin attached it, any server's tool can have one, and with none attached every tool is drawn as before. The rule that no server is special still holds for everything quring does by itself.
- **Why the result is handed over, not asked for again.** A second call of a tool that writes does the work twice, a second call of one that reads may give another answer than the one the model spoke of, and a server is charged twice for one question. Keeping the result costs storage, so it has a size limit and ends with its conversation.
- **Why only the starter of the turn.** The result was read with that person's token. The others in a conversation may not be allowed to read it at the source, and they see the answer that was shared.
- **Why the version drawn is the one attached now.** The page is how the deployment shows a tool's result, not part of the answer. Keeping the page of the day with every call would bring back a page that was replaced because it was broken.

## 4. Consequences

- **`tool_screen.md`** — new: what draws a result, what is kept and for whom, what the page may do, how it is attached (TSC-I1 to TSC-I7).
- **`quring.md`** — QRG-I1 row 2: a Tool Screen is one of the things attached.
- **`orchestrator_adapter.md`** — AGH-I29: the exception for what an admin attached to a tool.
- **`quvi_app.md`** — QAP-I13: a Tool Screen is a tool's screen for a result, not a Quvi App.
- **`quring_identity.md`** — PID-I15 row 3 and PID-I36 row 11: the Permission also covers Tool Screens, and removing a server removes its Tool Screens.

## 5. Intended asymmetries / exceptions

- A screen the server names still calls its tool again and is offered to every reader; a Tool Screen does neither.
- A Tool Screen stands in conversations of the self-run loop only. Claude Code and Codex conversations draw no tool's screen.

## Appendix

### Changelog
- **2026-12-24** — Written.
