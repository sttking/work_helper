# pt7g4n. A tag names an account inside the words, and the deployment chooses what else finds a person — Decision Record

> Date: 2026-12-26
> Decision: A tag of a person is stored in the message's own text as `[@name](person:<account id> "<attribute>: <value>")`. A person is found by their display name, their account id, the part of it before `@`, and the values of the Request Attributes an Access Admin named as aliases. A tag in a room is told by the messages to check that already exist.
> Rejected: the words `@login` as q-play had them — the same person looks different by who wrote it, and two people of one name cannot be told apart; a table of mentions beside the message — a second copy that edits, taking back and retention must follow, and that Claude Code and Codex would each need to be given; a GitHub login field on the account — it puts one company's tool into every deployment
> 영향 도메인: messages, conversation_list

## 1. Context

In q-play a person typed `@` and a Korean name, a work email or a GitHub login, and got the same colleague. quring's inputs
offered only the agents of a room, by their shown name. An agent told to "ask @someone" could not know which account that was.

quring runs in many deployments. What people go by differs in each: a GitHub login in one, an employee number in another.

## 2. Decision

- **The tag is text.** The account id decides who it is; the name is drawn. The quoted part carries the alias attributes, so an
  agent reads the account, the email it usually is, and for example the GitHub login from the words alone.
- **The server writes the tag.** On every way in — a question, a message in a room, an edit, a card's press — it rewrites tags
  with the account's name of now, turns a tag of an account that cannot be used into plain `@name`, and turns a typed `@alias`
  into a tag only when it is one person's. Code, mail addresses and URLs are left alone. An agent's calling name stays the agent's.
- **Aliases are named by the deployment**, as a list of Request Attributes, empty at first. Only an Access Admin names them, on a
  confirmation card in a conversation: their values are then seen by everyone signed in and by the model.
- **Who can be found** is who can be found when a room is opened. Nothing else about them is shown but the alias values.
- **A tag tells only those in the room.** There it marks the row in the messages to check and changes the words of the toast. In a
  conversation with an agent, and for someone outside the room, a tag names a person and does nothing else; the list says so
  before the person picks someone outside the room.

## 3. Why

The words are the one thing that already reaches the native agent, Claude Code and Codex, a resumed session, a message joined to
a running turn, an export and a search. A tag kept in them needs no schema change and cannot part from its message when that is
edited, taken back or emptied. The cost is that every place that draws words without tags (titles, previews, search, copying)
must take the form out; one function on each side does it.

Refusing a tag of someone outside the room was considered. People talk about those who are not there, and inviting on a tag
would show them the room's past, so it is allowed and has no effect on them.

## 4. Consequences

- **`messages.md`** — MSG-I24 and MSG-I25 are added.
- **`conversation_list.md`** — CVL-I15 says a row knows whether its words tag the person; CVL-I17 and CVL-I18 say what is drawn and told.
- A deployment whose people also go by a GitHub login fills one Request Attribute (from its IdP, or by an Access Admin for each
  account), then names that attribute as an alias. An account linked by its own consent to a relay covers only those who linked it,
  so it is not the source. Until this is done, names and account ids find people and logins do not.

## 5. Intended asymmetries / exceptions

- The boxes that correct words already written (editing a message, rewriting a card, the side question) keep and accept tags but
  show no list.
- A name typed by hand that is two people's stays plain words, while the same name picked from the list is a tag.
- A department or Group cannot be tagged.

## Appendix

### Changelog
- **2026-12-26** — Written.
