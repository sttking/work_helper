# tak43s. One shell does not fix the sidebar's shape — the Chat | Admin switch stays — Decision Record

> Date: 2026-12-04
> Decision: ADR 0119 D5 keeps its decision that the admin part and the chat part are one shell, where what shows splits by
>   role and ownership. Its two shape clauses go: "one sidebar" and "no separate place called the admin screens". How the
>   shell's sidebar presents the chat list and the operating screens list (today a Chat | Admin switch between two lists) is a
>   screen-implementation choice, decided in the code and the screen authoring guide, not by an ADR or a spec.
> Rejected: one rail holding both lists (the shape D5 wrote) — it was built (#8313) from the spec sentence and reverted
>   (#8382) because the switch is the intended screen; leaving D5 as written — the frozen
>   record would keep asserting a sidebar shape the product does not have, and a reviewer reading it as ground truth would
>   open the same fix again
> 영향 도메인: web_quvi
> 관계: ADR [0119](0119-customer-reads-its-own-scope-one-shell.md) D5 의 "한 사이드바"와 "'관리 화면' 이라는 별도 장소를
>   없앤다" 를 대체한다. D5 의 한 셸과 D6 의 순서(floor → 셸)는 유효하다.

## 1. Context

ADR 0119 D5 merged the two shells: the admin part and the chat part "use one shell and one sidebar", items split by role,
and "the admin screens" stop being a separate place. Its reason was structural. Once customers could read their own scope
(D1, D4), two places meant two addresses, two sidebars and two front-end stacks for people looking at the same things, and
two copies of the same screen that would drift.

`web_quvi.md` WQ-C5 carried D5 into the spec, including "one sidebar" and "no separate admin area". The nightly intent
review reads the spec as ground truth. It found the sidebar's [Chat | Admin] switch (two links between the chat list and the
operating screens list) at odds with "one sidebar" and opened #8313, which removed the switch and stood both lists on one
rail. That was reverted by #8382: the switch is the intended screen, and the sentence it was fixed against describes a
screen's shape, which a spec does not decide. The spec cleanup that followed (#8387 and later) cut WQ-C5 down to "same
process, same session, one shell; what shows splits by role and ownership; the chat flag stays independent".

The product and the spec now agree, but the ADR still says "one sidebar".

## 2. Decision

- **Kept from D5**: one shell, meaning one application, one session and one sign-in. What a person sees in it splits by
  role and ownership, and the chat feature flag stays independent. D6's order (the floor first, then the shell) stands.
- **Withdrawn from D5**: "one sidebar" and "no separate place called the admin screens". Whether the chat list and the
  operating screens list stand on one rail, behind a switch, or some other way is a screen shape. Today it is a
  Chat | Admin switch between the two lists.
- Neither an ADR nor a spec decides the sidebar's shape. The code and the screen authoring guide (`/frontend-component`)
  decide it, and a change to it is judged as a screen change, not as drift from intent.

## 3. Why

D5's reason was never about the sidebar. It was about two shells: two stacks and two copies of one screen that drift.
One shell already removes that. With one session and one front end, a switch between two lists inside the shell creates no
second place, no second address scheme and no second copy of any screen. It only decides which list is in front.

Writing the sidebar shape into a decision record had a cost that showed up in practice. A record that names a shape gets
read as a requirement for that shape, and the nightly review turned it into a code change that had to be reverted. The
switch is the screen the product intends (#8382), and a shape decided in the screen code can change with the screen, without
a decision record to overturn.

## 4. Consequences

- **`web_quvi.md`** — WQ-C5 already states only the shell decision ("one shell; what shows splits by role and ownership;
  the chat feature flag stays independent"). No rule changes. Its Why keeps citing ADR 0119 D5 for the shell, which
  remains valid.
- **ADR 0119** — carries a partial supersession banner for D5's shape clauses.

## Appendix

### Changelog
- **2026-12-04** — Written.
