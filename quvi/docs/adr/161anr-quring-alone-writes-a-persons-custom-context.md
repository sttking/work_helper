# 161anr. quring alone writes a person's custom context, and quvi-data only reads it — Decision Record

> Date: 2026-12-27
> Decision: User-owned custom context and its commits are written by quring only. quvi-data's endpoints, setting areas and tool arguments that wrote them are removed. quring lists and edits every item a person owns, wherever it is placed, and offers one placement: where conversations load it.
> Rejected: keeping quvi-data's writes because two screens show the same items — quvi-data has no screen of its own any more; giving quring the data surface's whole node picker — no turn at those nodes loads a person's items, so the choice would only make items that do not load; moving every old item to the Orchestrator at startup — an instruction written for SQL would start steering answers nobody asked it to
> 관계: replaces the two places ADR [bolsc0](bolsc0-quvibot-context-slash-is-removed-and-the-context-button-edits-your-own.md) §2 gave a person's own custom context; does for custom context what ADR [q7v2wd](q7v2wd-quring-alone-writes-accounts-roles-and-signup-codes.md) did for accounts
> 영향 도메인: agent_custom_context, auth_and_roles, mcp_server_forward, tui, agent_ops

## 1. Context

quring took a person's items over on the tables quvi-data made (ACC-A8), and quvi-data kept its own way to write them: the
owner's endpoints, a Universe Admin's endpoints naming an owner, two areas of `EditContext`, and the caller's own items in
`EditContext` and `DeleteContext`. The ground was that a person used two screens and should see one set on both. That ground
is gone: quvi-data is reached by its MCP address and its API only, and web_quvi is kept as a reference of code.

Two facts came out when the code was read (#12670):

- No turn quvi-data runs loads a person's items. Only the Orchestrator does (ACC-I4), and that runs on quring. What quvi-data
  serves over MCP leaves them out as well (MSF-IC1).
- quvi-data registered a person's item at the query agent's nodes, so every item made there was on and loaded nowhere. quring
  neither listed nor edited such an item, yet refused a new one of the same name.

## 2. Decision

- quring is the only writer of a person's items and commits (ACC-A9). In quvi-data, a write that names a person's item by its
  id finds nothing, and its tools list the Universe's items only. The `owner` argument is gone from its context tools.
- quring lists every item the person owns. One that is on and not placed at the Orchestrator is told as not loading, and
  "use in conversations" places it there: on My context, as a card of the area, and for a Universe Admin on another
  person's item.
- quvi-data keeps reading the rows, keeps the startup conversions, and keeps the code that deletes them with a person until
  #12673 decides how that is called.
- What quvi-data serves over MCP — instructions, prompts, skills — does not change.

## 3. Why

Two writers of one row are two copies of every check: caps, names, one memory per node, the commit before an agent's edit.
Here the second writer also placed its items where nothing reads them, which is the failure this domain is most afraid of:
saved, on, and silent.

The startup conversions are not counted as writing a person's item. They rewrite how an older version stored a value — a
renamed node, a value moved into a column — and leave what the person wrote as it is; quring reads only the form they
produce. Removing them would strand the items of a deployment coming from an older version.

Placement is one button and not a picker because on quring there is one place a person's item can load.

## 4. Consequences

- **`agent_custom_context.md`** — ACC-A9 states the one writer. ACC-A8 has quring list every item. ACC-I17, ACC-C4, ACC-C6 and
  ACC-C7 lose the caller's own items.
- **`auth_and_roles.md`** — AR-C9 no longer names a quvi-data path. **`mcp_server_forward.md`** — MSF-A3 loses its one write with an
  undo point. **`tui.md`** — TUI-C13 no longer starts from an owner.
- An outside MCP client of quvi-data no longer edits its caller's own items. The person does it on quring.
- A Suggestion stored earlier with an `owner` argument still applies: the argument is ignored, and only the Universe's items
  can be found.

## 5. Intended asymmetries / exceptions

- quvi-data still answers whether a person's items load, though nothing but web_quvi asks. It is a read, and it is left for a
  separate decision with the other reads that have no caller.
- Audit Log lines of the removed paths and areas keep their labels, because the lines remain at customer sites.

## Appendix

### Changelog
- **2026-12-27** — Written.
