# T-Eval: Evaluating the Tool Utilization Capability of Large Language Models Step by Step

**Source** arXiv · 2023-12-21 · [original](https://arxiv.org/abs/2312.14033) · Zehui Chen (USTC, Shanghai AI Lab), Weihua Du (Tsinghua, Shanghai AI Lab), Wenwei Zhang, Kuikun Liu, Jiangning Liu, Miao Zheng, Songyang Zhang, Dahua Lin, Kai Chen (Shanghai AI Lab), Jingming Zhuo (Jilin Univ, Shanghai AI Lab), Feng Zhao (USTC)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper proposes T-Eval, a benchmark that evaluates an LLM's tool-utilization ability step by step by **decomposing it into 6 sub-processes rather than a single aggregate score**. The 6 sub-abilities are instruction following (instruct), planning (plan), reasoning (reason), retrieval (retrieve), understanding (understand), and review; by evaluating each step independently, fine-grained capability diagnosis becomes possible without interference from external factors such as real-time tool dependency. It comprises 15 tools, 553 verified queries, and a total of 23,305 test cases across 6 domains (Research, Travel, Entertainment, Web, Life, Financials), and experiments broadly from GPT-4 down to 7B open-source models to systematically reveal detailed capability gaps in tool use.

## Progression
- **prev** [Voyager: An Open-Ended Embodied Agent with LLMs](../agent_engineering/230525_Voyager_Open_Ended_Embodied_Agent.md) · 230525 — T-Eval differentiates its diagnostic decomposition against Voyager's skill-library autonomous exploration
- **next** [How Small Language Models Are Key to Scalable Agentic AI](../agent_engineering/250829_blog_nvidia_slm_scalable_agentic_ai.md) · 250829
- **next** [Prefix Executability: Evaluating Tool-Using Agents Beyond Final Success](261029_Paper_Prefix_Executability_Evaluating_Tool_Using_Agents_Beyond_Final_Success.md) · 261029 — T-Eval decomposes tool use by stage against golden inputs; prefix executability decomposes a live multi-turn trajectory by prefix under schemas, preconditions and data dependencies
