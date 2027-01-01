# MemCurrent: Designing Persistent Memory for Production Agents

**Source** Databricks · 2026-10-20 · [original](https://www.databricks.com/blog/memcurrent-designing-persistent-memory-production-agents) · Veronica Lyu, Wenhao Zhan, Sam Havens, Matei Zaharia et al.
**Difficulty** L3 · **Verdict** KEEP

## Summary
- MemCurrent keeps episodic memory (raw session traces) and derived memory (distilled files under a memory.md index), written by plugin, agent tools and an offline "dreaming" pipeline.
- On Databricks' own 114-case Genie benchmark pass rate rises from 22.3% to 68.4%; on LoCoMo, LongMemEval and ConvoMem it matches full context (88.1% vs 87.8%) at ~12x fewer tokens.
- Ablations: derived memory carries most of the gain (66.1% vs 35.8% episodic alone); offline dreaming (63.5%) beats online tools (53.9%), and combining both is best.
