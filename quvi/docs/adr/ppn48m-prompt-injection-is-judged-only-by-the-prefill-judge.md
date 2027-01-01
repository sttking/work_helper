# ppn48m. Prompt injection is judged only by the Prefill Judge — Decision Record

> Date: 2026-12-11
> Decision: the text injection detector (a phrase list) is removed: prompt injection is judged by the Prefill Judge
> only, and nowhere where it cannot act. The personal data text detector stays as a fallback: its Inbound rules that do
> not Mask inspect only calls whose agent's model the Prefill Judge does not refuse personal data for.
> Rejected: keeping the phrase list out of the starter rules but selectable — an operator could still choose a check
> that does not check; keeping it for calls the Prefill Judge cannot judge — the same weakness there; running the
> personal data text detector beside the Prefill Judge on every call — a second, noisier reading of what the model
> already judged; turning the personal data text detector off by default instead — calls the Prefill Judge cannot judge
> would have no personal data check unless an operator thought to add one.
> 영향 도메인: mcp_guardrail

## 1. Context

The Guardrail shipped with a text injection detector: a list of English and Korean phrases ("ignore previous
instructions", "시스템 프롬프트를 알려줘"). When the Prefill Judge arrived (GR-I13), the phrase list left the starter rules
but stayed as a detector an operator could pick, and rules already saved with it kept running. The personal data text
detector stayed in the starter rules and ran on every call beside the Prefill Judge.

## 2. Decision

- The text injection detector is gone. A saved rule with it is dropped when the policy is read, and a Resources Version
  entry holding one is not restored. Injection is judged by the Prefill Judge only (GR-I13); a call it cannot judge
  (an outside agent's call, a model quvi does not serve, a model with no Linear Probe) has no injection check.
- An Inbound personal data rule that does not Mask inspects a call only where the Prefill Judge does not refuse
  personal data (GR-I17): every MCP surface call, and an agent's calls until its model is seen refusing personal data
  under an Enforce Block rule. Mask rules and Outbound rules always run.

## 3. Why

A phrase list is defeated by rewriting the phrase, so it catches only people who never meant an attack, and in Korean
its false positives land on ordinary questions. Keeping it selectable told operators a check stood where none did.
Personal data is different: a resident number has a fixed shape a pattern reads reliably, so where the model cannot be
judged the pattern is still worth having. Where the Prefill Judge judges it, the model's own reading catches what the
pattern misses (an ID card image, a value split across a sentence), and the pattern only adds a second Event. That
holds only where the Prefill Judge refuses: a judge that only measures refuses nothing, and it cannot mask a value or
read a result before the result reaches a prompt.

## 4. Consequences

- **`mcp_guardrail.md`** — GR-I13 states injection has no text detector; GR-I17 is the personal data fallback; GR-I2 no
  longer shows an injection phrase in a preview; out of scope lists injection on calls the Prefill Judge cannot judge.

## 5. Intended asymmetries / exceptions

- Only a Prefill Judge that refuses personal data (Block in an Enforce layer) turns the personal data text detector off
  for that agent, and only its Inbound rules that do not Mask: a judge that only measures would leave nothing refusing
  personal data, and the Prefill Judge has no Mask and reads no result before it reaches a prompt.

## Appendix

### Changelog
- **2026-12-11** — Written.
