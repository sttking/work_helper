# 9rtxtt. The tool count is a cost — one screen, one read tool and one write tool — Decision Record

> ⚠️ **Partially superseded by ADR [n98w15](n98w15-semantic-layer-file-import-and-export-stay-on-the-screen.md)** (2026-12-05) — §2.2: the table import's call without tables lists Physical Tables, a read inside a write tool, its gates judged per call. §2.2 stands for every other tool, and §2.1 and §2.3 stand.

> ⚠️ **Partially superseded by ADR [fhzxrx](fhzxrx-setting-tools-are-one-pair-per-sidebar-bundle-and-pipelines-have-their-own.md)** (2026-12-12) — §2.3: a setting area is a whole screen on the pair of its sidebar bundle (`ReadResources`/`EditResources`, `ReadQuFeed`/`EditQuFeed`), and Pipelines are their own pair. §2.1 and §2.2 stand.

> Date: 2026-12-04
> Decision: The number of agent tools is a criterion. A capability joins the tool that already reaches its screen — a
>   read as a `view`, a write as an `op` — and a screen gets at most one read tool and one write tool. A setting
>   screen's records and buttons belong to its `GetSettings`/`EditSettings` area, not to tools of their own.
> Rejected: splitting tools by question, input and result with their count no criterion (UX-I5 as written before,
>   ADR pcz014 §2.3) — Deferred loading kept each extra tool to one name line, but the agent still chooses among every
>   name, and putting every screen operation on QuviBot under that rule added 60 tools in one evening (100 → 160),
>   up to seven on one screen beside its setting area, with descriptions pointing at each other to say which holds what.
> Relation: partially supersedes ADR pcz014 (§2.3).
> 영향 도메인: ui_ux, quvibot

## 1. Context

ADR pcz014 put every console screen operation on QuviBot and split its tools by UX-I5: operations sharing a question,
input and result share a tool, any other gets its own, and the count does not matter because a Deferred tool costs one
name line. Building it, each screen's records and buttons became tools beside the setting area that already reached
the same screen — the Notifications screen's recent sends beside its seven areas, Drift Watch's read, run and ignore
beside its area, Query Guard's read and operation tools whose descriptions had to say the threshold lives in
`GetSettings` instead. Branch lifecycle alone became twelve card tools, and Document Query seven.

## 2. Decision

1. **The tool count is a criterion.** Each new tool pays it; a capability that an existing tool's `view` or `op` can
   hold joins that tool.
2. **One screen, one read tool and one write tool.** Read and write stay separate tools so that wiring and gates treat
   writes on their own.
3. **A setting area is a whole screen.** `GetSettings` reads its settings and, by `view`, the records it shows;
   `EditSettings` raises the card for a row change or, by `op`, one of its buttons.

## 3. Why

The cost of a tool is not its tokens but the choice it adds: two tools that reach the same screen are where the agent
chooses wrong most, and the weaker models deployments run choose worse. Splitting by question made that the common
case, because almost every screen read or button answers a slightly different question. A per-screen pair with the
area or op as an argument keeps the choice at the screen, which is the unit the person names, and grows by arguments
the server validates rather than by names the agent must tell apart.

## 4. Consequences

- **`ui_ux.md`** — UX-I5 counts tools: a capability joins the tool that reaches its screen. UX-C2 keeps deferral on its
  own reason. The tools written before this (Semantic Layer item edits, Branch and Pull Request tools) are an open
  question.
- **`quvibot.md`** — BOT-C43: an area is one screen, its records read by `view` and its buttons run by `op`.

## Appendix

### Changelog
- **2026-12-04** — Written.
