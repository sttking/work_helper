# Self-Instruct: Aligning Language Models with Self-Generated Instructions

**Source** ACL 2023 · 2022-12-20 · [original](https://arxiv.org/abs/2212.10560) · Yizhong Wang, Yeganeh Kordi, Swaroop Mishra, Alisa Liu, Noah A. Smith, Daniel Khashabi, Hannaneh Hajishirzi (University of Washington, Allen AI)
**Difficulty** L2 · **Verdict** CORE

## Abstract

The biggest bottleneck in improving the instruction-following ability of large language models is **the cost of obtaining high-quality instruction data**. **Self-Instruct** is a bootstrapping framework that leverages the pre-trained model itself to **automatically generate** instruction, input, output triples, filters them, and then fine-tunes the same model. Starting from 175 hand-written seed instructions, it generates 52K instruction examples; applying these to vanilla GPT-3 achieves a **33% absolute improvement over the baseline** on Super-NaturalInstructions, closing to within 5% of InstructGPT-001. In the process it nearly eliminates the human labeling cost, realizing the **democratization of instruction tuning**.

## Progression
- **next** [LESS: Selecting Influential Data for Targeted Instruction Tuning](240206_LESS_Selecting_Influential_Data_For_Targeted_Instruction_Tuning.md) · 240206
- **next** [Magpie: Alignment Data Synthesis from Scratch](240612_Magpie_Alignment_Data_Synthesis_From_Scratch.md) · 240612
- **next** [AgenticAI-DialogGen: Topic-Guided Conversation Generation for Fine-Tuning and Evaluating Short- and Long-Term Memories of LLMs](260414_AgenticAI_DialogGen_Topic_Guided_Conversation_Generation.md) · 260414
- **next** [Data and Environment Curation for Post-Training LLMs — Mahesh Sathiamoorthy, Bespoke Labs](260731_Blog_Data_And_Environment_Curation_For_Post_Training_LLMs_Mahesh_Sathiamoorthy.md) · 260731 — partially contradicts its spend-on-teacher-strength verdict: stronger teachers were not reliably better, and the volume that paid was answers-per-question
