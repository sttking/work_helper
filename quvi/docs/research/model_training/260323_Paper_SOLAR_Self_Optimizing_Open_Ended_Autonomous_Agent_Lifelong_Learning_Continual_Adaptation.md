# SOLAR: A Self-Optimizing Open-Ended Autonomous Agent for Lifelong Learning and Continual Adaptation

**Source** AAAI 2026 · 2026-03-23 · [original](https://arxiv.org/abs/2605.20189) · Nitin Vetcha, Dianbo Liu (affiliations not specified)
**Difficulty** L3 · **Verdict** CORE

## Abstract
SOLAR is an open-ended autonomous agent for addressing the limitations of deploying LLMs in dynamic environments — concept drift and the high cost of gradient-based adaptation — achieving self-improvement by leveraging **parameter-level meta-learning**, i.e. *treating model weights as an environment for exploration*. It first consolidates a strong prior over common-sense knowledge (making it effective for transfer learning), then uses a multi-level reinforcement learning approach to autonomously discover adaptation strategies, enabling efficient test-time adaptation to unseen domains. It maintains an evolving knowledge base of valid modification strategies, implicitly acting as an episodic memory buffer to balance plasticity and stability. Experiments show SOLAR outperforms strong baselines on multiple reasoning tasks.

## Progression
- **next** [Library Drift: Diagnosing and Fixing a Silent Failure Mode in Self-Evolving LLM Skill Libraries](../agent_engineering/260520_Paper_Library_Drift_Diagnosing_Fixing_Silent_Failure_Mode_Self_Evolving_LLM_Skill_Libraries.md) · 260520
- **peer** [Learning While Acting: A Skill-Enhanced Test-Time Co-Evolution Framework for Online Lifelong Learning Agents](260603_LifeSkill_Skill_Enhanced_Test_Time_Co_Evolution_Online_Lifelong_Learning.md) · 260603
