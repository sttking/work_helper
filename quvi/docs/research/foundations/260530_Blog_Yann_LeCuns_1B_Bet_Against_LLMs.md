# Yann LeCun's $1B Bet Against LLMs (Parts 1–2)

**Source** Welch Labs (Yann LeCun) · 2026-05-30 · [original](https://www.youtube.com/watch?v=kYkIdXwW2AE) · Welch Labs (Stephen Welch et al.), featuring Yann LeCun — YouTube (2-part deep-dive series) (Part 1) · https://www.youtube.com/watch?v=v_jDvpEGTIg (Part 2)
**Difficulty** L3 · **Verdict** CORE

## Summary

- LeCun has bet $1.03B (AMI Labs' seed) on JEPA: encode X and Y, then predict the *embedding* of Y from the embedding of X — generating no text or pixels at all.
- The case against generation is the blurry-prediction problem: pixel-space prediction averages uncertain futures into mush, and video frames cannot be enumerated the way tokens can.
- Conditioned on action, JEPA becomes a world model, so reasoning becomes search over predicted consequences rather than auto-regressive output — "VLA is doomed."

## Progression
- **prev** [A Path Towards Autonomous Machine Intelligence](220627_A_Path_Towards_Autonomous_Machine_Intelligence.md) · 220627 — The LeCun 2022 position paper this video centers on (the origin of H-JEPA and the world model)
- **prev** [World Models](180327_World_Models.md) · 180327 — VAE + MDN-RNN latent world model and dream training — the headwater of the world-model lineage
- **rival** [AI Pioneer Jürgen Schmidhuber: AI Already Feels Pain, Loves, and Is Self-Aware](260715_Blog_Jurgen_Schmidhuber_AI_Feels_Pain_Loves_Self_Aware.md) · 260715 — shared thesis: LLM alone != AGI, world models needed; famous priority-dispute camp
- **peer** [Yann LeCun: Meta AI, Open Source, Limits of LLMs, AGI & the Future of AI](240307_yann_lecun_meta_ai_limits_llms_agi_lex_fridman.md) · 240307 · [A 7-hour marathon interview with Saining Xie: World Models, AMI Labs, Yann LeCun, Fei-Fei Li, and 42](260315_blog_saining_xie_world_models_ami_labs_representation_learning.md) · 260315
