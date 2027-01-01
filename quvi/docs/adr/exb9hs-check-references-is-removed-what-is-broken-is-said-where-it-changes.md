# exb9hs. Check references is removed — what is broken is said where it changes — Decision Record

> Date: 2026-12-05
> Decision: The Check references button is removed from every screen (Semantic Layer, Agent Test's Test Case list,
>   Pipeline's custom context card), with the endpoints only it called. What is broken in the Semantic Layer is said
>   where the change is made: save warnings, delete previews, import results and merge cards.
> Rejected: keeping the button beside the new reports — a check someone must remember to press goes unpressed, so it
>   adds a place to look, not coverage.
> 영향 도메인: semantic_layer, agent_custom_context, test_infrastructure

## 1. Context

Check references ran the whole-version validation (SL-I65) on request: every Expression, Join and description of a
version, the bodies of enabled Universe-owned Skills and memories, and on Agent Test every Test Case's Gold SQL. It
was the only place some problems surfaced: screen saves gave no citation warning, deleting an Expression left its
citations silently, and imports and merges reported nothing.

ADR 9rtxtt made the agent tool count a cost, and #9214 deleted QuviBot's `CheckReferences` tool on the same ground:
a check the agent must remember to call is a check nobody calls. The person then decided the screen button goes too
(#9218), once each problem it alone showed is said where it arises.

## 2. Decision

1. **No Check references on any screen.** The Semantic Layer screen's button and result panel (with the marks it put
   on navigator rows, pages and citations), Agent Test's menu entry and row marks, and the Pipeline custom context
   card's button go, with the endpoints only they called.
2. **What is broken is said where it changes**, to whoever changes it:
   - a save warns about broken or uncited citations, on the screen as through QuviBot (SL-I33);
   - a delete previews what it takes and the citations it keeps (SL-I43), and QuviBot's confirmation carries the Test
     Cases it reaches;
   - an import result and a merge card report the validation issues they bring.
3. **Validation itself stays.** The whole-version check is what an import and a merge report from; only its
   on-request door is gone.

## 3. Why

A button that finds problems after the fact depends on someone pressing it, and it is not pressed at the moment the
problem is made — the moment whoever made it can still fix it. Every path that writes the Semantic Layer passes a
save, a delete, an import or a merge, so saying it there reaches every change without a place someone must remember to
look.

## 4. Consequences

- **`semantic_layer.md`** — SL-I33 is triggered by saves only. SL-C11 lists where the screen says what validation
  finds. §10 says validation runs on what an import or a merge brings, not on request. SL-I66 keeps its rule.
- **`agent_custom_context.md`** — ACC-I24 names citation checks, not the button.
- **`test_infrastructure.md`** — TI-I14 no longer lists validation among what Agent Test runs against its Version.

## 5. Intended asymmetries / exceptions

- Turning a Universe-owned Skill or memory on is not a save and warns nothing. Its body was checked when it was saved,
  on or off, so only bodies saved before saves warned are uncovered.

## Appendix

### Changelog
- **2026-12-05** — Written.
