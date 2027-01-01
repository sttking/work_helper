# gs5acv. A Pipeline's source key comes sealed with the hosts it may be sent to — Decision Record

> Date: 2026-12-31
> Decision: the source key of a Pipeline takes, besides a key the person types, a sealed value: the DB Source password's format, version 1, opened with the same seal key, with the hosts the key may be sent to beside it. A save is refused unless every host its definition sends the key to is one of them. The sealed value rides on the add or update that saves the Pipeline, and the person only presses.
> Rejected: quring filling the card's secret field on its side — larger, it needs the conversation's deployment to change, and it cannot serve other MCP clients; a second format for keys — a second parser and a second place to guard for the same thing; no host binding — a write that names another url would send the key there.
> 영향 도메인: pipeline, secret_at_rest

## 1. Context

- A source key was filled only by typing (DP-I9, SEC-I8). A key that stood on a server was printed there, copied, and typed into the card of each Pipeline that uses it.
- A DB Source's password already arrives as a sealed value: an armored age message that opens to `{"v":1,"slot":"<box>.<login>","password":"…"}`, bound to the login in its slot (SEC-I10).
- Moving many Pipelines onto one deployment meant one typed card per key, on top of the card that saves each Pipeline.
- A source key has no login to bind it to. What decides where it is sent is the definition's `http.url`, which the same write may set.

## 2. Decision

1. **One format.** The plaintext is `{"v":1,"slot":"<box>.<name>","password":"<the key>","hosts":["api.example.org", …]}`. `password` holds the key; `hosts` is new and only a source key reads it.
2. **The hosts bind the key.** The save opens the value only when every host the definition being saved sends the key to is listed: the host of `http.url`, or of the stored definition when the save leaves it alone. The whole host is compared, whatever the letter case; a port or a scheme is not part of it.
3. **A value without `hosts` is not a source key.** A DB Source's password keeps its own check, the login, and does not read `hosts`.
4. **It rides on the save.** The sealed value is a value of the `add` or `update` card that saves the Pipeline. It is opened once to raise the card and again after the press; the opened key is stored as a typed one is, and the sealed value never is.
5. **The card shows** that the key comes sealed, its slot and its hosts. Results and reads say only whether a key is set.
6. **A preview takes none.** It runs with no card.

## 3. Why

- The seal key, the opener and the refusals already exist and are guarded once. A key is the same kind of secret as the password (DP-I9).
- age has no associated data, so what binds a value rides inside it, as the slot does for a login. A key sealed for one service must not be sent to another address by a write that names a different url; a person who only presses would not notice the address.
- Filling the field from quring would cover only conversations on a quring that was changed for it. A sealed value is an argument any MCP client can pass.

## 4. Consequences

- **`pipeline.md`** — DP-I9, DP-C1. **`secret_at_rest.md`** — SEC-I10 and the sealed value's definition.
- The sealing side must write `hosts`. A value sealed without it is refused as a source key.
- A key that is stored percent-encoded must be sealed decoded: quvi encodes a parameter when it sends it, so an encoded key would be encoded twice.
- A Pipeline whose address moves to another host needs a key sealed for that host, or a typed one.

## 5. Intended asymmetries / exceptions

- A DB Source's password is bound by its login and ignores `hosts`; a source key is bound by `hosts` and does not read the slot's last segment. The slot of a key is only its name, shown on the card and in the Audit Log.
- The check is on the host alone. A stored key still follows scheme, host and port (DP-I9): a later save that changes any of them asks for the key again.
- A deployment without a seal key takes typed keys only, as before.

## Appendix

### Changelog
- **2026-12-31** — Written.
