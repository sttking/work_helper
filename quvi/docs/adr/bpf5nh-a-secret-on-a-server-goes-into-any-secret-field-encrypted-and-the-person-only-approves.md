# bpf5nh. A secret on a server goes into any secret field encrypted, and the person only approves — Decision Record

> Date: 2026-12-30
> Decision: every secret field of quring's settings takes, instead of a value the person types, the id of a text a command on an attached server printed encrypted to quring. The text's first line names the area and the field it is for. The person approves one card and types nothing.
> Rejected: the desktop app keeping a command's output in a secret slot and filling the card from it — a new desktop app on every PC, a second way for a secret to leave the PC, and one forgotten path shows the value; an area at a time, as kept accounts and MCP clients were done — each new field would again send a person to a terminal first.
> 영향 도메인: orchestrator_adapter, secret_at_rest, remote_dirs

## 1. Context

- A secret field was filled only by typing (SEC-I8). When the value stood on a server, the person opened a terminal, printed it, and carried it through a clipboard into the card.
- The secret slots (RD-I19) go from the PC to a server and never back.
- ADR h4vq7s had solved the same for kept accounts, and the secret of an MCP client followed (PID-I36), each with a text format and a field of its own.

## 2. Decision

1. **The settings tool does it, not the areas.** A secret field takes `{"sealed": "<id>"}` where it takes `{"secret": true}`. An area learns only that the field is set and where the value comes from, for its card.
2. **The plaintext is the slot and the value.** The first line is `<area>/<field>`, the rest is the value: a shell writes it without quoting the value.
3. **The card shows** the server, the command, the field and the length. A rejected card writes nothing.
4. **The value is not held while the card waits.** It is opened to check it and count its characters, and again after the press.
5. **The area's read gives the public key and the command**, so the agent needs no address and no document.

## 3. Why

- Nothing has to be hidden: the ciphertext may pass the desktop app, the sandbox and the model as any output does. No desktop app is updated.
- The slot inside the text keeps a value sealed for one field out of another, as SEC-I10 does with a login.

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I35. **`secret_at_rest.md`** — SEC-I8. **`remote_dirs.md`** — RD-C6.

## 5. Intended asymmetries / exceptions

- The client secret of an MCP Server registration keeps its own text, which names the address and the client: that secret is sent to the address the same write names (PID-I36). Kept accounts keep theirs, which carries several accounts at once.
- An LLM provider's key and the sign-in provider's client secret go to an address of the same area, which their text does not name. A write that sets or changes that address takes no encrypted value for them: the address is approved first, in a write of its own.
- The Audit Log line of the write is the setting's own and does not name the server. The card, the call's record and the server log do.
- The server needs `age`. Where it is missing the field is typed as before.

## Appendix

### Changelog
- **2026-12-30** — Written.
