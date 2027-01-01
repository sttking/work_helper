# DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning

**Source** arXiv preprint · 2025-01-22 · [original](https://arxiv.org/abs/2501.12948) · DeepSeek-AI, Daya Guo, Dejian Yang, Haowei Zhang, Junxiao Song, Peiyi Wang, Qihao Zhu, Runxin Xu, et al. (200+ authors)
**Difficulty** L4 · **Verdict** STAR

## Abstract

**Prompt-based reasoning that began with CoT(220128) developed through [Tree of Thoughts(230517)](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) into search-based reasoning, and [Let's Verify Step by Step(230531)](230531_Lets_Verify_Step_By_Step.md) proposed step-level verification via a process reward model; this paper, however, finds that the PRM is vulnerable to reward hacking and achieves the spontaneous emergence of reasoning ability with pure RL (GRPO) alone (MATH-500 97.3% vs PRM 78.2%).** This is the paper that first demonstrated at large scale that the **reasoning capability of an LLM can be induced by pure reinforcement learning (pure RL) alone, without human-annotated demonstration data (SFT)**. DeepSeek-R1-Zero completely skips the SFT stage from the base model and trains with GRPO (Group Relative Policy Optimization) alone, showing that advanced reasoning patterns such as self-reflection, verification, and dynamic strategy adaptation **emerge spontaneously**. Building on this, DeepSeek-R1, constructed with a 4-stage pipeline that includes cold-start SFT, achieves 79.8% on AIME 2024 and 97.3% on MATH-500, matching or surpassing OpenAI o1-1217. It also distills R1's reasoning traces into small 1.5B~70B models, showing that a 1.5B model achieves reasoning performance surpassing GPT-4o.

## Progression
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Training language models to follow instructions with human feedback](220304_Training_Language_Models_To_Follow_Instructions_With_Human_Feedback.md) · 220304
- **prev** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **prev** [Let's Verify Step by Step](230531_Lets_Verify_Step_By_Step.md) · 230531
- **prev** [Mastering the game of Go without human knowledge](171019_Mastering_The_Game_Of_Go_Without_Human_Knowledge.md) · 171018
- **prev** [Llama 2: Open Foundation and Fine-Tuned Chat Models](230718_Llama_2_Open_Foundation_And_Fine_Tuned_Chat_Models.md) · 230718
- **prev** [AI achieves silver-medal standard solving International Mathematical Olympiad problems](240725_blog_ai_solves_imo_problems_silver_medal_deepmind.md) · 240725
- **prev** [Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters](240806_Scaling_LLM_Test_Time_Compute.md) · 240806
- **prev** [Learning to Reason with LLMs](240912_blog_learning_to_reason_with_llms_openai.md) · 240912
- **next** [AlphaGo at 10: How AI Innovation Is Paving the Path to AGI](260310_blog_alphago_at_10_how_ai_innovation_paving_path_to_agi.md) · 260310
- **next** [Loop, Think, & Generalize: Implicit Reasoning in Recurrent-Depth Transformers](260409_Loop_Think_Generalize_Implicit_Reasoning_Recurrent_Depth_Transformers.md) · 260409
- **next** [DeepSeek, China, OpenAI, NVIDIA, xAI, TSMC, Stargate, and AI Megaclusters](250202_deepseek_china_nvidia_megaclusters_lex_fridman.md) · 250202 — the R1 release is what prompted this conversation; 250202 supplies the serving-cost and megacluster reading of R1, plus reasoning-workload KV-cache pressure
