# ReAct: Synergizing Reasoning and Acting in Language Models

**Source** arXiv · 2022-10-06 · [original](https://arxiv.org/abs/2210.03629) · Shunyu Yao, Jeffrey Zhao, Dian Yu, Nan Du, Izhak Shafran, Karthik Narasimhan, Yuan Cao (Princeton University, Google Brain)
**Difficulty** L4 · **Verdict** STAR

## Abstract

We propose ReAct, a framework that has large language models (LLMs) generate reasoning traces and task-specific actions in an interleaved manner. **Where [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models (220128)](../foundations/220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) established that eliciting intermediate reasoning steps unlocks complex reasoning (GSM8K 17.9% → 56.9% on PaLM 540B) and [Large Language Models are Zero-Shot Reasoners (220524)](../foundations/220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) showed the same trace could be triggered without hand-written examples, both kept the reasoning closed-book and ungrounded; ReAct grounds every reasoning step in an external Observation, cutting the HotpotQA hallucination rate from CoT's 14% to 6%.** Reasoning traces help the model induce, track, and update action plans and handle exceptions, while actions interact with external sources (knowledge bases, environments, etc.) to incorporate additional information into reasoning. Across diverse benchmarks — question answering (HotpotQA), fact verification (Fever), and interactive decision-making (ALFWorld, WebShop) — it achieves superior performance over pure-reasoning (CoT) or pure-acting (Act-only) approaches, and in particular shows absolute improvements of 34% and 10% over imitation/reinforcement learning on the interactive benchmarks respectively.

## Progression
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](../foundations/220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Large Language Models are Zero-Shot Reasoners](../foundations/220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) · 220524
- **next** [Toolformer: Language Models Can Teach Themselves to Use Tools](230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md) · 230209
- **next** [Generative Agents: Interactive Simulacra of Human Behavior](../context_memory/230401_generative_agents.md) · 230401
- **next** [Voyager: An Open-Ended Embodied Agent with LLMs](230525_Voyager_Open_Ended_Embodied_Agent.md) · 230525
- **next** [DSPy: Compiling Declarative Language Model Calls](231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005
- **next** [Do Agents Need to Plan Step-by-Step? Rethinking Planning Horizon in Data-Centric Tool Calling](260522_Paper_Do_Agents_Need_Plan_Step_By_Step.md) · 260522
- **next** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](../foundations/230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **next** [AgentTuning: Enabling Generalized Agent Abilities for LLMs](../model_training/231019_AgentTuning_Enabling_Generalized_Agent_Abilities.md) · 231019 — AgentTuning internalizes at weight level what ReAct achieved by prompting
