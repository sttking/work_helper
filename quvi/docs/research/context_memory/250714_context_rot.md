# Context Rot: How Increasing Input Tokens Impacts LLM Performance

**Source** arXiv · 2025-07-14 · [original](https://research.trychroma.com/context-rot) · Kelly Hong (Researcher, Chroma), Anton Troynikov (Cofounder/Advisor, Chroma), Jeff Huber (Cofounder/CEO, Chroma)
**Difficulty** L2 · **Verdict** STAR

## Abstract

LLMs are assumed to process context uniformly, but in reality they do not: **as the input token count increases, model performance degrades non-uniformly even on simple tasks** — a phenomenon the authors name **"Context Rot."** Where [Lost in the Middle (230706)](230706_lost_in_the_middle.md) found degraded use of information positioned in the *middle* of the context, this report quantifies the non-linear degradation that the *increase in input tokens itself* inflicts, across 18 state-of-the-art models (GPT-4.1, Claude 4, Gemini 2.5, Qwen3, etc.), all of which become progressively more unstable as input length grows. The design isolates input length as the sole variable by holding task difficulty constant, which the widely used Needle in a Haystack (NIAH) benchmark cannot do — NIAH tests only simple lexical retrieval, so near-perfect scores on it have produced the false perception that long context is a solved problem. Two days earlier, [Stop Saying RAG Is Dead (250712)](250712_Stop_Saying_RAG_Is_Dead.md) had already listed "context rot" among the seven practitioner challenges it used to argue that "the future of RAG lies in better retrieval, not larger context windows" — this report is the controlled quantitative substantiation of that practitioner claim. The core message: what matters is not *whether* relevant information exists in the context window, but *how* that information is presented, which is precisely the case for context engineering.

## Progression
- **prev** [Lost in the Middle: How Language Models Use Long Contexts](230706_lost_in_the_middle.md) · 230706
- **prev** [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) · 250712 — cross-type blog->paper: 250712 named context rot as a practitioner challenge; 250714 measures it 2 days later (diff-table + Key Points progression sentence)
- **prev** [Extending Context Window via Positional Interpolation](230627_position_interpolation.md) · 230627 — LLM-1 capacity->utilization: window extension assumes uniform usability; Context Rot falsifies it (diff-table row)
- **next** [Context Engineering 2.0](251030_context_engineering.md) · 251030
- **next** [Multi-Agents: What's Actually Working](../agent_engineering/260422_blog_cognition_multi_agents_whats_actually_working.md) · 260422
- **see also** [Effective Context Engineering for AI Agents](250929_Effective_Context_Engineering_For_AI_Agents.md) · 250929
