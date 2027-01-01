# gp6tw1. A market for apps and Skills — anyone puts one up, only the people who pick it get it — Decision Record

⚠️ **Partially superseded by ADR [f5w3qc](f5w3qc-personal-context-is-open-unless-quring-is-told-otherwise.md)** (2026-12-28) — §2 row (7): the setting is the deployment's, not the person's default Universe's, and is on by default. The rest stands.

> Date: 2026-12-17
> Decision: quvi-web's app market becomes one **market** with an app tab and a Skill tab. Anyone puts an app or a Skill up
>   in its tab with no review, and it reaches only the people who pick it. Both tabs follow q-play's Skill market rules: a pick
>   is a subscription held at the revision the person was shown, with a follow-updates switch; the name is one per tab and a
>   clashing picker uses an alias; a maintainer saves revisions and decides proposals; a handover takes effect when the
>   receiver accepts it; an admin sets a maintainer only once the maintainer has left; the maintainer or an admin takes an
>   item down. Uses are shown to everyone. Both kinds go through one put-up door, so a review step can stand in one place.
> Rejected: an app market that only lists the apps a person can already see — quvi-platform had no Skill market for it to
>   mirror, and it gave no one a way to put anything up; requiring `platform.app.publish` for a market app — that Permission
>   publishes to everyone, and the decision was "anyone puts it up"; building the approval step now — the rule is undecided,
>   and the decision was no approval for now; carrying a market Skill whatever the personal context setting says — a
>   deployment that keeps per-person instructions off would get colleagues' instructions in every picker's turn.
> 관계: ports q-play's ADR m4kq7s (a Skill market — anyone puts one up, only the people who pick it carry it) and q7mdr2 (a
>   conversation's change to a picked market Skill goes to the market) to quvi-platform, for both apps and Skills
> 영향 도메인: market · quvi_app · agent_custom_context · app_shell · audit_log

## 1. Context

q-play#2157's comment of 2026-12-15 put an "app market" into quvi-web, saying it "has the same shape as the skill market and
is kept separate". quvi-platform has no Skill market: the screen it described only listed the apps a person can already see,
and nothing could be put up. Apps were published only with `platform.app.publish` and shown by their `needs` to everyone in a
role (QAP-C2). Skills had the organization's and Groups' (Approval Requests) and a person's own (on the data surface's rows,
ACC-A8).

q-play's Skill market (ADR m4kq7s, 2026-10-14; ADR q7mdr2, 2026-11-23; q-play `docs/spec/skill_store.md` I8–I17) is the
source of the rules.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) One market, two tabs | The current app market becomes one **market** with an app tab and a Skill tab; each kind is put up in its own tab. The rail's app section `+` opens the app tab | decided 2026-12-17 (조원호) | q-play#2157 follow-up |
| (2) Rules | q-play's Skill market rules, for **both** tabs: a third place apart from the organization's and Groups' items; no review; reaches only pickers; pick = subscription held at the revision shown, follow-updates switch per pick; name unique per tab, alias on a clash; maintainer saves and decides proposals anyone makes on the revision they saw; handover takes effect when the receiver accepts it; admin sets a maintainer only once the maintainer has left; maintainer or admin takes down (picks deleted, history kept, name free); stale writes refused; uses shown to everyone by person | decided 2026-12-17 (조원호) | q-play ADR m4kq7s · q7mdr2 |
| (3) Putting up a Skill | Moves the person's own Skill into the market, as q-play does | decided 2026-12-17 (조원호) | m4kq7s (8) |
| (4) Putting up an app | Uploaded straight into the market by anyone, without `platform.app.publish`; an app's revision is its bundle (by hash). The organization's apps stay as they are | decided 2026-12-17 (조원호) | there is no personal app to move |
| (5) Approval | None now; both kinds are expected to take the same direction as the apps' approval rule, which is undecided. Both kinds go through **one** put-up door so a review step can be added there | decided 2026-12-17 (조원호) | spec `market.md` Open questions |
| (6) An app's use | A day (UTC) on which the picker opened the app's screen, once per app per person per day | proposed in this PR, pending 조원호's review | an app has no turn; counting every open counts refreshes, and an app may call no tool |
| (7) Market Skills and the personal context setting | A picked Skill loads only where the person's own Skills load (ACC-I3, ACC-I27); picking and putting up a Skill are refused while the setting of the person's default Universe is off | proposed in this PR, pending 조원호's review | ACC-I3's reason: the setting is the deployment's decision whether per-person instructions steer answers |
| (8) Admin of a tab | Apps: holders of `platform.app.publish`; Skills: holders of `platform.shared-context.write` | proposed in this PR, pending 조원호's review | the people a deployment already trusts with the organization's items of that kind |
| (9) A market app's `needs` | Refused; who sees a market app is who picked it | proposed in this PR, pending 조원호's review | a role condition on top of a pick would hide it from a picker |
| (10) Handing over to whom | An account id the maintainer types, checked to be usable; the market does not list every account | proposed in this PR, pending 조원호's review | the people list is an Access Admin's screen; listing the whole roster to everyone is more than a handover needs |
| (11) A clash that arises after a pick | The later one (an organization app at that address, a Skill of that name ahead in the list) wins, and the pick is shown hidden until picked again under another alias | proposed in this PR, pending 조원호's review | a person's own Skills are also written on the data surface, which cannot refuse a market alias; quvi already lets the earlier layer win a call by name |
| (12) A market Skill's caps | A person's own Skill's caps (ACC-I10): body 2000 characters | proposed in this PR, pending 조원호's review | it loads in the person's slot, as their own Skills do |
| (13) Writes that meet | Each write locks the item's row first (`SELECT … FOR UPDATE`); a unique key met anyway (name, alias, revision number, proposal number) is a refusal | engineering | DB-agnostic form of q-play's advisory lock (m4kq7s (18)) |

## 3. Why

The decision was made on the q-play experience: a market lets handing work over become "use this", and an item outlives its
author. Keeping both kinds on one set of rules means a person learns one screen, and one put-up door means the undecided
approval rule, when decided, is added once.

## 4. Consequences

- **`market.md`** — new domain spec (MKT).
- **`quvi_app.md`** — unchanged rules; a market app is carried into a picker's app list beside the ones QAP-C2 shows (MKT-I2, MKT-A1).
- **`agent_custom_context.md`** — unchanged rules; a market Skill is carried in the person's slot after their own Skills (MKT-I10).
- **`audit_log`** — two new actions, `MARKET_CHANGED` and `MARKET_REFUSED` (MKT-C3).

## 5. Intended asymmetries / exceptions

Differences from q-play, and why:

- A Skill in quvi is a name, an application condition and a body, not a file tree; its revision is those.
- No conversation saves to the market (q7mdr2 has nothing to attach to): the platform's turns do not offer Skill drafts.
- The market is a modal from the rail, not a section of a context screen.
- The lock is the item row's, not a Postgres advisory lock, and there is no lock across names: a pick's alias and a person's
  own Skill live in different products' tables (MKT-A2).

## Appendix

### Changelog
- **2026-12-17** — Written.
