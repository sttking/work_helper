# ToolAnchor: Anchoring Counterfactual Context to Boost Agentic Tool-use Capability

**Source** arXiv preprint · 2026-07-14 · [original](https://arxiv.org/abs/2607.14145) · Weiting Liu, Jieyi Bi, Wanqi Zhou, Jianfeng Feng, Yining Ma (corresponding), Ai Han (corresponding), Wenlian Lu (project leader) — **Fudan University · JD.COM · Nanyang Technological University · MIT**
**Difficulty** L2 · **Verdict** CORE

## Abstract
Tool-augmented LLM agents excel at long-horizon tasks, but they are typically post-trained on a *fixed* toolset. When a task demands a newly-added tool, these agents struggle to incorporate it effectively, and retraining from scratch is impractical. The paper names the core obstacle of this **toolset expansion** problem **behavioral inertia**: the agent's tendency to fall back on familiar tools and established reasoning patterns even when new ones are available. It shows that **injecting counterfactual anchor contexts at critical decision points** can break this inertia — recovering failed trajectories by eliciting *suppressed* agent capabilities. To scale the insight, the authors propose **ToolAnchor**, a framework where teacher models hypothesize counterfactual contexts, verify them via student rollouts, and internalize the successful interventions through agentic post-training. Across GAIA (general assistant), BrowseComp (textual search), and VDR-Bench (visual search), ToolAnchor is reported to consistently deliver competitive performance under expanded toolsets, bridging static post-training and dynamic adaptation.

## Progression
- **rival** [ToolChoiceConfusion: Causal Minimal Tool Filtering for Reliable LLM Agents](../agent_engineering/260605_Paper_ToolChoiceConfusion_Causal_Minimal_Tool_Filtering_Reliable_LLM_Agents.md) · 260605 — mirror problem: which-tool-to-expose filtering vs why-a-shown-tool-is-ignored
