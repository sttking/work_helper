# Graph-Symbolic Policy Enforcement and Control (G-SPEC): A Neuro-Symbolic Framework for Safe Agentic AI in 5G Autonomous Networks

**Source** arXiv · 2025-12-23 · [original](https://arxiv.org/abs/2512.20275) · Divya Vijay, Vignesh Ethiraj — both **NetoAI Solutions Ltd**
**Difficulty** L3 · **Verdict** CORE
- **Artifacts**: TSLAM-4B weights on HF (`NetoAISolutions/TSLAM-4B`); SHACL corpus + reference validation logic at `github.com/NetoAI/G-SPEC-Framework`
> ⚠️ **Conflict of interest, not disclosed as such in the paper**: both authors are at NetoAI Solutions, and the agent under evaluation (TSLAM-4B) is **NetoAI's own model**, selected over Llama/GPT-4 on the grounds of its telecom pre-training. The ablation nevertheless argues *against* the model's importance (TSLAM contributes only 8% of safety gains), which cuts against the interest.

## Abstract
As networks evolve toward 5G Standalone and 6G, operators face orchestration challenges that exceed the limits of static automation and Deep RL. **Where [OntoKai (251204)](251204_Enabling_Ethical_AI_Ontological_Context_Agentic_Decisions.md) secured the justification of agent decisions via an inspectable semantic layer based on Toulmin argumentation, it lacked an enforcement mechanism to block policy violations in advance.** LLM agents offer a path to intent-based networking, but carry probabilistic risks such as topology hallucination and policy non-compliance. This paper proposes G-SPEC, a neuro-symbolic framework that constrains probabilistic planning with deterministic verification. Centered on a Governance Triad (the telecom-specialized agent TSLAM-4B, a Network Knowledge Graph, and SHACL constraints), it achieves zero safety violations and a 94.1% remediation success rate on a simulated 450-node 5G Core.

## Progression
- **prev** [Enabling Ethical AI: Ontological Context for Justified Agentic Decisions](251204_Enabling_Ethical_AI_Ontological_Context_Agentic_Decisions.md) · 251204 — ON(paper)-1: G-SPEC adds deterministic NKG+SHACL pre-execution enforcement to OntoKai's inspectable Toulmin justification (diff-table row inserted)
- **peer** [One Index for Subsumption and Roll-up across Time, Geography, and Ontology](260623_Paper_One_Index_For_Subsumption_And_Roll_Up_Across_Time_Geography_And_Ontology.md) · 260623
