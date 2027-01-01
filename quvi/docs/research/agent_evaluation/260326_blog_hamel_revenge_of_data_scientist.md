# The Revenge of the Data Scientist

**Source** Hamel Husain · 2026-03-26 · [original](https://hamel.dev/blog/posts/revenge/index.html) · Hamel Husain — **an annotated version of a talk of the same name given at PyAI Conf** (thanks credited to Shreya Shankar and Bryan Bischof; slides and video linked from the post)
**Difficulty** L3 · **Verdict** CORE

## Summary

- Data scientists remain essential even though LLM APIs removed model training: the substantive work is "designing and testing experiments for how well the AI generalizes".
- That work is not replaced by foundation model APIs, and directly examining traces and data is the highest-ROI activity.
- It identifies 5 core eval pitfalls: generic metric, unvalidated judge, flawed experimental design, poor data/labels, and over-automation.

## Progression
Where [“Agent Observability Powers Agent Evaluation” (260226)](260226_General_Agent_Evaluation.md) and [“From Traces to Insights: Understanding Agent Behavior at Scale” (260120)](260120_blog_from_traces_to_insights_langchain.md) covered agent trace collection and observability infrastructure, this post addresses the methodological layer of **who should analyze the collected traces, and how**. Compared with 「Evaluating Skills」 (260305), which proposed an evaluation framework at the agent-skill granularity, this post focuses on the 5 pitfalls one falls into while building the evaluation framework itself. It fills the final link in the chain that runs from observability infrastructure (tools) → evaluation framework (method) → analysis methodology (people).

- **prev** [From Traces to Insights: Understanding Agent Behavior at Scale](260120_blog_from_traces_to_insights_langchain.md) · 260120
- **prev** [General Agent Evaluation](260226_General_Agent_Evaluation.md) · 260226
- **next** [Do Automated Evals Work?](260711_Blog_Do_Automated_Evals_Work.md) · 260711 — empirical audit of its over-automation pitfall: ~80% recall ceiling, criteria origination not automatable from traces
