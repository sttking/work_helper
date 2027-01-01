# DeepSeek, China, OpenAI, NVIDIA, xAI, TSMC, Stargate, and AI Megaclusters

**Source** Lex Fridman Podcast · 2025-02-02 · [original](https://www.youtube.com/watch?v=_1f-o0nqpEI) · Lex Fridman Podcast (Lex Fridman, Dylan Patel / SemiAnalysis, Nathan Lambert / AI2 Interconnects)
**Difficulty** L3 · **Verdict** CORE

## Summary
- R1's 27× price gap to o1 decomposes into OpenAI's inference margin, MoE+MLA architectural efficiency, and loss-leader pricing — DeepSeek sits on the cost curve rather than breaking off it.
- Megacluster buildout splits by workload: centralized high-bandwidth sites for training, distributed regional data centers for inference.
- Jevons Paradox is running in real time — cheaper inference raised GPU demand immediately instead of relieving it.

## Progression
This is the origin of the Dylan Patel / SemiAnalysis compute-economics line — the empirical baseline that 「No Priors Ep. 127 — SemiAnalysis Founder Dylan Patel (250814)」 turns into ecosystem-differentiation dynamics and 「The Single Biggest Bottleneck to Scaling AI Compute (260313)」 extends into the 2030 physical ceiling. It is also the validation of the prediction the same analyst made two years earlier in [The AI Brick Wall (230124)](230124_blog_ai_brick_wall_practical_limit_scaling_dense_transformers.md): that dense-transformer scaling stalls against a ~60% MFU ceiling and a cost wall, that *inference* — not training — is the real brick wall, and that **sparse MoE is the way past it**. DeepSeek's MoE+MLA (671B total / 37B activated, auxiliary-loss-free load balancing) reported in 「DeepSeek-V3 Technical Report」, and the [DeepSeek-R1 (250122)](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) release that prompted this conversation, are that prediction realized under export restrictions. Where 230124 derived the ceiling analytically from a cost model, this conversation decomposes an *observed* 27× price gap into margin (~5×) × architectural efficiency (~3×) × pricing policy (~2×), and adds what a 2023 cost model could not reach: MLA's 80-90% attention-memory saving, megacluster buildout, reasoning-workload KV-cache pressure, and Jevons Paradox running in real time.

- **prev** [The AI Brick Wall — A Practical Limit For Scaling Dense Transformer Models, and How GPT-4 Will Break Past It](230124_blog_ai_brick_wall_practical_limit_scaling_dense_transformers.md) · 230124
- **prev** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122 — the R1 release is what prompted this conversation; 250202 supplies the serving-cost and megacluster reading of R1, plus reasoning-workload KV-cache pressure
