# n4vq7c. A tool's file meets the workspace by reference, in its owner's turn — Decision Record

> Date: 2026-12-20
> Decision: A file a tool's result links to as a resource is read with the turn person's grant and put under `outputs/`; a workspace file goes to a tool by `workspace:<path>` in an argument the tool's schema declares as base64. Both happen only in the workspace owner's turn, and the model carries names and sizes, never bytes.
> Rejected: attachments as the landing place — they are what the person uploads, under limits the agent's own files do not share; a path-taking argument the agent resolves for any string — it would swap text the model meant literally; a short-lived download address for the server to fetch — the server may not reach the agent, and it adds a door; per-tool or per-server code — quring is delivered to customers and the company's tools are servers beside it.
> 영향 도메인: sandbox

## 1. Context

The company's own tools (document conversion, file store, media) are MCP servers attached to quring, and they make and take files. Until now the only reader of a tool's resource link was the screen's download, and a workspace file could reach a tool only if the model wrote its content into the argument, which stops at what a model can write. The file store's own sandbox tools solved the same problem for their conversation by taking a path in the sandbox and moving the bytes outside the model.

Fixed before this decision: a conversation's workspace is its maker's (SBX-I8) and a binary has no permanent home (DL-I14), so what a tool hands out lives only as long as the workspace does.

## 2. Decision

1. **In.** A turn's tool call that returns resource links has each file read from the same server with that turn person's grant and written under `outputs/`; a turn's end then shows it under the answer like any file the agent made. The model's result gets a line with the name and size.
2. **Out.** An argument whose input schema says `contentEncoding: base64` may carry `workspace:<path>`; the gate sends the file's base64 in its place. The model is told so in that argument's description.
3. **Only the owner's turn.** The gate of any other participant's turn has no workspace: nothing is read, and a reference is refused before the server is called.
4. **Limits.** The workspace's file limit, not the attachment limits; at most 20 files a call; a same name is not overwritten.
5. **No byte is kept elsewhere.** Audit lines keep sizes and the argument size is that of the model's text.

## 3. Why

- The landing place is `outputs/` because the files are what the agent made and the screen already shows them from there; attachments count against what the model reads (SBX-I11).
- The reference is marked by the schema, not by the argument's name or the tool's name, so quring names no company tool and a customer's own server that declares a base64 string gets the same behaviour. A prefix on a declared place cannot be confused with the model's own text anywhere else.
- Sending the bytes inside the request keeps to the protocol both ends already speak; a download address would need the server to reach the agent.

## 4. Consequences

- **`sandbox.md`** — SBX-I16.
- A server that wants a file from the workspace but declares a plain string, or a base64 string inside a branch of `oneOf` or `$ref`, gets the model's text as written; the server's own schema is the fix.
- A turn run by an orchestrator that keeps its own tools passes the same gate through the relay, and the same holds there. Its files are in its container, so what the container wrote is brought in before a file is read or placed, and a placed file is sent to the container at once (SBX-I12).

## Appendix

### Changelog
- **2026-12-26** — An orchestrator that keeps its own tools: its calls pass the gate now, so its files do too.
- **2026-12-20** — Written.
