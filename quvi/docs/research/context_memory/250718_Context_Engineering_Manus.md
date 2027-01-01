# Context Engineering for AI Agents: Lessons from Building Manus

**Source** Manus · 2025-07-18 · [original](https://manus.im/blog/Context-Engineering-for-AI-Agents-Lessons-from-Building-Manus) · Yichao 'Peak' Ji (Manus)
**Difficulty** L3 · **Verdict** STAR

## Summary
- Distilled from four complete rewrites of the Manus agent ("Stochastic Graduate Descent"), offered as what worked for them rather than universal law.
- KV-cache hit rate is the single most important metric for a production agent — hence logit masking over removing tools, which would invalidate the cache.
- The file system serves as the agent's primary memory, and a recited todo.md keeps the goal inside the model's recent attention span.

## Progression
Right after LangChain's [Context Engineering](250702_Context_Engineering_LangChain.md) presented a conceptual framework for context engineering with the 4 strategies write/select/compress/isolate, Manus substantiates this concept with production-validated KV-cache optimization and file-system memory.

- **prev** [Context Engineering for Agents](250702_Context_Engineering_LangChain.md) · 250702
- **next** [Effective Context Engineering for AI Agents](250929_Effective_Context_Engineering_For_AI_Agents.md) · 250929
- **next** [Which Table Format Do LLMs Understand Best? (11 Formats)](250930_Which_Table_Format_LLMs_Understand_Best.md) · 250930
- **next** [Which Nested Data Format Do LLMs Understand Best?](251014_Which_Nested_Data_Format_LLMs_Understand_Best.md) · 251014
- **next** [Rebuilding Chat LangChain](251105_Rebuilding_Chat_LangChain.md) · 251105
- **next** [Continual Learning in Token Space](251211_Continual_Learning_In_Token_Space.md) · 251211
- **next** [KV-Cache Aware Prompt Engineering: How Stable Prefixes Unlock 65% Latency Improvements](250818_KV_Cache_Aware_Prompt_Engineering.md) · 250818
- **next** [Cache Engineering for Agents](261020_Paper_Cache_Engineering_For_Agents.md) · 261020 — makes KV-cache hit rate the production metric and keeps context append-only to protect it; this gives the agent direct drop and reposition control over the cache instead
- **see also** [Lost in the Middle: How Language Models Use Long Contexts](230706_lost_in_the_middle.md) · 230706
