# The Missing Layer After Launch

**Source** Wandero AI (AI Engineer talk) · 2026-07-04 · [original](https://www.youtube.com/watch?v=kZsf_Sfm7RU) · Raphael Kalandadze (Wandero AI; talk at AI Engineer conference, "AI Engineer" channel)
**Difficulty** L3 · **Verdict** KEEP

## Summary
- For agent products **shipping is the easy part**; the missing layer is everything after launch — monitoring, system health, and improving across conversations you cannot enumerate in advance.
- Agent failure is **invisible**: nothing crashes and no log lights up, because the failure is in the conversation, not the stack trace.
- So operating an agent is itself an agent problem — a **meta-harness** of operational agents watching the product.

## Progression
This talk is the operator's-eye assembly of the collection's "agents-operating-agents" thread. Its fastest loop — detect a production failure, open an auto-fix PR, gate it — is the same machine as 「How My Agents Self-Heal in Production (260403)」, where a triage agent evaluates the causal link between code changes and errors and delegates an automatic fix only above a confidence threshold; Wandero adds the *separate fresh-context review agent* as the gate that LangChain's confidence threshold performs statistically. Its session analyzer and meta-harness are the self-hosted cousin of LangSmith's own trace-mining meta-agent, which mines production traces into evaluators/dataset-examples/code-fixes with a compressed-then-expand trajectory screen and an issue-identify/fix-generate subagent split — the same "a human can't read thousands of traces, so an agent must" premise. And the whole thesis operationalizes [「Agent observability needs feedback to power learning」](260505_blog_agent_observability_needs_feedback_langchain.md)'s claim that *traces alone can't improve an agent; you must close the loop with feedback* — this talk is what that closed loop looks like when the feedback-actors are themselves agents.

- **peer** [Agent observability needs feedback to power learning](260505_blog_agent_observability_needs_feedback_langchain.md) · 260505
- **see also** [Catching One in Five: LLM-as-Judge Blind Spots in Production Multi-Turn Transaction Agents](260609_Paper_Catching_One_In_Five_LLM_As_Judge_Blind_Spots_Production_Multi_Turn_Transaction_Agents.md) · 260609 · [You Don't Know What Your Agent Will Do Until It's in Production](260226_Agent_Observability_In_Production.md) · 260226
