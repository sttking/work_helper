# Long Short-Term Memory

**Source** Neural Computation · 1997-11-15 · [original](https://www.bioinf.jku.at/publications/older/2604.pdf) · Sepp Hochreiter (Technische Universität München), Jürgen Schmidhuber (IDSIA)
**Difficulty** L4 · **Verdict** CORE

## Abstract

This paper proposes Long Short-Term Memory (LSTM), a new architecture that solves the **vanishing gradient problem**, the fundamental limitation of conventional recurrent neural networks (RNNs). The core is the **Constant Error Carousel (CEC)** mechanism, designed so that the gradient is kept constant without decaying inside the memory cell. The input gate and output gate control the flow of information into the memory cell, enabling the learning of long-term dependencies over more than 1000 time steps. LSTM went on to become the dominant architecture for sequence modeling for the following 20 years (1997-2017).

## Progression
- **next** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **next** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](../nl2sql/170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **next** [TypeSQL: Knowledge-based Type-Aware Neural Text-to-SQL Generation](../nl2sql/180425_TypeSQL_Knowledge_Based_Type_Aware_Text_to_SQL.md) · 180425
- **next** [Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions (EditSQL)](../nl2sql/190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) · 190902
- **next** [LSTM-MAS: A Long Short-Term Memory Inspired Multi-Agent System for Long-Context Understanding](../context_memory/260117_LSTM_MAS_Multi_Agent_Long_Context.md) · 260117
- **next** [UT-ACA: Uncertainty-Triggered Adaptive Context Allocation for Long-Context Inference](../context_memory/260319_UT_ACA_Uncertainty_Triggered_Adaptive_Context_Allocation.md) · 260319
- **next** [Neural Machine Translation by Jointly Learning to Align and Translate](140901_Neural_Machine_Translation_By_Jointly_Learning_To_Align_And_Translate.md) · 140901
- **next** [Sequence to Sequence Learning with Neural Networks](140910_Sequence_To_Sequence_Learning_Neural_Networks.md) · 140910
- **next** [The Unreasonable Effectiveness of Recurrent Neural Networks](150521_blog_unreasonable_effectiveness_of_rnns_karpathy.md) · 150521
