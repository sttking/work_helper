# DataFlow-Harness: A Grounded Code-Agent Platform for Constructing Editable LLM Data Pipelines

**Source** arXiv preprint · 2026-07-18 · [original](https://arxiv.org/abs/2607.16617) · Runming He, Zhen Hao Wong, Hao Liang, Zimo Meng, Chengyu Shen, Xiaochen Ma, Wentao Zhang (Peking University; Institute for Advanced Algorithms Research, Shanghai; Zhongguancun Academy)
**Difficulty** L2 · **Verdict** KEEP

## Abstract
LLMs increasingly automate data-processing workflows, "yet coding agents typically produce **scripts that are not automatically materialized as persistent, editable platform artifacts**." The authors name this disconnect the **NL2Pipeline gap**. **DataFlow-Harness** bridges it by guiding an LLM agent to construct **platform-native directed acyclic graphs (DAGs) through typed, incremental mutations rather than free-form scripts**. The platform combines **DataFlow-Skills** (procedural guidance), an **MCP layer** exposing the live operator registry and current pipeline state, and **DataFlow-WebUI**, which synchronizes conversational authoring with a visual DAG editor. On a **12-task data-engineering benchmark** it achieves a **93.3% observed end-to-end pass rate**. Against Vanilla Claude Code it reduces **measured monetary cost by 72.5%** and **generation latency by 49.9%**; its pass rate is **within 0.9 percentage points** of a Context-Aware Claude Code baseline while costing **42.8% less**. Per-task analysis indicates **Skills are most useful when construction depends on implicit procedural knowledge**.

## Progression
- **prev** [Data-Copilot: Bridging Billions of Data and Humans with Autonomous Workflow](230612_Data_Copilot_Bridging_Billions_Data_Humans_Autonomous_Workflow.md) · 230612 — names the gap at persistence/editability rather than generation quality
- **next** [Built for Agents: The Case for Spark Declarative Pipelines](../ontology/261023_Blog_Built_For_Agents_The_Case_For_Spark_Declarative_Pipelines.md) · 261023 — has the agent build typed platform DAGs instead of free-form scripts and reports lower cost; this measures the same choice on 528 pipelines and finds silent errors do not fall
- **peer** [Bounded LLM Reasoning: A Neuro-Symbolic Blackboard Architecture for Production Document Analysis](260718_Paper_Bounded_LLM_Reasoning_Neuro_Symbolic_Blackboard_Architecture_Production_Document_Analysis.md) · 260718
