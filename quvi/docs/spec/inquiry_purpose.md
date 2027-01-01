# Inquiry Purpose — Business Intent

> ID prefix: IP
> Related: [`access_shaping.md`](access_shaping.md) (Access Rules read the purpose as a Request Attribute) ·
>   [`auth_and_roles.md`](auth_and_roles.md) (who chooses, who reads) · [`audit_log.md`](audit_log.md) (the choice is also an
>   Audit Log line through the common entrance)

## 1. Purpose / Why

Enterprises must be able to show, for data that was read, **why** the person was looking — beside the Audit Log's
record of who looked. The answer is a purpose picked from a list the customer defines, and a free-text reason, kept
with who asked, when, from where and what they asked. Customers differ in the unit of that answer: some need a purpose
for the whole login, some for every execution (no purpose, no execution), some have the person write the reason
afterwards for the SQL a period collected, and some need it when a result is downloaded or exported as well. A
Universe therefore turns inquiry purpose on and sets when the purpose is declared (IP-I7) and which acts count as
inquiries (IP-I9); a Universe that leaves it off is bound by none of it. Some rules also depend on the purpose: a
marketing inquiry may only see customers who consented to marketing, so quvi-data hands the chosen code to Access Rules, and
a rule like `({{inquiryPurpose}} <> 'MARKETING' OR mkt_agree_yn = 'Y')` filters by it. quvi-data does not judge whether a
purpose is legitimate: like a Request Attribute, it is the person's declaration, and the record is what makes it
accountable.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| on | The Universe takes inquiry purposes: its people's inquiries need one (IP-I1). |
| off | The Universe does not take inquiry purposes; nothing in this domain acts. The default. |
| held | This login has a chosen purpose; every inquiry of the login carries it (IP-I2). |
| not held | This login has not chosen yet; the chat screen asks before anything is sent. |

### Actions

| Action | Meaning |
|---|---|
| choose | A person picks a purpose (and reason) from the Universe's list; one record line is written (IP-I3). |
| hold | Keep the chosen purpose for the rest of the login, on the web side. |
| carry | Put the held purpose on each request to quvi-data as Request Attributes (IP-I4). |
| admit | Let an inquiry run and point it at the choice it was asked under (IP-I1, IP-I3). |
| refuse | Stop an inquiry before it runs, with `INQUIRY_PURPOSE_REQUIRED`. |
| declare | After the fact, a person gives the purpose (and reason) of inquiries already run; one record line is written (IP-I8). |
| record | Append a choice line; never edit or delete it. |
| export | Write the record lines of a period, one line per question, as CSV or XLSX. |

### Other terms

- **inquiry**: an act that reads data under a person's name — an execution of SQL and, when the Universe
  counts them (IP-I9), a download or export of a result.
- **timing**: when a Universe's people give the purpose — *at login*, *at each inquiry* or *after the fact* (IP-I7).
- **undeclared**: an inquiry run under timing *after the fact* that no declaration points at yet.
- **option**: one purpose a Universe offers — a `code` (what Access Rules compare, `[A-Za-z0-9_-]`, up to 50), a `name`
  (what people see) and whether a reason is required, optional or not asked.
- **purpose attribute**: the Request Attribute name the code is carried under, set per Universe; the reason travels
  under the same name followed by `Reason`. Default `inquiryPurpose` / `inquiryPurposeReason`.
- **choice**: one record line — Universe, person, code, the option's name at that moment, reason, channel, client IP,
  time.

## 3. Invariants

#### IP-I1 · In a Universe that is on, a person's inquiry runs only under a purpose from its list
- **Applies to**: the MCP data surface's `ExecuteSql`, checked before it runs; under timing *after the fact* nothing is
  checked here (IP-I7)
- **Evaluation**: first matching row, top to bottom

| # | Condition | admit | refuse |
|---|---|---|---|
| 1 | the asker's Universe is off | yes, under no choice | — |
| 2 | the call is not made for a person (Eval Run, Starter Question check) | yes, under no choice | — |
| 3 | the request carries no value, or more than one value, under the purpose attribute | — | yes |
| 4 | the value is not the code of an option of the list | — | yes |
| 5 | the option requires a reason and none is carried | — | yes |
| 6 | otherwise | yes, under the choice of IP-I3 | — |

- **See**: IP-I4 (where the value comes from) · IP-I5 (reason) · IP-C3 (refusal shape)
- **Why**: a purpose that is only asked on the screen is skipped by every other door; checking at the one place every
  execution passes makes "no inquiry without a purpose" true whatever the channel. Machine-run calls have no person to
  declare a purpose.

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeService#admit` · `McpDataPlaneService#callTool`
- **Tests**: `InquiryPurposeGateTest`
<!-- /generated -->

#### IP-I2 · A purpose is chosen once per login and held for that login
- **When**: a person uses the chat screen in a Universe that is on
- **If all**:
  - the Universe's timing is *at login* (IP-I7)
  - the login holds no purpose
- **Then**: the person is asked to choose before anything is sent, then the choice is held; the person cannot go on
  without choosing — the only other way out is signing out
- **Otherwise**: the person can see the held purpose; choosing again is accepted unless the Universe forbids
  change during a login (allowed by default), and each change is a new choice (IP-I3)
- **Also**: a new login starts not held — nothing carries over from a previous login; when a shell that keeps its session switches the person, the purpose is forgotten with the person's other values.
- **Why**: the audit question is "for what purpose did this person look during this session"; asking per inquiry
  turns a declaration into a reflex, while never asking again across logins lets a purpose outlive the work it
  was declared for.

<!-- generated: spec-links — do not edit -->
- **Code**: `LoginSession`
- **Tests**: none
<!-- /generated -->

#### IP-I3 · Every choice is one appended line, and each inquiry points at the choice it was asked under
- **Applies to**: the choice record and an inquiry's reference to it
- **Rule**: choosing writes a line and nothing edits one; the only deletion is the retention purge (TR-C5), which removes a line older than the period once no remaining turn and no remaining inquiry line points at it; it keeps the option's name as shown at that
  moment, so renaming an option does not rewrite the past. An admitted person's inquiry points at a choice of the same
  person, code and reason made the same day — the latest — and when there is none (the purpose arrived from a caller
  that did not choose on a screen) a line is written for it.
- **Also**: the same-day reuse is for timing *at login* only; under *at each inquiry* every inquiry has its own line.
- **Why**: the record must answer "what did this person look at, and for what" months later; a line that can change
  answers nothing. Reusing the same-day line keeps an API caller that carries its purpose on every request from writing
  one line per inquiry, while a day boundary keeps one line from spanning unrelated work.

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeChoice` · `InquiryPurposeService#admit` · `InquiryPurposeService#choose` · `WorkflowService#recordInquiryPurpose`
- **Tests**: `InquiryPurposeGateTest` · `InquiryPurposeTimingTest`
<!-- /generated -->

#### IP-I4 · The chosen code reaches Access Rules as a Request Attribute under the name the Universe sets
- **Applies to**: every request web_quvi sends to quvi-data for a person whose login holds a purpose, and every call to the MCP
  data surface's `ExecuteSql` or — where the Universe counts outputs as inquiries (IP-I9) — `ExportAnswerItem` that carries
  the `inquiryPurpose` argument
- **Evaluation**: first matching row, top to bottom

| # | Condition | carry |
|---|---|---|
| 1 | the request already carries a Request Attribute whose name folds to the purpose attribute (AS-I3a) | no — the carried value stands, the argument is dropped |
| 2 | the call carries `inquiryPurpose` (`code`, and `reason` if any) and the Universe is on | yes — the code under the purpose attribute, and the reason, if any, under its `Reason` name, for that call only |
| 3 | otherwise | no |

- **Also**: on the data surface the argument is the only door: a standard MCP client cannot put an attribute on its token, and a
  value that changes per call cannot ride on a token fixed at consent (MSF-IA4). The surface declares the argument — the
  `inquiryPurpose` property of that tool, with the Universe's codes — and says what to send in a refused call (IP-C3),
  only in a Universe that is on, and on `ExportAnswerItem` only where outputs are counted; a Universe that is off sees no
  argument, no sentence and no list, and an argument sent to it is ignored. What arrives is judged by IP-I1 as any carried value is.
- **Also**: `ExportAnswerItem` runs nothing, so its argument is kept in the signed address it hands out (MSF-SC9) and is carried
  and judged when that address is read (IP-I9).
- **Also**: the name is the operator's (default `inquiryPurpose`); the product reserves none (AS-I3). Whatever carries
  it, Access Rules read it exactly like any other Request Attribute, so a rule naming it is fail-closed when it is
  absent (AS-I4).
- **Why**: one carrier serves every door — chat, the HTTP fallback, MCP and an upstream system that asks the
  purpose on its own login screen and sends it as an attribute. Adding a second value under a name the upstream
  already sends would make quvi-data drop both (AS-I3a), so the upstream value wins.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#callTool` · `McpInquiryPurposeArgument` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java`
- **Tests**: `InquiryPurposeRidesTheToolArgumentTest` · `McpExportToolsTest`
<!-- /generated -->

#### IP-I5 · Whether a reason is asked follows the chosen option
- **Applies to**: the reason of a choice, from the screen or carried
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | the option does not ask a reason | no reason, whatever was sent |
| 2 | the option requires a reason and the reason is blank | — (refuse) |
| 3 | the reason is longer than 500 characters | — (refuse) |
| 4 | otherwise | the reason, trimmed, or none if blank |

- **Why**: a customer may need a written reason for some purposes only (marketing) and none for routine analysis;
  keeping a reason the option does not ask for would store text nobody agreed to collect.

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeService#choose`
- **Tests**: `InquiryPurposeChoiceFitsItsColumnsTest` · `InquiryPurposeGateTest`
<!-- /generated -->

#### IP-I6 · A Universe is turned on only with at least one option
- **When**: the settings are saved
- **If all**:
  - the Universe is turned on
  - the list has no option
- **Then**: refuse the save
- **Otherwise**: save; codes are unique, at most 30 options
- **Why**: on with nothing to pick closes every inquiry in the Universe and the people affected cannot fix it.

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeService#writePolicy`
- **Tests**: none
<!-- /generated -->

#### IP-I7 · The Universe sets when the purpose is given
- **Applies to**: a Universe that is on; the timing is a setting of the Universe, written with the rest (IP-C1)
- **Evaluation**: first matching row, top to bottom

| # | Condition | choose | declare | refuse |
|---|---|---|---|---|
| 1 | the timing is *after the fact* | never before an inquiry | afterwards, by IP-I8 | never; an inquiry without a purpose runs and is undeclared |
| 2 | the timing is *at each inquiry* | before every inquiry; the choice covers that inquiry only | — | an inquiry without a purpose (IP-I1) |
| 3 | otherwise | once per login, held for the login (IP-I2) | — | an inquiry without a held purpose (IP-I1) |

- **Also**: under *at each inquiry* the line the person just chose is taken by the next inquiry that carries the same
  purpose and reason, if it comes shortly after; an inquiry that finds no such unused line writes its own.
- **Also**: row 3 is the timing *at login*, the default — what a Universe that is on has without choosing another.
- **See**: IP-I1 · IP-I2 · IP-I8 · IP-I9
- **Why**: the audit question is the same for every customer but its unit is the customer's; asking at each inquiry
  turns a declaration into a reflex for those who only need a session-level one, and asking only at login cannot tie a
  reason to one execution. The default is the shape every Universe that is already on has, and a Universe that is off
  stays unbound (IP-I1 row 1).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `InquiryPurposeGateTest` · `InquiryPurposeTimingTest`
<!-- /generated -->

#### IP-I8 · Under *after the fact*, a person declares the purpose of inquiries already run
- **When**: an inquiry ran in a Universe whose timing is *after the fact*
- **If all**:
  - the person who made it declares a purpose (and a reason where IP-I5 asks for one) for it, singly or for several
    at once
- **Then**: declare — one choice line is appended (IP-I3) and each inquiry it covers points at it; the inquiry is no
  longer undeclared
- **Otherwise**: the inquiry stays undeclared and the record shows it as such beside the declared ones
- **Also**: only the person who made an inquiry may declare it; decide: an undeclared inquiry is only listed / is
  flagged once it is older than a period the Universe sets
- **Why**: some customers collect the SQL a period ran and have its author write the reason, so the reason is given
  when the author can tell what the work was for; keeping undeclared inquiries visible is what makes the missing
  reasons accountable instead of silent.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `InquiryPurposeTimingTest`
<!-- /generated -->

#### IP-I9 · Whether a download or export is an inquiry follows the Universe
- **Applies to**: downloading or exporting a result (a result's rows as a file)
- **Evaluation**: first matching row, top to bottom

| # | Condition | admit | refuse | record |
|---|---|---|---|---|
| 1 | the Universe is off, or does not count outputs as inquiries | yes | — | no |
| 2 | the timing is *after the fact* | yes | — | as an undeclared inquiry (IP-I8) |
| 3 | otherwise | yes, under a purpose as IP-I1 rows 3–5 require | yes, with IP-C3's code, when it is missing | as an inquiry under that choice |

- **Also**: a result file opened from a link (a signed link or a notification) has no screen to choose on first, so under a
  timing that needs a purpose it is refused when none is carried.
- **Why**: the moment a result leaves quvi is where an audit most wants a reason, and a record that stops at the query
  cannot show it; a Universe that does not need this is not asked, so counting outputs is a setting, not a rule for
  every customer.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `InquiryPurposeTimingTest` · `McpExportToolsTest`
<!-- /generated -->

## 4. Contracts

#### IP-C1 · Who chooses, who sets, who reads
- **Applies to**: the inquiry purpose surfaces
- **Rule**:

| Surface | Who |
|---|---|
| reading the own Universe's list and choosing (`GET /inquiry-purpose`, `POST /inquiry-purpose/choices`) | everyone, in the Universe they stand in |
| listing and declaring one's own undeclared inquiries (`GET /inquiry-purpose/undeclared`, `POST /inquiry-purpose/declarations`) | everyone, their own only |
| writing the settings (`POST /inquiry-purpose/settings`) | operator |
| reading the settings and the record (`GET /inquiry-purpose/settings`, `/choices`, `/questions`, `/inquiries`, `/undeclared-record`, `/export`) | operator or Auditor, the Universe they stand in |

- **Also**: the operator tools read the record, and only the record, with `ReadInquiryPurposes` (IP-A2), for the same readers and
  the Universe the person stands in.
- **See**: AR-C1 · AR-C5 · IP-A2 · MSF-SC11 (the same reading, choosing and
  declaring for a screen with no other door to quvi-data, through the data surface)
- **Why**: the record is an audit read, so the Auditor reads it; the settings decide who may ask at all, so only those
  who run the Universe change them. Another Universe's record is not visible from this one.

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeController` · `ReadInquiryPurposesHandler`
- **Tests**: `ReadInquiryPurposesHandlerTest`
<!-- /generated -->

#### IP-C2 · The record read and its export
- **Applies to**: the record screen and the export
- **Rule**: newest choice first; the period defaults to the last 30 days; filters are person and purpose. A choice line
  shows its time, person, purpose, reason, channel, client IP, the number of top-level turns asked under it and the
  last one's time, and opens to those turns (time, status, the first 200 characters of the question, a way to their
  trace). The export writes one line per turn, one line per other inquiry (an execution or a download, with its kind) and one line for a choice with nothing under it, up to 5000 choices per file;
  more is refused with a request to narrow the period.
- **Why**: periodic review reads a period at once; one line per question is the shape a reviewer filters in a
  spreadsheet, and a choice with no question still shows that someone declared a purpose.

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeController#export` · `InquiryPurposeService#exportChoices` · `InquiryPurposeService#questions` · `InquiryPurposeService#search`
- **Tests**: `InquiryPurposeExportTest`
<!-- /generated -->

#### IP-C3 · A refused inquiry says that a purpose is needed
- **Applies to**: a refusal by IP-I1
- **Rule**: an inquiry is refused with `INQUIRY_PURPOSE_REQUIRED` (428) and a sentence naming what is missing; the chat
  screen leads the person to choose a purpose. On the MCP data surface the same sentence comes back as a tool error and the
  refused call is an Audit Log line; the refused `ExecuteSql` carries `errorCode`
  `INQUIRY_PURPOSE_REQUIRED` in `structuredContent`, so a screen that draws the call can lead the person to choose. In a Universe
  that is on, the sentence also tells the agent to ask the person which purpose applies and to call again with `inquiryPurpose`
  (IP-I4), and `structuredContent.inquiryPurpose` lists the options — `code`, `name`, whether a reason is `REQUIRED`,
  `OPTIONAL` or `NONE` — and the timing.
- **Why**: the refusal is not a permission failure or a broken request but a step left undone; a distinct code lets
  each surface lead the person to it instead of showing a generic error.

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeService#admit` · `McpDataPlaneService#callTool` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java`
- **Tests**: `ApprovedWriteRefusedByPurposeIsAuditedTest` · `InquiryPurposeRidesTheToolArgumentTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### IP-A1 · The purpose is the one Request Attribute a person writes, and the one quvi-data records
- **Applies to**: AR-I8 (only the deployment's channel sets Request Attributes) and AS-I1 (quvi-data stores none)
- **Rule**: web_quvi adds the purpose the person chose to the attributes it sends, quring to the `inquiryPurpose`
  argument of the calls it makes for the person (IP-I4), and quvi-data keeps it as a choice line (IP-I3). An agent that asks the
  person and passes their answer in the argument is the person's hand, not a second source: the agent is told never to choose
  for them, and the value is judged like any other (IP-I1). No other attribute is writable by the person, and the purpose cannot replace a value the
  deployment's channel sends under the same name.
- **Why**: a purpose is by nature the person's own declaration — there is no IdP claim to take it from — and an audit
  of purposes needs the purpose kept. Everything else that fills a permission condition keeps the stronger rule.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### IP-A2 · The settings are on the Settings screen only; the operator tools read the record and nothing else
- **Applies to**: UX-I20 (every console operation is on the operator tools), for the inquiry purpose settings and the record
- **Rule**: the settings are written on the Settings screen's Chat UI tab, with the other settings of what the chat
  screen asks of people (IP-C1). The operator tools have no setting area for them. They read the record of choices, the inquiries
  under them and the undeclared inquiries with the one read tool `ReadInquiryPurposes`, which changes nothing.
- **Why**: the inquiry purpose customizes what the chat screen asks people; it is not curation work the agent does, so
  as an area it would add a name the agent never has to choose (UX-I5). The record is an audit read with no other
  door once the record screen is gone, and what the screen listed an agent can list.

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeController#writeSettings` · `ReadInquiryPurposesHandler`
- **Tests**: `InquiryPurposeIsNotASettingAreaTest` · `ReadInquiryPurposesHandlerTest`
<!-- /generated -->

## 6. Out of scope

- **Whether a declared purpose is legitimate.** quvi-data records it; judging it is the customer's review.
- **What a purpose permits.** That is Access Rules reading the purpose attribute (`access_shaping.md`).
- **Detecting personal data in the reason text.** The reason is stored as written.
- **Tamper-proofing of the record.** Not provided here, as for the Audit Log (`audit_log.md` §6). Retention follows the
  conversation's (TR-C5); the Audit Log's own retention setting (`audit_log.md` AU-C10) does not reach this record.
- **Asking the purpose on an upstream system's own screen.** The upstream sends it as an attribute (IP-I4 row 1).

## Appendix

### Open questions

- **IP-I1 — which other execution surfaces are inquiries?** Re-running stored SQL, result pages and report refresh
  do not check the purpose today; Access Rules that name the purpose attribute still apply on them because the
  attribute is carried. `decide: every execution surface / ExecuteSql only / a Universe setting`.
- **IP-I8 — when is an undeclared inquiry flagged?** See the `decide:` cell of the card.
- **IP-I9 — what is one download or export?** A file of one result, or each page of it; whether an export of several
  results is one inquiry or one per result. `decide: one per file / one per result`.
