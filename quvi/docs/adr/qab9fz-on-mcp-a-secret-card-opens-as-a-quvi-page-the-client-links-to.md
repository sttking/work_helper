# qab9fz. On MCP a card that takes or shows a secret opens as a QUVI page the client links to — Decision Record

> Date: 2026-12-06
> Decision: a QuviBot card with a secret field the person types, or whose apply issues a secret shown to the person
>   once, is not refused on the MCP operator surface: it is answered with URL-mode elicitation whose link opens the
>   console QuviBot's card on a QUVI page, signed in as the person. The page applies it by the console card's own path;
>   the client's retry only reads what the page did. Every secret QuviBot takes or issues goes this one way.
> Rejected: a separate non-secret field for key file names (the first proposal of #9407) — it fixed only key-file DB
>   Sources and left every real secret (a password, a client secret, an Authorization value, an issued key) on the
>   console; declaring a field secret per row by type and authentication — one field secret on some rows and not on
>   others, judged by the value's shape, against "the declaration is the floor"; asking the secret as a form
>   elicitation — the answer passes through the client, which the MCP specification forbids for sensitive input;
>   keeping the secret on the server between the page and the retry and applying on the retry — a secret at rest, even
>   briefly, and a store to keep it; refusing secrets on MCP as before — every registration that needs one stopped half
>   done and was finished on the console.
> 영향 도메인: secret_at_rest · mcp_server_forward · quvibot
> 관계: partially supersedes ADR [8gqjgu](8gqjgu-every-console-setting-changes-on-one-quvibot-card-tool-and-a-secret-is-typed-by-the-person.md)
>   §2.3 ("The MCP surface takes no secret") and ADR [pcz014](pcz014-quvibot-is-the-door-of-every-screen-operation-permission-settings-and-fences-included.md)
>   §2.4 ("does not issue it"); extends ADR [q0o6ui](q0o6ui-on-mcp-a-person-decides-through-the-client-by-a-round-trip-not-a-stream.md).

## 1. Context

#9407: registering a Salesforce DB Source over MCP made a row with no credential, because the field that holds the key
file name is a secret field and the MCP surface refused every secret (SEC-I8). The first proposal split the key file
name into its own field. The same refusal also stopped every DB Source password, an MCP Server's OAuth client secret
and Webhook secret header, the notification mail password, an account's password, and every issued value: an API Key,
a Signup Code, a Conversation Trigger call key, the passwords a roster sheet import makes. Each such registration
started on MCP and was finished by a person on the console.

The refusal was there because the MCP client is a third party in front of the person: what it carries is out of QUVI's
hands. ADR q0o6ui had already made the client the place a person decides, by form elicitation — but a form's answer
passes through the client, and the MCP specification forbids asking sensitive input that way.

## 2. Decision

1. **The card opens as a page.** A confirmation whose card has a secret field, or whose apply issues a secret, is
   answered with URL-mode elicitation. The link opens a QUVI page that draws the console QuviBot's own card; the person
   types the secret there and presses Apply or Cancel there. The link carries the card signed under a key of its own,
   bound to the person and expiring with the `requestState`; it opens only for that person signed in.
2. **The page writes; the retry reads.** Apply runs the console card's apply as that person, and an issued value is
   shown on that page once. The client's retry reads the outcome — applied, cancelled, not finished — and carries no
   secret. The page and the retry share the `requestState`'s one use, so whichever answers first decides; a refusal
   on the page leaves it unused so the person can fix the value.
3. **Nothing is kept.** The secret is saved in the request that carries it; nothing holds it between the page and the
   retry.
4. **One way for every secret.** The card is raised for any secret field or issued value an area declares, so a new
   one takes this path with no change. A client that does not declare URL-mode elicitation gets no card and nothing
   is written, as before.

## 3. Why

The goal was never to keep secrets off MCP; it was to keep them off the client and the agent. Agent systems take a
secret the same way: the agent handles only that a value is needed, and the value goes from the person to the system
by a path the agent is not on — a masked input the host draws, which the console card already is, or, for a server
behind a third-party client, a URL the client opens. A link carries no value, and the page is QUVI's own, signed in as
the person, so the value goes from the person's browser to QUVI and nowhere else.

Splitting the key file name was narrower: it moved one kind of value out of the secret field and left the others where
they were. Applying on the retry would have needed the secret kept on the server until the client came back; the page
applying it at once needs no store and keeps the secret's life to one request.

## 4. Consequences

- **`secret_at_rest.md`** — SEC-I8 and SEC-I9: the MCP forward surface takes and shows a secret on a QUVI page the
  client links to, never through the client.
- **`mcp_server_forward.md`** — MSF-C9 (new): the URL-mode round trip, its rows and its one use; MSF-C8 sends such a
  card there.
- **`quvibot.md`** — BOT-C43: a card with a secret works on MCP as on the console.

## 5. Intended asymmetries / exceptions

- The page's press is judged as a console card's press, by the pressing person's roles; the MCP surface's Tool Policy
  and Guardrail judged the call that raised the card, and do not judge the page again.

## Appendix

### Changelog
- **2026-12-06** — Written.
