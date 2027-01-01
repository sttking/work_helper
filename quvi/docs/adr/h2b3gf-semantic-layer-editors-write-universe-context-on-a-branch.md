# h2b3gf. Semantic Layer levels write universe-owned context on a Branch — Decision Record

> Date: 2026-11-12
> Decision: Prompts, tools, response formats and universe-owned Memory and Skill are Semantic Layer writes: a
> Semantic Layer level (Editor, Approver, Maintainer) writes them, on a Branch only, on every surface; the Pull Request
> that brings the Branch to main is their review.
> Rejected: Universe Admin only (Semantic Context excepted) — a Branch reaches operation only through a Pull Request,
> so the Universe Admin check added no review and only split one change across two people. Also rejected: Universe
> Admin **or** a Semantic Layer level — a Universe Admin without the level would write what changes with the
> definitions while being unable to write the definitions.
> 관계: partially supersedes ADR [0113](0113-custom-context-axes-are-owner-and-kind.md) §2 item 2 ("universe-owned is registered and edited by operators only").
> 영향 도메인: agent_custom_context, quvibot, context

## 1. Context

ADR 0113 put "operators only" on universe-owned custom context because it is deployment behavior; "operator" was
never a role, and the code read it as Universe Admin (System Admin included). Universe-owned items later moved onto the
version axis and became Branch-only edits, the same as prompts, tools and response formats, and every Branch write
already passed the Version write guard's Semantic Layer Editor check. So the Pipeline screen asked for both Universe
Admin and a Semantic Layer level, while the console agent's context tools loaded for every curator: a Semantic Layer
Editor without Universe Admin could write all of it there, and a Universe Admin without a Semantic Layer level could
too, because the agent thread has no authentication context for the guard's check. A nightly review read the first as
a hole and proposed closing the tools to Universe Admins.

## 2. Decision

- Writing universe-owned context (prompts, tools, response formats, universe-owned Memory and Skill) requires a
  Semantic Layer level, always on a Branch (ACC-I20, ACC-C7). Universe Admin alone does not write it.
- The Pipeline screen still opens to Universe Admins; there a write also needs the level. A Semantic Layer level
  without Universe Admin writes through QuviBot's context tools, and Semantic Context on its tab (ACC-C6).
- QuviBot loads its context write tools only for a Semantic Layer level, and gives others their Suggest tools, as for
  an Expression (BOT-I13).
- Another person's personal context stays with a Universe Admin of that person's Universe.
- Main is still never written directly: the version write gate refuses it on every path.

## 3. Why

Nothing on a Branch reaches operation except by a Pull Request (SV-I13), the gate every Semantic Layer definition
already passes. Prompts and custom context change together with the definitions they cite, so the role that writes the
definitions writes them: holding them to Universe Admin sent half of one change to another person without adding a
review, and letting a Universe Admin without the level write them opened a Semantic Layer write past the Semantic
Layer's own role.

## 4. Consequences

- **`agent_custom_context.md`** — ACC-I20 (who registers and edits universe-owned), ACC-I17 (read-only on one's own
  screen), ACC-C6 (where each role writes), ACC-C7 (the rule and its Why), the caps' Why.
- **`quvibot.md`** — BOT-I13: context write tools are rows 2 and 3, like Semantic Layer definitions.
- **`context.md`** — who edits context; the "operator row" state is renamed "deployment row", since "operator" is no role.
- **`QuviBotToolAccess`** — `AddContext`·`EditContext`·`DeleteContext` move to the Semantic Layer write set; a
  Universe Admin without a Semantic Layer level now gets `SuggestAddContext`·`SuggestEditContext`·`SuggestDeleteContext`.

## Appendix

### Changelog
- **2026-11-12** — Written.
