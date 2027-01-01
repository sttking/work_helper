# Efficiently Modeling Long Sequences with Structured State Spaces

**Source** ICLR 2022 · 2021-10-31 · [original](https://arxiv.org/abs/2111.00396) · Albert Gu, Karan Goel, Christopher Ré (Stanford University)
**Difficulty** L4 · **Verdict** CORE

## Abstract
Proposes S4 (Structured State Spaces for Sequences), a new sequence modeling architecture that addresses the respective limitations of RNNs, CNNs, and Transformers. By conditioning the state matrix A of a continuous-time state space model (SSM) with a low-rank correction, it enables stable diagonalization and reduces the SSM computation to a Cauchy kernel. On the Long Range Arena benchmark, it is the first to solve the previously unsolved Path-X (length 16K) task, and achieves 91% accuracy on sequential CIFAR-10 **with no data augmentation or auxiliary losses, on par with a larger 2-D ResNet**. It substantially closes the gap to Transformers on image and language modeling **while performing generation 60× faster** (⚠️ *the doc previously attributed the 60× to WaveNet; the abstract states it against Transformers*), and is SoTA on every Long Range Arena task "while being as efficient as all competitors".

## Progression
- **next** [Mamba: Linear-Time Sequence Modeling with Selective State Spaces](231201_Mamba_Linear_Time_Sequence_Modeling_Selective_State_Spaces.md) · 231201
- **next** [Gemini 1.5: Unlocking multimodal understanding across millions of tokens of context](240308_Gemini_1_5_Unlocking_Multimodal_Understanding_Across_Millions_Of_Tokens.md) · 240308
