# Testing if "bash is all you need"

**Source** Braintrust · 2026-01-22 · [original](https://www.braintrust.dev/blog/bash-agent-evals) · Ankur Goyal (Braintrust)
**Difficulty** L3 · **Verdict** CORE

## Summary
- A head-to-head test of "bash is all you need": on the same GitHub issue/PR tasks a SQL agent reached 100% accuracy against bash's 52.7%, at 7x fewer tokens and 6.5x lower cost.
- The gap is about structure, not sophistication — bash chained find, grep and jq into elaborate commands whose complexity never converted into correct answers.
- No single abstraction wins: a hybrid that queried in SQL then verified with bash held 100% consistently, and the eval itself exposed 5 wrong expected answers and a tool bottleneck.

## Progression
Right after [We removed 80% of our agent's tools](251222_We_Removed_80_Percent_Of_Tools.md) demonstrated the effect of tool simplification (80%→100% success rate) by cutting 15 tools down to 2 in an NL2SQL agent, this post tests its generalizability head-on. Comparing a SQL agent and a bash agent on the same evaluation set, it shows that for structured data analysis SQL is 7x superior in token and accuracy, but exploration and verification require bash's flexibility — breaking the myth that "a single abstraction is everything" with data and establishing that hybrid tool design is the right answer.

- **prev** [We Removed 80% of Our Agent's Tools](251222_We_Removed_80_Percent_Of_Tools.md) · 251222
- **prev** [Demystifying evals for AI agents](../agent_evaluation/260109_Demystifying_Evals_For_AI_Agents.md) · 260109
- **prev** [SemTools: Are Coding Agents All You Need?](../context_memory/250905_SemTools_Coding_Agents.md) · 250905
- **prev** [Which Table Format Do LLMs Understand Best? (11 Formats)](../context_memory/250930_Which_Table_Format_LLMs_Understand_Best.md) · 250930
- **prev** [Which Nested Data Format Do LLMs Understand Best?](../context_memory/251014_Which_Nested_Data_Format_LLMs_Understand_Best.md) · 251014
