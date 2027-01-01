# npognn. The Decision Training screen only reads; QuviBot writes the Training Set and runs training — Decision Record

> Date: 2026-12-04
> Decision: Every write to Training Examples, Training Runs and Decision Heads goes through QuviBot's tools and
>   confirmation cards. The Decision Training screen on the Pipeline screen shows the Training Set, Training Runs and
>   Decision Heads and writes nothing. A Training Example is no longer written by hand, and an example's decision input
>   is no longer edited.
> Rejected: keeping the screen as a second write outlet beside QuviBot — a person cannot keep the loop of shaping a
>   Training Set, running it and judging the result going by hand, and two outlets split the rules of one write;
>   a confirmation card for writing an example by hand — an input a person types is not the one serving rendered.
> 영향 도메인: decision

## 1. Context

- The screen and QuviBot both wrote the Training Set: importing turns and Test Cases, sampling served picks, writing
  an example by hand, answering, excluding and removing examples, starting a Training Run, applying and deleting a
  head. Writing by hand and editing an example's decision input were on the screen only; whether QuviBot should offer
  them was an open question of the spec.
- Training a head well is a loop: choose what goes into the Training Set, run it, read the evaluation (cross-validated
  and served accuracy, a Threshold table), find what more data would fix, and run again. People did not run that loop
  from the screen; QuviBot already had every tool for it except writing by hand.
- Which examples come in decides the served accuracy as well (#8866): an import of turns picked for a reason skews it.
  With two outlets, the rule about which import is fit for measuring had to hold in both.

## 2. Decision

- The screen reads only. It keeps the Training Set list, an example's decision input (with the earlier exchanges a
  Training Run draws it after), Training Runs and their evaluation, and the node's Decision Heads with their served
  accuracy. It has no import, sample, answer, exclude, remove, run, apply or delete control, and quvi offers it no
  write path.
- QuviBot is the only outlet for those writes. Picking an answer, applying a head and deleting a head stay a
  person's press on a confirmation card.
- A Training Example is not written by hand and its decision input is not edited, anywhere. Examples come from turns,
  Test Cases or served picks. Examples written by hand earlier stay as they are.
- The node's wiring on the Pipeline screen (the decision method, the head, the Threshold) is not part of this
  decision and keeps its own outlet.

## 3. Why

- The work is reading thousands of rows and deciding what to change; an agent reads that and a screen only dumps it
  (UX-I20). The person's part is the judgment, which the cards keep.
- One outlet per write keeps one set of rules: which import is fit to measure a head, what a write by condition must
  read first.
- An example's decision input must be the text serving rendered (DN-I7). A hand-written or edited input trains the
  head on a prompt it is never asked, so dropping it removes a source of mismatch rather than a capability.

## 4. Consequences

- **`decision.md`** — DN-C4: row 4 offers nothing; the screen beside QuviBot only reads; the open question about
  writing an example by hand on QuviBot is closed. DN-I3 and DN-I19 speak of the screen that shows an example rather
  than the one where an answer is picked.

## Appendix

### Changelog
- **2026-12-04** — Written.
