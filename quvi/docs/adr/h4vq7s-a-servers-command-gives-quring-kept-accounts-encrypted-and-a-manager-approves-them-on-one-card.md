# h4vq7s. A server's command gives quring kept accounts encrypted, and a manager approves them on one card — Decision Record

> Date: 2026-12-27
> Decision: quring publishes an age public key. A command on a remote server prints customer accounts encrypted to it, and quring opens them out of that command's own output once a domain manager approves one card for all of them. The person types nothing, and the model, the conversation and the desktop app see only the ciphertext.
> Rejected: a remote command whose output the app hides from the model — it needs a new desktop app everywhere, and one place that forgets to hide it shows a password; the agent passing the encrypted text itself — the card could then only repeat where the agent says it came from; a script with a token of the manager's — a sign-in and a terminal for each time; a file the deployment mounts — no person stands behind the write in the Audit Log.
> 영향 도메인: remote_dirs, secret_at_rest, audit_log

## 1. Context

- A `password` domain's account is set by a domain manager who types it on a card or on the 서버 screen (RD-I31, SEC-I8). Whoever moves many accounts that another store already holds copies every password through a screen and a clipboard.
- A remote command's output is returned to the conversation as it is, so a command may not print a password.
- The secret slots (RD-I19) carry a value from the PC to a server, never from a server to quring.

## 2. Decision

1. **One key pair per deployment.** The private half is drawn once and kept sealed as the deployment's other keys (`DeploymentSecrets`). `GET /api/servers/account-recipient` answers the public half as an age X25519 recipient, without a sign-in: a server has none, and a public key is not a secret.
2. **The agent passes an id, not the text.** quring looks in the outputs of the same person's successful remote commands in the same conversation, within the last hour, for the text with that id. The server and the command on the card are therefore from quring's record of the call.
3. **One card for all of them** (`EditSettings`, area `kept-accounts`, op `run`): each domain with its account now and the new user name, the server and the command. A text naming a domain that keeps no account here raises no card.
4. **The write is the one the screen makes**, once per domain, with the manager's permission asked again. Its Audit Log line names the manager, the domain, the server and the call the account was read by.

## 3. Why

- The approval of the command and the approval of the write stay two decisions of the person, each on the surface it already has. No approval is new, none is skipped.
- Encrypting to quring leaves nothing to hide: every path the output takes can stay as it is, and no desktop app has to be updated.
- age is what servers already have, and its format is small enough to read with the JDK alone.

## 4. Consequences

- **`remote_dirs.md`** — RD-I31, RD-C6. **`secret_at_rest.md`** — SEC-I8.
- What the command is, and which store it reads, is the deployer's; quring only defines the plaintext: `{"accounts": {"<domain>": {"username", "password" | "privateKey", "passphrase", "sudoPassword", "jump": {…}}}}`.

## 5. Intended asymmetries / exceptions

- The Audit Log has the call's id and not its command, as every line of a remote command (RD-I33). The command is on the card and in the call's record, which goes with the conversation.
- Only the people's shared account is taken this way. The agent's own narrower one is made for quring and is typed.
- The ciphertext stays in the conversation. X25519 does not withstand a future quantum computer; the post-quantum recipient of age needs ML-KEM, which Java 17 does not have. A customer's password outliving that is changed, not kept secret by this.
- Output over 16 KB is cut and does not open. The command splits it.

## Appendix

### Changelog
- **2026-12-27** — Written.
