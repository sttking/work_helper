# xjee6a. A turn that masked nothing carries the provider's reasoning into the next turn — Decision Record

> Date: 2026-11-18
> Decision: A stored conversation keeps the provider's original response content (gpt output items, gemini content) and
> OpenRouter's structured thinking, and the next turn sends them back as the turn sent them, when the turn that kept
> them masked nothing. A turn that masked something keeps only its masked text, as before. Stored gpt items go back only
> to the model that produced them.
> Rejected: dropping provider reasoning from every stored conversation — every gpt and gemini follow-up then misses the
> prompt cache from the first earlier answer on and the model redoes its reasoning; masking the provider content —
> encrypted reasoning cannot be masked, and a signature breaks on any edit.
> 영향 도메인: llm_provider, display_masking, nl2sql_runtime

## 1. Context

The next turn continues each node's conversation as it was sent (CV-I6, NR-I12, NR-I18) so the provider prompt cache
carries across turns. The stored form kept text, tool calls, plain thinking and OpenRouter's structured thinking, but not
the provider's original response content, and the masked copy of every turn dropped the structured thinking. gpt and
gemini send their reasoning back through that content: gpt as output items with encrypted reasoning, gemini as content
with thought signatures. Newer gpt models keep earlier turns' reasoning while the history is only appended to, so a
reloaded turn without its items is a changed prefix. Every follow-up on gpt and gemini therefore missed the cache from
the first earlier assistant message on, and the model redid that reasoning. vllm was unaffected: it echoes plain thinking
text, which the masked copy keeps.

The drop was deliberate for one reason: the agent sees original values inside a turn (DM-I3), and reasoning that cannot
be masked may hold them, while the conversation carried to the next turn must be the masked copy.

## 2. Decision

1. A stored conversation keeps the original response content: gpt output items with the model they were requested from,
   and gemini content in its REST form, which either gemini path sends.
2. The masked copy for the next turn keeps that content and the structured thinking only when the turn masked nothing:
   it touched no Hide from everyone column, holds no masked value, and its inherited masking record is whole. The
   conversation kept to continue an interrupted turn follows the same rule.
3. A stored gpt item goes back only to the model it was requested from; another model gets text and tool calls.

## 3. Why

- A turn that masked nothing has a masked copy equal to what was sent, and holds nothing a mask would hide, so keeping
  its reasoning breaks no masking rule and gives the next turn the same prefix. Most turns touch no Hide from everyone
  column, so most follow-ups keep the cache.
- A turn that masked something keeps the old behaviour: text masked, opaque reasoning dropped. The cache misses there,
  as before, and nothing hidden is carried.
- The model is recorded as requested, not as the response names it: a response reports the resolved model, which differs
  from a deployment's alias, and a mismatch there would drop reasoning inside the tool loop too. A node's model can change
  between turns, and reasoning belongs to the model that produced it.

## 4. Consequences

- **`llm_provider.md`** — LLM-I8 sends a reloaded turn's gpt items under the masking and model conditions; LLM-C10's
  condition narrows to a masked copy of a turn that masked something; LLM-C11 states the gemini echo.
- **`display_masking.md`** — DM-I3 states when the masked copy keeps provider reasoning.
- **`nl2sql_runtime.md`** — NR-I18 no longer says provider reasoning is never kept.

## Appendix

### Changelog
- **2026-11-18** — Written.
