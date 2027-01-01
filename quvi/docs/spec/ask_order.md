# Ask Order — Business Intent

> ID prefix: ASK
> Related: `quring_identity.md` (PID-I16 — the Permission that gates writing) · `orchestrator_adapter.md` (AGH-I35 — settings changed in conversation) · `messages.md` (MSG-I23 — messages an agent sends for a person) · `audit_log.md` (AU-C11) · `ui_glossary.md`

## 1. Purpose / Why

Work often has a known order of people to turn to: the one who decides, and who is next when they do not answer. An Ask Order writes that order down once for a kind of work, so an agent that needs a person's answer knows whom to ask, in which order, and how long to wait for each. The product owns how the order is kept and who may write it. Whom to ask and how long to wait belong to the work, so a person says them and the product never supplies them.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| saved | The Ask Order stands, whole, as a person approved it. |
| open | An ask whose answer is still taken. |
| unanswered | An open ask whose every step was asked and whose last wait is over. Its answer is still taken. |
| deciding | An ask whose decision one person pressed and the server has not answered yet. No other answer is taken and it does not move on. |
| unsure | An ask that ended with a decision sent to a server that never said whether it took it. |
| answered | An ask that ended with one person's answer. |
| withdrawn | An ask that ended without an answer because the asker or the end of its Ask Order took it back. |
| nobody | An ask that ended because no step had anyone who could be asked. |

### Actions

| Action | Meaning |
|---|---|
| save | Write an Ask Order, new or changed, as a whole. |
| delete | Remove an Ask Order and its steps. |
| refuse | Answer without changing anything. |
| ask | Put the question before a person, once. |
| skip | Leave a person of a step unasked, recording why. |
| move on | Go to the next step. The people already asked can still answer. |
| end | Close an ask, so nobody is asked further and no answer is taken. |
| record | Write one Audit Log line. |

### Other terms

- **Step**: one turn of the order: the people asked together, or one Group whose members are asked together.
- **Wait**: how long after a step is asked the next step is asked too.
- **Count**: what a step's wait is measured in: working hours only, or day and night.
- **Working hours**: the days of the week and the hours of those days, in one time zone, that an Ask Order counts as working time.
- **Holiday**: a day the whole company is off. The holidays are one list for the deployment, empty until a person fills it.
- **Away**: a person being off for the stretches of days they said, first and last day included.
- **Limit**: how many asks of an Ask Order may be under way at a time, or how many times it may ask one person in 24 hours.
- **Asker**: the person whose agent asks.
- **Pass**: a person asked saying that it is not theirs to decide.
- **Question**: an ask that wants to learn something. Its answer is words.
- **Decision**: an ask whose answer is itself a change: a tool of an MCP Server, called by the person asked.
- **Askers**: whose agents may ask by the Ask Order: everyone's, or those of one Group's members.

## 3. Invariants

#### ASK-I1 · What differs by work has no default
- **Applies to**: saving an Ask Order
- **If any**:
  - its name, its description, its askers or its steps are not given
  - a step names nobody
  - a step's wait or a step's count is not given
  - a step counts working hours only **and** the working days, their start or their end are not given
- **Then**: refuse, naming everything that is not given, so the agent asks the person
- **Otherwise**: save
- **Also**: the time zone of the working hours, when not given, is the person's own, and the confirmation card shows it.
- **See**: ASK-I2 · AGH-I35
- **Why**: how long an answer can wait depends on the work, and only the person who makes the order knows it. A value the product filled in would be taken for one somebody chose. A time zone says where people are, not how the work goes.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/AskOrders.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I2 · Approving the Ask Order approves its asks
- **Applies to**: the confirmation card that saves an Ask Order (AGH-I35)
- **Rule**: the card shows every person or Group of every step, each step's wait and count, the askers, the working hours, the tools a decision may use and the limits, and what of these a change leaves as it is too, and says that agents then ask these people in this order with no press at each ask. An agent chooses an Ask Order by name; it never chooses or changes whom it asks.
- **See**: AGH-I35 · MSG-I23
- **Why**: work that starts at night or by a trigger would stop at a press nobody is there to make. One approval stands for all the asks only if the person who gave it saw whom it reaches. A message to a person outside an Ask Order still needs a press each time.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/AskOrdersArea.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I3 · Only the Permission's holders read and write Ask Orders
- **Applies to**: reading, saving and deleting Ask Orders
- **Evaluation**: first matching row, top to bottom

| # | Condition | Refuse | Record |
|---|---|---|---|
| 1 | the person does not hold `quring.ask-order.manage` (PID-I16) | yes | yes — the refusal |
| 2 | reading | no | no |
| 3 | otherwise | no, unless ASK-I1, ASK-I4 or ASK-I5 refuses | yes for each save and deletion: who, which Ask Order and what kind of change — never the names in it |

- **See**: PID-I15 · PID-I16 · AU-C11
- **Why**: being named in an Ask Order means receiving questions for others' work, so naming people is opened only to those the customer trusts with it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/AskOrderPermissions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/askorder/AskOrders.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I4 · Two changes of one Ask Order never mix
- **Applies to**: saving a change of an Ask Order, and deleting it
- **Rule**: a change is saved whole, and only when the Ask Order is still the one it was made from: a change made through a confirmation card starts from what was read before the card went up, and a deletion is held to the same. Of two changes made from the same one, the first is saved and the second is refused and changes nothing. An Ask Order that holds a value this version does not know is not changed (DL-I23).
- **See**: DL-I23
- **Why**: steps written by two people into one order would make an order neither of them approved.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/AskOrders.java` · `quvi-agent/src/main/java/com/daquv/quviagent/askorder/QuringAskOrderRepository.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I5 · Who can stand in an Ask Order
- **Applies to**: saving an Ask Order
- **If any**:
  - a named person has no usable account (PID-I4)
  - a person is named twice in it
  - a step names both people **and** a Group
  - a Group it names does not exist
  - no Group reaches the Universe it names
  - another Ask Order has its name, letter case ignored
  - a limit is given that is less than 1
  - it names a tool of an MCP Server that is not registered or is not called with the calling person's own credential (ASK-I12), or the same tool twice
- **Then**: refuse, saying which
- **Otherwise**: save
- **Also**: an account that stops being usable, or a Group deleted later, leaves the Ask Order as it is; reading it shows that nobody there can be asked. An Ask Order whose askers are a deleted Group is open to nobody.
- **See**: PID-I4
- **Why**: a mistyped name would be found out only when an answer is needed and nobody is asked. Taking people out of an order on their own would change what a person approved.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/AskOrders.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I6 · An ask moves on by its steps' waits, and each step is asked once
- **Applies to**: an open ask
- **Rule**: an ask starts at the first step. When a step's wait is over, or everyone asked in it has passed or was turned away by the server of the decision (ASK-I13), the ask moves on. It follows the steps, the waits and the working hours the Ask Order had when the ask started. A person is asked at most once in an ask, whatever steps they stand in. A Group's members are those at the moment its step is asked. After the last step the ask is unanswered and stays open.
- **See**: ASK-I7 · ASK-I8 · ASK-I9
- **Why**: someone who answers late still knows the answer, so nothing is taken from them by moving on. Following a changed order midway would ask people in an order nobody approved.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/AskSweeper.java` · `quvi-agent/src/main/java/com/daquv/quviagent/askorder/Asks.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I7 · How a wait is counted
- **Applies to**: a step's wait, and when the step is asked
- **Evaluation**: first matching row, top to bottom

| # | Condition | ask | move on |
|---|---|---|---|
| 1 | the step counts working hours only, and it is outside the Ask Order's working hours **or** a holiday | when working hours next begin | — |
| 2 | the step counts working hours only | at once | when that much working time has passed |
| 3 | otherwise | at once | when that much time has passed, nights and days off included |

- **Also**: a holiday is a day in the time zone of the working hours, and no working time passes in it. Changing the holidays leaves a wait that runs already as it is. Working hours are wall-clock hours in their time zone, so a change of the clocks moves neither their start nor their end.
- **See**: ASK-I1
- **Why**: a wait that ran through the night would pass a person over before they came to work.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/WorkClock.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I8 · Who is skipped
- **Applies to**: each person of a step, when the step is asked
- **Evaluation**: first matching row, top to bottom

| # | Condition | skip | ask |
|---|---|---|---|
| 1 | the person is the asker | yes | no |
| 2 | the person has no usable account (PID-I4) | yes | no |
| 3 | the Ask Order is for one Universe and the person does not reach it | yes | no |
| 4 | the person is away that day | yes | no |
| 5 | the Ask Order has a limit for one person and asked them that many times in the last 24 hours (ASK-I14) | yes | no |
| 6 | otherwise | no | yes |

- **Also**: someone already asked stays asked, and is waited for, when they are away later. A person says their own days away in conversation, behind a confirmation card (AGH-I35). The days are counted in the time zone given with them, else in the one the person chose, else in the product's. A step with nobody left to ask is not waited for. When no step has anyone who can be asked, an ask is refused before it starts, and one already started ends as nobody.
- **See**: ASK-I5 · PID-I4
- **Why**: waiting for a person who cannot answer only makes the asker wait.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/Asks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/AwayDays.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I9 · One answer ends an ask, and only from someone who may give it now
- **Applies to**: answering an ask
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | end |
|---|---|---|---|
| 1 | the person was not asked in this ask **or** passed | yes | no |
| 2 | the person would be skipped now by row 1, 2 or 3 of ASK-I8 **or** the Ask Order no longer names them or a Group of theirs | yes | no |
| 3 | the ask has ended | yes, naming who answered | no |
| 4 | otherwise | no | yes, as answered |

- **Also**: of answers given at the same moment one is taken, whichever instance each reached, and the answer kept is the taken one's. Deleting an Ask Order ends its open asks as withdrawn. Only the asker, from the conversation that asked, withdraws an ask. While an ask is open, asking the same Ask Order about the same subject returns that ask.
- **See**: ASK-I8 · PID-I4
- **Why**: two answers taken would leave the asker choosing between people. Whoever was taken off the order since then has no say in it any more.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/Asks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/askorder/QuringAskRepository.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I10 · Only the person asked answers, on the card
- **Applies to**: every answer to an ask
- **Rule**: an ask stands before each person asked as a card in a conversation opened for them, and in their default chat where that is on. The answer comes only from that person's own press on it. No agent answers it, their default chat included; words said in the conversation or to the default chat are not an answer; and no setting changes this. The card names whose agent asks, why, and who was asked before, and offers to say that it is not theirs to decide.
- **Also**: opening the conversation runs no model. The person is called once, by the card. What the card says is not an open question of the conversation (AGH-I11).
- **See**: SBS-I8 · SBS-C7 · ASK-I9 · CVL-I15
- **Why**: the asker takes the answer for a colleague's. An answer their agent guessed would be a decision nobody made.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/AskCards.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I11 · An agent asks by name, with words only, and is told what came of it
- **Applies to**: asking, listing and withdrawing by the built-in tool `AskInOrder`
- **Rule**: the tool is there only where an Ask Order can be used. The agent names one and gives a question, a reason with what it has looked up, and answers to pick from, or, for a decision, one of the tools the Ask Order allows and its arguments; it does not name people, steps or times. No confirmation is asked. A table or a code block is refused. The conversation that asked waits (SWT-I9) and is told, as data, once each: that it was answered, that a decision was sent and whether it was taken is not known, that nobody could be asked, that everyone was asked and nobody has answered. After the last of these a late answer is still told.
- **Also**: an ask that cannot be waited for is not made. When the conversation that asked is gone, its open asks are withdrawn. When an ask is over without an answer from a person, the conversation opened for them is finished. An answer that comes before the silence is told is told as the answer, and the silence is not. A conversation waits once for one ask, also when it asks the same again after the silence was told. The conversation that asked is not shown to the people asked, nor theirs to the asker.
- **See**: ASK-I5 · ASK-I6 · SWT-I7 · CNM-I19
- **Why**: a person approved whom to ask when they made the Ask Order, so asking again each time would stop work that runs at night. The people asked may not be allowed to see what the asker sees, and the server cannot tell a figure in a sentence; what it can tell, it refuses.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/AskInOrderTool.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I12 · A decision is made with the rights and under the name of the person asked
- **Applies to**: an ask that is a decision
- **Rule**: opening the card calls the tool as the person asked, with their own grant for that server; the asker's rights are never used. A server registered to be called with a credential the deployment shares, or with none, is not called for a decision. What the server then asks is the card, in the server's words. A server that is not known to ask before it writes is not called until the person has pressed quring's own card, which shows the tool and every argument as QAP-I5 says. The press goes to the server as that person's. The tool must be one the Ask Order names, when asked and again when opened.
- **Also**: the conversation that asked is told what the person pressed and filled in, not what the server answered them. Rejecting on the card is an answer too.
- **See**: ASK-I9 · ASK-I10 · ASK-I13 · QRG-I4 · PID-I36 · AGH-I35
- **Why**: a decision carried out with the asker's rights would let an agent do through a colleague what neither may do. What the server showed the person may be more than the asker may see. A server called with a shared credential cannot tell who pressed, so it cannot judge whether they may.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/AskDecisions.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I13 · A press is sent once, and what comes back decides what becomes of the ask
- **Applies to**: an ask that is a decision, from the moment its card is opened
- **Evaluation**: first matching row, top to bottom, by what comes back

| # | Condition | end | move on |
|---|---|---|---|
| 1 | the person has not connected the server | no; the card shows the link to connect, and opening it again goes on | no |
| 2 | on opening, the server refuses the person **or** has nothing for them to decide | no; the card says why and stands on | yes, once nobody else of the step is waited for (ASK-I6) |
| 3 | after the press, the server refuses **or** asks again | no; the ask is open again and the card shows what the server said | no |
| 4 | after the press, no answer comes back | yes, as unsure | no |
| 5 | otherwise | yes, as answered | no |

- **Also**: while the press is on its way the ask is deciding. A decision whose sending was cut off is never sent again, and ends as unsure.
- **See**: ASK-I6 · ASK-I12
- **Why**: sending again what may already have been done would do it twice.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/Asks.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/AskDecisions.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I14 · An Ask Order asks without a limit until a person sets one
- **Applies to**: asking by an Ask Order
- **Rule**: with no limit, any number of asks run and a person is asked any number of times. With a limit of asks at a time, one more is refused while that many are under way, and the agent is told so. An ask is under way until it ends or is unanswered. With a limit for one person, that person is skipped (ASK-I8). Limits count by Ask Order, and a changed limit holds from the next ask or step.
- **Also**: two asks started at the same moment never pass the limit of asks at a time. Asks that move on at the same moment may ask one person once more than their limit.
- **See**: ASK-I8 · ASK-I9
- **Why**: how many questions are too many depends on the work, and a limit nobody chose would leave a question unasked for no reason they know. An unanswered ask stays open for a late answer, and counting it would close the Ask Order for good.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/askorder/AskOrders.java` · `quvi-agent/src/main/java/com/daquv/quviagent/askorder/Asks.java`
- **Tests**: none
<!-- /generated -->

#### ASK-I15 · Holidays are what a person said they are
- **Applies to**: reading, adding and deleting holidays
- **Rule**: a System Admin or a holder of `quring.ask-order.manage` reads and changes them, in conversation behind a confirmation card that shows each day. The product ships none and an agent does not fill them in on its own.
- **See**: ASK-I3 · ASK-I7 · AGH-I35
- **Why**: public holidays differ by country and a company adds its own. A day wrongly taken for a holiday would hold a question back a whole day without anybody seeing why.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/HolidaysArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/askorder/Holidays.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

None.

## 5. Intended asymmetries

None.

## 6. Out of scope

- **Which people a server lets decide**: the server's own rule. An Ask Order only says whom to turn to first.
- **Votes, approval by everyone, and gathering opinions**: the first answer of a step is the answer.
- **Approving or declining by itself when nobody answers**: silence is never an answer.
- **Who may do what the answer decides**: the rules of what is decided.
- **A company's calendar or personnel system**: whether a person is away is not read from one.
