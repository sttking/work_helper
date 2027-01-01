# Advancing to AI's Next Frontier: Insights From Jeff Dean and Bill Dally

**Source** NVIDIA Developer · 2026-04-09 · [original](https://www.youtube.com/watch?v=DqMIYc-keBQ) · NVIDIA Developer (GTC 2026)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Agent workloads need 10,000-20,000 tok/s per user, and at that latency the binding constraint is communication rather than compute — on-chip scheduling and PHY redesign, not faster math.
- Inference is now the job at ~90% of datacenter power, splitting hardware into dedicated prefill, attention and decode units and putting every energy budget under "don't move data."
- Dean rejects the data-exhaustion premise — video, robotics and synthetic data remain, and pre-training should interleave action — while RL already automates parts of chip design.

## Progression
Where "Inside NVIDIA Groq 3 LPX: The Low-Latency Inference Accelerator for the NVIDIA Vera Rubin Platform" laid out the concrete specifications of hardware-level Attention-FFN separation and SRAM-centric design, in this conversation Bill Dally explains the same principles (speed-of-light latency, minimizing data movement, DRAM stacking) from a first-principles perspective, revealing the rationale behind the hardware roadmap toward 10,000+ tok/s. Where "NVIDIA Vera Rubin Pod: Seven Chips, Five Rack-Scale Systems" covered the full configuration of the Vera Rubin platform, this conversation provides the background philosophy behind those design decisions — provisioning trade-offs, the three-way prefill/decode/attention split, speed-of-light communication. Where [The AI Frontier: from Gemini 3 Deep Think distilling to Flash — Jeff Dean](260212_jeff_dean_ai_frontier_gemini_deep_think_distillation_latent_space.md) covered Google's ML research direction, this conversation has Jeff Dean talking directly with a hardware designer to concretize the latency and energy requirements of the agent era.

- **prev** [The AI Frontier: from Gemini 3 Deep Think distilling to Flash — Jeff Dean](260212_jeff_dean_ai_frontier_gemini_deep_think_distillation_latent_space.md) · 260212
- **prev** [Jensen Huang: NVIDIA — The $4 Trillion Company & the AI Revolution](260323_blog_jensen_huang_nvidia_ai_revolution_lex_fridman.md) · 260323
