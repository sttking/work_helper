# Neural Paging: Learning Context Management Policies for Turing-Complete Agents

**Source** arXiv · 2026-02-11 · [original](https://arxiv.org/abs/2603.02228) · Liang Chen, Qi Liu
**Difficulty** L3 · **Verdict** CORE

## Abstract
This work analyzes how, although a language model with external memory is computationally universal (Turing-complete), a finite context window acts as a "scarce semantic cache" and becomes a bottleneck for long-horizon reasoning. Inspired by OS virtual-memory management, Neural Paging proposes a hierarchical architecture — the **H-NTM (Hierarchical Neural Turing Machine)** — that decouples symbolic reasoning from information-resource management via a **Page Controller**, analogous to the CPU↔MMU split. It formulates the **Context Paging Problem (CPP)** under a bounded-sensitivity access model and proposes a lightweight differentiable Page Controller that approximates **"Semantic Belady's Optimality"** — retaining tokens with high future utility *under explicit assumptions on access patterns*. Theoretical analysis shows that under bounded context size K the asymptotic complexity of long-horizon reasoning falls from **O(N²) to O(N·K²)**, and **Theorem 4** derives a robustness bound quantifying competitive-ratio degradation under policy-dependent access with bounded sensitivity. The bounds are validated **on synthetic paging traces only**, where the authors' stated finding is that the guarantees hold *with significant slack* — and it is that slack, not any measured learned policy, that they offer as motivation for learned paging.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [Leave No Context Behind: Efficient Infinite Context Transformers with Infini-attention](240410_Leave_No_Context_Behind_Infini_Attention.md) · 240410
- **prev** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **prev** [InfMem: Learning System-2 Memory Control for Long-Context Agent](260202_InfMem_Learning_System2_Memory_Control.md) · 260202
- **next** [Multi-Head Recurrent Memory Agents](260701_Paper_Multi_Head_Recurrent_Memory_Agents.md) · 260701 — bounded-context: OS-paging controller vs structurally-shielded resident heads
