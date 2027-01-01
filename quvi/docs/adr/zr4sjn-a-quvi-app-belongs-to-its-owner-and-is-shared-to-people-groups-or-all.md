# zr4sjn. A Quvi App belongs to its owner and is shared to people, Groups or everyone — quring has no Universe — Decision Record

> Date: 2026-12-20
> Decision: a person's Quvi App has one owning unit, the owner's account, and no Universe. Its visibility is PERSONAL, USERS (accounts the owner picked), GROUPS (members of the Groups the owner picked) or ALL (every usable account of the deployment); only an operator shares to ALL or picks a Group the operator is not in. The star, the pins and the recent rows are per person. Which data an app's call reads is the server's to decide from the person calling; quring names no Universe for an app, and a recipient who has none on the data side gets that server's own refusal.
> Rejected: keeping (owner, Universe) as the app's owning unit with UNIVERSE as its widest share — it makes quring depend on a concept of one registered server, refuses a save to an account that stands in no Universe, and ties a shared screen to the data it happens to read; sharing to the Groups' Universes instead of to Groups — it keeps the Universe on the app by the back door; one star per Universe — a person who stands in several Universes would land on a different screen depending on which they chose, though the star is a choice of screen, not of data.
> 영향 도메인: quvi_app

## 1. Context

A person's Quvi App was born as a report's successor and took the report's rules whole: its owning unit was (owner, Universe), its visibility PERSONAL, USERS or UNIVERSE, one star per person and Universe, and the pin and recent rows kept per Universe (ADR f4tbx8, `quvi_app.md`). That was right while a report lived on the data side, where a Universe is the unit of data, Semantic Layer and Access Rules.

quring is not the data side. It is delivered to customers as a solution, and the data side is one MCP server registered on it among others — an organization's own business-system server is another. A Universe is that server's unit: the server reads who is calling and decides which Universe the person stands in. Only a call to that server needs one. A screen a person saves, shares and stars on quring, and every other thing quring does that calls no data server, has no use for it. Yet the app carried it: an account that stands in no Universe could not save an app, and a shared screen was reachable only by those standing where its owner stood, whatever data it read.

## 2. Decision

- **Ownership.** An app's owning unit is the owner's account alone. Saving an app asks nothing of the account but that it is usable.
- **Visibility.** PERSONAL (owner only), USERS (the usable accounts the owner picked, of any Group), GROUPS (the members of the Groups the owner picked; a person in several reads it if any one has them), ALL (every usable account of the deployment — one deployment is one company). UNIVERSE is gone.
- **Who may pick.** The owner picks only Groups the owner is a member of; an operator, the roles that could share to a whole Universe, picks any Group and alone shares to ALL, in place and with the owner named when the app is another person's PERSONAL one. Deleting a Group takes it from every list; a GROUPS app left with an empty list returns to PERSONAL, as an emptied USERS list does.
- **Per person.** The star, the pins and the recent rows belong to the person, not to a Universe.
- **Data calls.** An app calls tools as the person who has it open, as before. What data a call reads is the called server's business; quring passes its refusal on as it is.
- **A moved report.** The app a report becomes belongs to its owner alone. A report in front of a whole Universe goes to GROUPS of the Groups linked to that Universe — the same people and no more — and stays PERSONAL, saying so, when no Group is linked.

## 3. Why

A Universe is the data side's unit, and quring knows the data side only as an MCP server it calls under the person's name. An app owned by (owner, Universe) made quring depend on that server's concept, so a customer's other servers, or a deployment whose people had no Universe yet, got an app list that only partly worked. Owning the app by the person and sharing it by what quring itself knows — accounts, the Groups it keeps, the deployment — removes the dependency and costs the apps no sharing: the Groups already gather people the way a team shares, many to many, and ALL is the old whole-Universe width on a deployment that is one company.

The width keeps its reason. An operator alone opens ALL because a list in front of everyone becomes the sum of personal notes if anyone may push to it (CR-I26); an owner picks only Groups they belong to because a Group list is the owner's way to reach colleagues, not to aim a screen at a department they are not in.

The star and the pins are a person's choice of screens. A person who stands in several Universes, or none, should land on the same app after sign-in.

## 4. Consequences

- **`quvi_app.md`** — the vocabulary (States, Owner, Starred app), QAP-I10 (owning unit, deleted account, deleted Group), QAP-I11 (the sharing table), QAP-I12 (a shared app's Data Endpoints follow the width the data surface has for them), QAP-C5 and QAP-C7 (star, pins and recent rows per person), QAP-C11, QAP-C13 and QAP-C16 (a moved report), QAP-C18 and QAP-I14.
- **Open and left as they are.** The data side's Data Endpoints keep their own widths and know no Group; what happens to them when an app is shared to GROUPS, how far an operator's seat reaches over other people's apps, and which Groups a Universe Admin may pick from are in `quvi_app.md`'s open questions.
- **In tension with the same principle, and decided elsewhere.** ADR ac4mzq links a Group to Universes (`quring_identity.md` PID-I27, PID-I33) and makes each conversation choose a Universe of the person's. Both put a Universe into what quring does, and neither is changed here: a move of a report uses the link once, to carry an audience, and nothing else of an app depends on it. Whether the link and the conversation's Universe stay is a separate decision.

## Appendix

### Changelog
- **2026-12-20** — Written.
