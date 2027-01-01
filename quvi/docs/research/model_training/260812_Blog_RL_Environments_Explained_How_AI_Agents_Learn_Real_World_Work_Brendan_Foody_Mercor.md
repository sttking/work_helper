# RL Environments Explained: How AI Agents Learn Real-World Work | Brendan Foody, Mercor

**Source** Sequoia Capital (Mercor) · 2026-08-12 · [original](https://youtu.be/a00xIn5kwhM) · Brendan Foody (co-founder/CEO, **Mercor**) — talk + Q&A at a Sequoia Capital event, posted on the Sequoia Capital YouTube channel
**Difficulty** L3 · **Verdict** KEEP
- **Source access**: Auto-generated captions only — no slides. The figures Foody narrates (the expert-hour throughput chart, the leaderboard, the APEX post-training table) are described from speech, so numbers are as spoken. ASR garbles several proper nouns: "Record" = Mercor, "Kua" = CUA, "GDP val(ve)" = GDPval, "Apex" = APEX, "Cera" = likely Sierra, "Chimera K3"/"Kimikaze 3" = Kimi K3, "Tau bench" = τ-bench, "FABLE" = Claude Fable. Model version numbers ("GLM 52", "GLM 47") are rendered here as GLM-5.2 / GLM-4.7.

## Summary
- An RL environment is three things: worlds (the documents of a real project), apps (high-fidelity clones agents drive via MCP/CLI/CUA), and tasks (prompts plus verifiers).
- Humans are needed definitionally rather than temporarily — only something past a model's frontier can measure it — so task creation stays human while environment population goes synthetic.
- The frontier-lab technique is reaching the application layer: 1,800 legal tasks and ~$500k of compute moved GLM-4.7's corporate-law score from 4.7% to 26.6%.

## Progression
This is the **supply-side** entry in the RL-environment line — the first document in the collection written by the vendor that actually sells environments, and it prices them. The line so far has been builder-side: 「RL Environments at Scale」 made the environment an open abstraction serving eval, synthetic data and training at once,. This talk answers, from the seller's chair, the buyer's standing complaint that purchased environments arrive broken — naming trajectory analysis as the QC process and verifier accuracy as the hard technical problem. Against 「Echoverse: Deep, evolving environments for computer-use agents」 it inverts the axis: Echoverse's ablation says *depth* beats breadth and repairs worlds automatically, while Foody's whole thesis is **distribution coverage** — every domain in the economy, every app, every task — bought with expert hours. And it meets 「Ending AI Slop — Thais Castello Branco, Taste Labs」 on the same ground from the opposite scale: both argue subjective work becomes trainable only once a human decomposes it into a rubric, hers as method, his as a 2.5-million-hour-per-quarter operation.

- **peer** [Data and Environment Curation for Post-Training LLMs — Mahesh Sathiamoorthy, Bespoke Labs](260731_Blog_Data_And_Environment_Curation_For_Post_Training_LLMs_Mahesh_Sathiamoorthy.md) · 260731
