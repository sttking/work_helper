# ev2e05. A person grants the folders an agent uses on their PC as the work needs them — Decision Record

> Date: 2026-12-28
> Decision: nothing on a PC is open to an agent at first. When a piece of work needs files, the app offers places it picked on
>   the PC and the person grants one, by default with what is under it, for reading, for that conversation. The PC looks through
>   each file and asks before one that looks sensitive leaves, and asks once a folder for files whose text it cannot read. Both
>   hold from the first day the feature is turned on. What was blocked stays blocked inside a grant.
> Rejected: everything open except what is blocked (ADR c7gngq) — people do not know beforehand which folders are sensitive, so
>   the list has holes; a grant for one piece of work — nobody can say when it is over, so each further question asks again; a
>   standing grant by default — it is forgotten; the agent picks the folder from a list of names — the names leave the PC before
>   anyone agreed; the system's folder dialog alone — it has no room for why a folder is offered and what a grant gives; asking
>   for every file — the answer becomes a reflex; reading scans unasked — identity cards and bankbooks are mostly scans; turning
>   on grants first and the look later — what is known only once opened would go out meanwhile.
> 관계: ADR c7gngq를 일부 대체한다 (§2 (1), §3의 드라이브 아래 폴더 목록).
> 영향 도메인: pc_files

## 1. Context

ADR c7gngq let an agent use whatever a person had not blocked. Before it was turned on, people were asked whether they could tell
by folder which of their files an agent may see. They could not say, and often know it only once a file is open. A list of what
to block then protects least where it matters most.

## 2. Decision

1. **A person grants a place in the app's window, when work needs it.** The start values are: with what is under it, for reading,
   for the conversation. A deployment may set others.
2. **The app picks what to offer, on the PC.** The agent sends words to look for; it learns the place that was granted and nothing
   of what was offered.
3. **The PC looks through a file before it leaves**: its name, its label, its marks, and forms such as a resident registration
   number. What is marked is asked, several files in one window. Files whose text cannot be read are asked once a folder.
4. **The three lists of blocked places stay** as the floor under every grant. The person's own list may stay empty.
5. **The look is on whenever the feature is.** The feature itself stays off until a deployment turns it on.

## 3. Why

- **Picking is granting.** On macOS a folder chosen in the open panel is what the app may use, with what is under it. Phones do the
  same with chosen photographs. A person points at what they mean and learns no rules.
- **The hold fits better.** Windows' process isolation opens only what it is given. With grants, the helper that reads is given only
  the granted places, so a mistake in the app's judgement no longer has the whole PC behind it.
- **Asking by content has no model to follow.** No official document of an agent was found that looks into a file and asks for that
  one file. The nearest are Microsoft Purview's policies on a PC, which stop a person who sends out a file with personal data and
  let them go on with a reason, and Claude Code's rules, which ask by path. So the words and numbers are first values, measured
  with made-up papers before the feature is turned on.
- **The look is not a wall.** It misses a sensitive text that bears no mark (PCF-A5). It stands behind the narrow grant, not in its
  place.
- **Masking numbers instead of asking was put off.** It sends only a file's text, so a spreadsheet loses its form and a change
  cannot be saved back.

## 4. Consequences

- **`pc_files.md`** — PCF-I1 is gone. New: PCF-I18–PCF-I21 (what is granted), PCF-A5. Changed: PCF-I2, PCF-I4, PCF-I6, PCF-I7,
  PCF-I8, PCF-I9, PCF-I17, PCF-C1, PCF-C2, PCF-C4, PCF-C5, PCF-C6, PCF-A3.
- **An app that knows no grants finds and reads nothing**, so a server with grants waits for the next version of the app.

- **Not measured yet**: how often the right folder is among the three offered, and how often the look misses or asks in vain.

## Appendix

### Changelog
- **2026-12-28** — Written.
