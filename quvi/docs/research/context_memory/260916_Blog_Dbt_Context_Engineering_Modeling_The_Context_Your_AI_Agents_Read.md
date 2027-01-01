# dbt_context_engineering: modeling the context your AI agents read

**Source** dbt Developer Blog · 2026-09-16 · [original](https://docs.getdbt.com/blog/dbt-context-engineering) · Stephen Thibeault (Senior Resident Architect, dbt Labs)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Context engineering is analytics engineering pointed at a new consumer: version control, testing, lineage and documentation are exactly what AI context lacks today.
- The package ships chunk, embed and search as ordinary dbt models, with prompts and output schemas versioned in the repo, a spend ceiling per AI call, and free deterministic grounding tests.
- Semantic search alone surfaced short boilerplate on their demo corpus; a classify() label filter applied before ranking is what turned recall into relevance.
