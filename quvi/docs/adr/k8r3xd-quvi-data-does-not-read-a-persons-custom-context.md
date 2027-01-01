# k8r3xd. quvi-data does not read a person's custom context — Decision Record

⚠️ **Partially superseded by ADR [f5w3qc](f5w3qc-personal-context-is-open-unless-quring-is-told-otherwise.md)** (2026-12-28) — §2's second bullet (the personal context setting stays in quvi-data's Universe settings) is replaced by a quring deployment setting. The rest stands.

> Date: 2026-12-28
> Decision: quvi-data's reads of user-owned custom context are removed: the endpoint that told whether a person's items load, the user-owned half of the resolver and of the skill catalog, and the person's items in what a node receives. What is left there is the deletion with the person and the startup conversions.
> Rejected: keeping the reads for a turn of the query agent — no turn of quvi-data loads them, AskData included; keeping them because web_quvi calls them — web_quvi is a reference of code and is deployed nowhere
> 관계: takes up the reads ADR [161anr](161anr-quring-alone-writes-a-persons-custom-context.md) §5 left for a separate decision, and replaces its "quvi-data keeps reading the rows"
> 영향 도메인: agent_custom_context

## 1. Context

161anr made quring the only writer and left quvi-data's reads. They were followed to their callers:

- The resolver that queried a person's items has one caller, the Semantic Context quvi-data serves over MCP, and that caller
  threw the person's items away (MSF-IC1).
- AskData sets the acting person for access rules and never resolves custom context.
- "Does my item load" was asked by web_quvi only. quring answers it from its own rules (ACC-I4).
- The Agent page showed the operator's own items among what a node receives, as not loading at every node of quvi-data.

## 2. Decision

- quvi-data names a person as the owner of custom context in three places only: the cleanup when an account is deleted and
  two startup conversions. A test holds the list.
- The personal context setting stays in quvi-data's Universe settings, because quring reads it there (ACC-A8).
- What quvi-data serves over MCP does not change.

## 3. Why

A read whose result is always dropped looks like a path that loads, and was taken for one. It also keeps a second copy of
the rule for what loads, which has to follow quring's and is checked by nobody.

## 4. Consequences

- **`agent_custom_context.md`** — ACC-A9 states that quvi-data neither writes nor reads. ACC-A8, ACC-I11-S and ACC-I16 follow.

## 5. Intended asymmetries / exceptions

- The cleanup at account deletion has no caller in quring yet; #12673 decides it.
- web_quvi still holds the code that called the removed endpoint.

## Appendix

### Changelog
- **2026-12-28** — Written.
