# KG-Hopper: Empowering Compact Open LLMs with Knowledge Graph Reasoning via Reinforcement Learning

**Source** arXiv preprint · 2026-03-22 · [original](https://arxiv.org/abs/2603.21440) · Shuai Wang, Yinan Yu
**Difficulty** L3 · **Verdict** CORE

## Abstract
**A progression bridging the autonomous KG exploration of 「GraphScout(260302)」 and the enterprise RL search of [「KARL」(260305)](../model_training/260305_KARL_Knowledge_Agents_Via_Reinforcement_Learning.md): a 7B open LLM is trained with RL to perform multi-hop traversal in a unified manner within a single reasoning round.**

Addresses the difficulty LLMs face in knowledge-intensive reasoning, particularly knowledge graph-based multi-hop reasoning (KBQA). Existing approaches rely on sequential reasoning through a predefined pipeline, which limits flexibility and causes error cascades due to the isolation of each step. KG-Hopper uses RL (reinforcement learning) to train a compact open LLM (7B) to perform unified multi-hop KG reasoning within a single reasoning round. The reasoning LLM embeds the entire KG traversal and decision process into a unified "thinking" phase, enabling global reasoning over inter-step dependencies and dynamic path exploration with backtracking. Across 8 KG reasoning benchmarks, the 7B-parameter LLM consistently outperforms 70B multi-step systems and achieves performance competitive with GPT-3.5-Turbo and GPT-4o-mini.

### Reading the "matches or surpasses GPT-4o-mini" claim
Against **GPT-4o-mini + KG**, KG-Hopper-7B wins **5 of 8** — CWQ (+6.7), QALD10 (+1.4), T-REx (+2.4), Zero-Shot RE (+3.5), Creak (+1.6) — and **loses 3**, two of them by wide margins: **WebQuestion −14.1** (66.90 vs 81.02) and **GrailQA −9.9** (50.10 vs 60.00), plus WebQSP −1.2.

The same two benchmarks are where it also trails the 70B + KG systems. So the honest statement is **not** "a 7B model beats GPT-4o-mini," but "a 7B model beats it on 5 of 8, decisively on CWQ, while remaining 10–14 points behind on WebQuestion and GrailQA." Those two happen to be the broad-coverage / large-schema benchmarks, which is the failure mode most relevant to enterprise transfer.

Where the method is unambiguous is **against its own base model**: Qwen-2.5-7B goes 31.25 → 61.07 on CWQ and 7.84 → 78.64 on Zero-Shot RE. RL fine-tuning roughly doubles the compact model, and beats the SFT variant on every column.

## Progression
- **prev** [KARL: Knowledge Agents via Reinforcement Learning](../model_training/260305_KARL_Knowledge_Agents_Via_Reinforcement_Learning.md) · 260305
- **next** [Schema-Aware Planning and Hybrid Knowledge Toolset for Reliable Knowledge Graph Triple Verification](260405_SHARP_Schema_Aware_Planning_Hybrid_Knowledge_KG_Triple_Verification.md) · 260405
- **next** [Search-on-Graph-R1: Training Large Language Models to Search Knowledge Graphs with Reinforcement Learning](260720_Paper_Search_On_Graph_R1_Training_LLMs_To_Search_Knowledge_Graphs_With_Reinforcement_Learning.md) · 260720
- **next** [DeLIVeR: Decomposed Learning for Information-grounded Veracity Recognition via Reinforced Knowledge Graph Exploration](260720_Paper_DeLIVeR_Decomposed_Learning_Information_Grounded_Veracity_Recognition_Reinforced_Knowledge_Graph_Exploration.md) · 260720 — ON(paper)-11 anchor: RL-trained compact LLM KG traversal; DeLIVeR retargets the reward from answer-entity hitting to verdict sufficiency
- **rival** [Query-Aware Spreading Activation for Multi-Hop Retrieval over Knowledge Graphs](260629_Paper_Query_Aware_Spreading_Activation_Multi_Hop_Retrieval_Knowledge_Graphs.md) · 260629 — symbolic single-Cypher traversal vs RL LLM-in-loop
- **peer** [KG-Reasoner: A Reinforced Model for End-to-End Multi-Hop Knowledge Graph Reasoning](260414_KG_Reasoner_Reinforced_End_to_End_Multi_Hop_Knowledge_Graph_Reasoning.md) · 260414 · [Schema-Agnostic Graph Reasoning Agent for Hybrid Knowledge Graphs](260816_Paper_Schema_Agnostic_Graph_Reasoning_Agent_For_Hybrid_Knowledge_Graphs.md) · 260816
- **see also** [Bounded Path Context: A Controlled Study of Visible Path History in LLM-Based Knowledge Graph Question Answering](260526_Bounded_Path_Context_Controlled_Study_Visible_Path_History_LLM_KGQA.md) · 260526
