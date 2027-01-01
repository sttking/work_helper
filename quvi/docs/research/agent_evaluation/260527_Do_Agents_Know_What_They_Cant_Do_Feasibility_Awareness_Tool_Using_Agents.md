# Do Agents Know What They Can't Do? Evaluating Feasibility Awareness in Tool-Using Agents

**Source** arXiv preprint · 2026-05-27 · [original](https://arxiv.org/abs/2605.28532) · Liang Cheng, Mingsheng Cai, Jiuming Jiang, Luo Mai — **University of Edinburgh**
**Difficulty** L2 · **Verdict** CORE

## Abstract
Tool-using agents incur substantial computational cost from long reasoning chains and repeated tool calls.
**Where 「ChainCaps (260526)」 blocked *unsafe* behavior from tool composition at runtime, this paper shifts attention to requests that *cannot* be solved with tools at all — automatically generating infeasible tasks (FeasiGen) by masking critical tools, and revealing that 9 models are highly vulnerable at detecting infeasibility, with a false continue rate of up to 73.9%.**
In practice, many tasks become infeasible in constrained tool environments where the capabilities needed for success are not provided, and detecting such tasks to stop execution early can greatly reduce wasted cost. The authors propose FeasiGen, a pipeline that automatically constructs infeasible agent tasks by identifying the critical tools essential for successful completion. It extracts tool-calling traces from the successful executions of multiple agent systems, finds the critical tools that are consistently shared across diverse strategies, and masks them, automatically converting solvable tasks into infeasible ones. Human verification shows the infeasibility annotations are over 94% accurate. The authors also introduce feasibility-aware evaluation metrics that measure whether an agent recognizes an infeasible task and stops appropriately. In an evaluation of 9 models, they found that infeasibility-detection ability is very weak, with the false continue rate reaching up to 73.9%. They also observed that a multi-agent structure significantly reduces erroneous execution under infeasible conditions.

## Progression
- **see also** [Aligning Progress and Feasibility: A Neuro-Symbolic Dual Memory Framework for Long-Horizon LLM Agents](../context_memory/260403_Neuro_Symbolic_Dual_Memory_Long_Horizon_Agents.md) · 260403 · [Inference-Time Budget Control for LLM Search Agents](../agent_engineering/260507_Paper_Inference_Time_Budget_Control_LLM_Search_Agents.md) · 260507 · [Evaluating Agents: Pattern-Specific Scorers](250122_Evaluating_Agents_Pattern_Specific_Scorers.md) · 250122
- **theoretical_motivation** [Using RL Agent to Detect and Remediate ETL Pipeline Failures](../agent_engineering/260628_Blog_Using_RL_Agent_To_Detect_And_Remediate_ETL_Pipeline_Failures.md) · 260628
