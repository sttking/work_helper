# y6cu4n. An agent uses the screen, mouse and keyboard of a PC, and options close what is not wanted — Decision Record

> Date: 2026-12-31
> Decision: the desktop app lets a conversation's agent do what a computer-using agent generally can — see a screen or a window, move,
>   click, drag, scroll, type and press keys. The person grants the three in the frame of ADR t4w8pc; a deployment leaves all of it open or
>   closes a kind, clicking, or windows. The person's hand on the mouse or keyboard stops it at once.
> Rejected: pointing without clicking — it leaves the work to the person; an approval before each act — slower than the person's own hand,
>   and soon pressed unread; a separate program beside the app — a second sign-in, a second update and other tools than the agents have; a
>   tool for each orchestrator — three behaviours to keep alike; a switch and a list of its own for this feature — two places to allow and
>   to take back.
> 영향 도메인: pc_use, app_shell

## 1. Context

Agents reached a PC's files (ADR ev2e05), its camera (ADR t4w8pc) and quring's own screen, but no other program. Two trials beside the app
showed that pointing and pressing by words works and that the person's movement can stop it within a hundredth of a second or two.

## 2. Decision

1. **Two tools for every orchestrator**, over the PC calls that are there already: one looks, one acts and answers with what came of it.
2. **Asked once in the shared window**, for the screen, the mouse and the keyboard together where the work needs them.
3. **What a deployment narrows is judged on the PC** — clicking, and windows by program or title — and set beside the switches.
4. **Three things are no option**: the person's hand stops it, the app's own windows are not pressed, and a secret being typed is not seen.
5. **A helper of its own** takes the pictures and makes the input. It runs for one call and ends, so nothing listens to the mouse between.

## 3. Why

- **The approvals of everything else stand in the app's windows.** An agent that could press them would hold every other permission too.
- **A mark on the input tells the helper's own from the person's.** Without it the agent would stop itself, or not be stopped.
- **Steps in one call** save a round of the model each, and a picture after them saves another.

## 4. Consequences

- **`pc_use.md`** — PCU-I8–PCU-I10, PCU-C6, PCU-A3, PCU-A4. A file that is blocked for the file tools can be seen in a window (PCU-A4).
- **`app_shell.md`** — SHL-C11 names the two kinds.
- **A turn stopped on another device** is told to the app, which it was not before; for these calls only.
- **Not measured yet**: a real Windows PC with several screens at different scales, and how often a model presses the wrong place.

## Appendix

### Changelog
- **2026-12-31** — Written.
