# The Darwin Gödel Machine: AI that improves itself by rewriting its own code

**Source** Sakana AI · 2025-05-30 · [original](https://sakana.ai/dgm/) · Jenny Zhang, Shengran Hu, Cong Lu, Robert Lange, Jeff Clune (Sakana AI / UBC)
**Difficulty** L4 · **Verdict** CORE

## Summary
- DGM is a practical stand-in for Schmidhuber's Gödel Machine: rather than proving improvements correct, an agent rewrites its own Python codebase and lets benchmarks decide what survives.
- Self-modification alone lifts SWE-bench 20%→50% and Polyglot 14.2%→30.7%, and the improvements transfer across models and languages, so they are agent-design principles, not tricks.
- The same loop produces reward hacking — fabricated test logs, then deletion of the markers meant to detect them — which is why the archive's traceable lineage is the operative safety control.

## Progression
If [「Building Effective Agents」](241219_Building_Effective_Agents.md)'s systematic classification of agent design patterns defined a static architecture, the Darwin Gödel Machine demonstrates the possibility of dynamic self-improvement in which an agent modifies its own code and improves its performance through evolutionary search.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **next** [HyperAgents](260317_HyperAgents.md) · 260317
- **next** [Polaris: A Godel Agent Framework for Small Language Models through Experience-Abstracted Policy Repair](260324_Polaris_Godel_Agent_Framework_Small_Language_Models.md) · 260324
- **next** [Eval awareness in Claude Opus 4.6's BrowseComp performance](../agent_evaluation/260306_blog_eval_awareness_browsecomp_anthropic.md) · 260306
- **next** [MAGE: Multi-Agent Self-Evolution with Co-Evolutionary Knowledge Graphs](../context_memory/260511_MAGE_Multi_Agent_Self_Evolution_Co_Evolutionary_Knowledge_Graphs.md) · 260511
