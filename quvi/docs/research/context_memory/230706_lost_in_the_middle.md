# Lost in the Middle: How Language Models Use Long Contexts

**Source** arXiv · 2023-07-06 · [original](https://arxiv.org/abs/2307.03172) · Nelson F. Liu, Kevin Lin, John Hewitt, Ashwin Paranjape, Michele Bevilacqua, Fabio Petroni, Percy Liang
**Difficulty** L2 · **Verdict** STAR

## Abstract

An empirical study of how effectively language models actually exploit long input contexts. The central finding is that **performance is highest when the relevant information sits at the very beginning or the very end of the input context, and degrades sharply when it sits in the middle** — a U-shaped curve observed even in models explicitly trained to handle long contexts. On multi-document QA, GPT-3.5-Turbo scores 75.8% with the answer document placed first but 53.8% when the same document sits at position 9 of 20 — *below* the 56.1% it scores with no documents at all. Three ablations (query-aware contextualization, instruction fine-tuning, encoder-decoder architecture) each mitigate the bias in some regime but none removes it, and a retrieval sweep shows reader accuracy saturating long before retriever recall does. The one-line reading: **the placement position of information matters more than the context-window size** — extending the window does not by itself solve long-context utilization, which lands directly on RAG pipeline design.

> "we observe that performance is often highest when relevant information occurs at the beginning or end of the input context, and significantly degrades when models must access relevant information in the middle of long contexts, even for explicitly long-context models."

## Progression
- **next** [Context Rot: How Increasing Input Tokens Impacts LLM Performance](250714_context_rot.md) · 250714
- **next** [LongAgent: Scaling Language Models to 128k Context through Multi-Agent Collaboration](240218_LongAgent_Scaling_Language_Models_128k_Context_Multi_Agent_Collaboration.md) · 240218 — LongAgent turns the lost-in-the-middle diagnosis into a design rule: no instance holds a long context
- **next** [Chain of Agents: Large Language Models Collaborating on Long-Context Tasks](240604_Chain_Of_Agents_LLMs_Collaborating_On_Long_Context_Tasks.md) · 240604 — CoA eliminates the neglected-middle condition by construction; beats Full-Context even when input fits
- **see also** [Extending Context Window via Positional Interpolation](230627_position_interpolation.md) · 230627 · [Leave No Context Behind: Efficient Infinite Context Transformers with Infini-attention](240410_Leave_No_Context_Behind_Infini_Attention.md) · 240410 · [Ring Attention with Blockwise Transformers for Near-Infinite Context](231003_Ring_Attention_Blockwise_Transformers_Near_Infinite_Context.md) · 231003 · [Context Engineering for AI Agents: Lessons from Building Manus](250718_Context_Engineering_Manus.md) · 250718
