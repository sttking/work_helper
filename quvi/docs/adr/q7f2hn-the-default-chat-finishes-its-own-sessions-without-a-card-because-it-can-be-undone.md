# q7f2hn. The default chat finishes its own sessions without a card, because it can be undone — Decision Record

> Date: 2026-12-25
> Decision: the default chat may take a session it opened out of the person's list by itself once its result was told; the
>   conversation and its files stay, and the next words there bring it back.
> Rejected: deleting without a card — a deletion cannot be undone from the person's list; asking on a card for each clean-up — it
>   is what the person had to do already; removing sessions after some days without a turn — it cannot tell work that is done from
>   work that waits, and the pile stands until then.
> 영향 도메인: sub_session · conversation_list · sandbox

## 1. Context

Every piece of work handed over leaves a session in the person's list. The only way to clear one was to delete it, on a card
(SBS-I12), and the default chat was told to do so only when asked. So a person who keeps to one conversation in order not to look
after sessions had to ask for a clean-up again and again.

## 2. Decision

1. **A state of the session, not of the person's membership.** The session row keeps when it was finished. Deleting ends the
   person's part in the conversation; finishing changes nothing but the list, so it does not share that path.
2. **Coming back is a side effect of use.** A turn that starts, words that are kept and a pin clear the state. There is no
   operation to reopen one.
3. **Only what the default chat opened and has told.** A session the person opened, pinned or shares, one that runs or waits (for the person or, by `WaitFor`, for something outside), and one
   with something not yet told stay. Whether the person read it there does not count (2026-12-26).
4. **The same work goes on in the finished session.** Opening it again is refused as before (SBS-I7), and words sent there bring it
   back.
5. **The container is stopped, its volume kept.** Discarding the volume, as deletion does, would lose what the work left outside
   `outputs/`.
6. **Deletion stays as it was**: when the person asks, on a card.

## 3. Why

A confirmation exists to have a person look before something that cannot be taken back. Here a wrong judgement costs one sentence, so
the card would cost more than it guards.

## 4. Consequences

- **`sub_session.md`** — SBS-I14 is new; SBS-I2, SBS-I7 and SBS-C3 name it.
- **`conversation_list.md`** — CVL-I5 and CVL-I14: a finished session is in no page and no search.
- **`sandbox.md`** — SBX-I5: finishing stops the container at once.
- The person reaches a finished session from its card in the default chat, or by asking the default chat for it.

## Appendix

### Changelog
- **2026-12-25** — Written.
- **2026-12-26** — §2.3: "not yet read" is gone. The product owner: "내가 읽어보는 구조가 아니잖아". The default chat tells the results, so
  an answer nobody was told of is told first, and the session is finished after that.
