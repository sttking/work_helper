# MemGPT: Towards LLMs as Operating Systems

**Source** arXiv · 2023-10-12 · [original](https://arxiv.org/abs/2310.08560) · Charles Packer, Sarah Wooders, Kevin Lin, Vivian Fang, Shishir G. Patil, Ion Stoica, Joseph E. Gonzalez (UC Berkeley)
**Difficulty** L2 · **Verdict** STAR

## Abstract

The fixed context window of modern LLMs becomes a serious bottleneck in long-document analysis, long-running conversations, and the like. Inspired by the virtual-memory hierarchy of an operating system (OS), MemGPT proposes a system that performs **virtual context management** within an LLM's limited context window. Just as an OS manages data movement between main memory (RAM) and disk, MemGPT lets the LLM autonomously manage the movement of information between the main context and external storage. It shows performance that substantially surpasses prior fixed-context approaches in two domains: document analysis and multi-session conversation.

## Progression
- **prev** [Compressive Transformers for Long-Range Sequence Modelling](191113_Compressive_Transformers_Long_Range_Sequence_Modelling.md) · 191113
- **prev** [Cognitive Architectures for Language Agents (CoALA)](230905_Cognitive_Architectures_For_Language_Agents.md) · 230905
- **prev** [Generative Agents: Interactive Simulacra of Human Behavior](230401_generative_agents.md) · 230401 — MemGPT differentiates: LLM self-edits memory structure vs Generative Agents fixed structure
- **prev** [Reflexion: Language Agents with Verbal Reinforcement Learning](../agent_engineering/230320_Reflexion_Language_Agents_With_Verbal_Reinforcement_Learning.md) · 230320 — MemGPT differentiates: hierarchical memory bypasses the context window Reflexion is bound by
- **prev** [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](../foundations/200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) · 200522 — re-pointed from the removed context_memory duplicate of this paper
- **next** [AOI: Context-Aware Multi-Agent Operations via Dynamic Scheduling and Hierarchical Memory Compression](251215_AOI_Context_Aware_Multi_Agent_Operations.md) · 251215 — AOI Abstract now cites MemGPT OS-paging as the memory antecedent it replaces with 3-layer hierarchical memory + LLM semantic compression
- **next** [PAACE: A Plan-Aware Automated Agent Context Engineering Framework](251218_PAACE_Plan_Aware_Automated_Agent_Context_Engineering.md) · 251218
- **next** [ARC: Active and Reflection-driven Context Management for Long-Horizon Agents](260112_ARC_Active_Reflection_Driven_Context_Management.md) · 260112
- **next** [Active Context Compression: Autonomous Memory Management in LLM Agents](260112_Focus_Active_Context_Compression.md) · 260112
- **next** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **next** [LSTM-MAS: A Long Short-Term Memory Inspired Multi-Agent System for Long-Context Understanding](260117_LSTM_MAS_Multi_Agent_Long_Context.md) · 260117
- **next** [Field-Theoretic Memory for AI Agents: Continuous Dynamics for Context Preservation](260131_Field_Theoretic_Memory_For_AI_Agents.md) · 260131
- **next** [Neural Paging: Context Management for Turing-Complete Agents](260211_Neural_Paging_Context_Management_Turing_Complete_Agents.md) · 260211
- **next** [Learning to Remember: End-to-End Training of Memory Agents](260213_UMA_Learning_To_Remember_Memory_Agents.md) · 260213
- **next** [Diagnosing Retrieval vs. Utilization Bottlenecks in LLM Agent Memory](260302_Diagnosing_Retrieval_Vs_Utilization_Bottlenecks.md) · 260302
- **next** [LightThinker++: From Reasoning Compression to Memory Management](260404_LightThinkerPP_From_Reasoning_Compression_To_Memory_Management.md) · 260404
- **next** [From Unstructured Recall to Schema-Grounded Memory: Reliable AI Memory via Iterative, Schema-Aware Extraction](260430_Schema_Grounded_Memory_Reliable_AI_Memory_via_Iterative_Schema_Aware_Extraction.md) · 260430
- **next** [MEMTIER: Tiered Memory Architecture and Retrieval Bottleneck Analysis for Long-Running Autonomous AI Agents](260505_MEMTIER_Tiered_Memory_Architecture_Retrieval_Bottleneck_Long_Running_Agents.md) · 260505
- **next** [ScrapMem: A Bio-inspired Framework for On-device Personalized Agent Memory via Optical Forgetting](260505_ScrapMem_Bio_inspired_On_device_Personalized_Agent_Memory_Optical_Forgetting.md) · 260505
- **next** [Recursive Language Models](251231_Recursive_Language_Models.md) · 251231 — An explicit memory hierarchy (human-designed) → implicit management by the LM's own code execution and recursion
- **next** [E-mem: Multi-agent based Episodic Context Reconstruction](260129_E_Mem_Multi_Agent_Episodic_Context_Reconstruction.md) · 260129
- **next** [Leave No Context Behind: Efficient Infinite Context Transformers with Infini-attention](240410_Leave_No_Context_Behind_Infini_Attention.md) · 240410
- **next** [InfMem: Learning System-2 Memory Control for Long-Context Agent](260202_InfMem_Learning_System2_Memory_Control.md) · 260202
- **next** [Live-Evo: Online Evolution of Agentic Memory from Continuous Feedback](260202_Live_Evo_Online_Evolution_Of_Agentic_Memory.md) · 260202
- **next** [Is Agent Memory a Database? Rethinking Data Foundations for Long-Term AI Agent Memory](260525_Is_Agent_Memory_A_Database_Rethinking_Data_Foundations_Long_Term_AI_Agent_Memory.md) · 260525
- **next** [Beyond the Context Window: Cost-Performance Analysis of Fact-Based Memory vs. Long-Context LLMs](260305_Beyond_The_Context_Window_Cost_Performance_Analysis.md) · 260305 — Beyond linkifies MemGPT as differentiation contrast (architecture w/o cost analysis vs dual-axis)
- **next** [MemMA: Coordinating the Memory Cycle through Multi-Agent Reasoning and In-Situ Self-Evolution](260319_MemMA_Coordinating_Memory_Cycle_Multi_Agent_Reasoning.md) · 260319 — MemMA linkifies MemGPT as differentiation contrast (single-agent 2-tier vs 3-agent coordination)
- **next** [MemRL: Self-Evolving Agents via Runtime RL on Episodic Memory](260103_MemRL_Self_Evolving_Agents_Via_Runtime_RL.md) · 260103 — MemRL diff-table: RL utility learning vs MemGPT OS-virtual-memory passive paging (LLM-7 origin)
- **next** [Zep: A Temporal Knowledge Graph Architecture for Agent Memory](250120_Paper_Zep_Temporal_Knowledge_Graph_Architecture_Agent_Memory.md) · 250120 — Zep replaces MemGPT's atemporal context paging with an incremental temporal KG; DMR 94.8% vs MemGPT 93.4% (Abstract + differentiation table)
- **next** [MemSkill: Learning and Evolving Memory Skills for Self-Evolving Agents](260202_MemSkill_Learning_And_Evolving_Memory_Skills.md) · 260202 — MemSkill turns MemGPT's hand-designed page in/out operations into learnable PPO-evolved skills
- **peer** [The Third Restructuring of Software Form: From the Three-Tier Architecture to Storage, Models, and Agents](../foundations/260820_Paper_The_Third_Restructuring_Of_Software_Form_From_The_Three_Tier_Architecture_To_Storage_Models_And_Agents.md) · 260820
