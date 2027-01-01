# How We Build Evals for Deep Agents

**Source** LangChain · 2026-03-26 · [original](https://blog.langchain.com/how-we-build-evals-for-deep-agents/) · Vivek Trivedy, Mason Daugherty, Eugene Yurtsev, **Harrison Chase** (LangChain) · 10-min read
**Difficulty** L3 · **Verdict** CORE

## Summary

- LangChain's rule for Deep Agents is that the best agent evals directly measure the production behaviors you care about — and more evals does not mean a better agent.
- Data comes from three strategies (dogfooding, adapted external benchmarks, hand-written tests) sorted into a 7-category per-capability taxonomy built on what each eval tests, not where it came from.
- Beyond correctness, efficiency is scored against an ideal trajectory via step, tool-call and latency ratios plus solve rate, with each eval acting as a vector that moves system behavior.

## Progression
Against the backdrop where [Agent Evaluation Readiness Checklist (260327)](260327_blog_agent_evaluation_readiness_checklist_langchain.md) offered a stage-by-stage checklist for building and operating evals, this post reveals **the methodology of actually implementing evals in a concrete product, Deep Agents**. It concretizes the multi-layer eval placement concept of "Ensure AI Agents Work: Evaluation Frameworks" (250423) into a 7-category taxonomy, and extends the trace analysis of [From Traces to Insights (260120)](260120_blog_from_traces_to_insights_langchain.md) into a large-scale dogfooding pipeline via the Polly and Insights tools. In particular, ideal trajectory and ratio-based efficiency metrics are differentiated in that they provide a practical framework for quantifying the cost-latency-accuracy tradeoff beyond conventional correctness-centric evaluation.

- **prev** [From Traces to Insights: Understanding Agent Behavior at Scale](260120_blog_from_traces_to_insights_langchain.md) · 260120
- **prev** [Eval awareness in Claude Opus 4.6's BrowseComp performance](260306_blog_eval_awareness_browsecomp_anthropic.md) · 260306
- **next** [Measuring What Matters with Jules](260622_Blog_Measuring_What_Matters_With_Jules.md) · 260622 — agent eval design (trajectory/efficiency) predecessor
- **next** [How We Made Our Docs Test Themselves](../agent_engineering/260415_blog_our_docs_test_themselves_langchain.md) · 260415
- **next** [Agent Evaluation Readiness Checklist](260327_blog_agent_evaluation_readiness_checklist_langchain.md) · 260327
