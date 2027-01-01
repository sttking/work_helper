# vp4swy. QuviBot is the main door of every console operation; a screen is kept only beside it — Decision Record

⚠️ **Partially superseded by ADR [pcz014](pcz014-quvibot-is-the-door-of-every-screen-operation-permission-settings-and-fences-included.md)** (2026-12-04) — §2.3 and the permission-settings paragraph of §3: permission settings are on QuviBot too, read by tool and written by a confirmation card under the confirming person's roles. QuviBot as the main door, the optional screen beside it and §2.4 stand.

> Date: 2026-11-23
> Decision: Every console operation, read or write, goes out on QuviBot; a write a person is responsible for is a
>   confirmation card the person presses. A screen is optional, kept for people who cannot work without one, and never
>   holds a capability QuviBot lacks. Permission settings are the one exception: they are a screen and never a QuviBot
>   tool.
> Rejected: the screen as the default outlet of a person-responsible or not-yet-worth-it operation (ADR 0134 decision 2,
>   ADR 0135 D4) — it put operations where the agent that reads what people cannot read never reaches them;
>   QuviBot only, with screens removed — some people cannot work without a screen, and removing one costs them their
>   job while keeping it costs only a second outlet on the same core path.
> 영향 도메인: ui_ux

## 1. Context

ADR 0134 split refusals to agents into permanent (a person is responsible) and temporary (not yet worth it), and sent
both to a screen: "logic in core, a screen on top". ADR 0135 applied that, making the screen the only outlet of
person-responsible curation. Since then the confirmation card (BOT-C30) gave QuviBot a way to carry a person-responsible
write without the agent deciding it: the agent prepares the call, and only a person's press runs it. Suggestions
(ADR zzypv8), Column Labels (ADR 33yypy), Survey (ADR c6ws2k) and Issue edits moved onto QuviBot that way, each as its
own exception to "one write outlet per channel".

Two things made the default itself wrong. The work behind admin operations increasingly needs reading people cannot
do well: judging a Decision Node's examples or an analysis answer means reading a turn's thinking, tool calls, SQL and
results, which `GetWorkflowTrace` hands an agent and a screen can only dump. And each capability built screen-first had
to be carried into QuviBot afterwards, one exception at a time.

## 2. Decision

1. **QuviBot is the main door of every console operation.** A read is a QuviBot tool. A write is a QuviBot tool; when a
   person is responsible for it, the tool raises a confirmation card and only the person's press runs it.
2. **A screen is optional and secondary.** It may be added for people who cannot work without one. It calls the same
   core path, and it never offers a capability QuviBot does not. Two write outlets in the web console (the card and the
   screen) are normal for console operations, not an exception.
3. **Permission settings are the exception.** Who holds which role and what each role may do is a screen only, never a
   QuviBot tool, read or write.
4. **A temporary refusal no longer means a screen.** An operation not yet worth leaving to the agent is still a card
   on QuviBot: the person presses every time until it is worth more.

## 3. Why

The person's part in an admin operation is the judgment and the press; the reading that feeds the judgment is where
an agent is better. A screen-first default spent build effort where people do the reading badly, and left QuviBot
without the operation, so the person who wanted to work through it could not.

The card already answered the reason ADR 0134 sent person-responsible work to a screen: the agent never runs it, a
person does, as that person. What changes is only where the press happens.

Permission settings stay apart because they bound QuviBot itself: the tools QuviBot loads follow the roles of the
person it works for (BOT-I13). An operation that changes those roles through QuviBot would let a conversation widen
what the same conversation can reach.

## 4. Consequences

- **`ui_ux.md`** — UX-I20 states the rule. UX-I1 counts a console write's card and screen as one outlet each on one
  core path. UX-I6 rows 1–2 show on QuviBot as a confirmation card instead of on a screen. UX-I7's Why and UX-C1 step 4
  follow. Whether Access Rules and Masking count as permission settings is an open question there.
- Specs whose cards still name a screen as the only outlet of a console operation (for example BOT-I2 for merging and
  closing a Branch) are drift against UX-I20 and are revised one at a time.

## Appendix

### Changelog
- **2026-11-23** — Written.
