# TuneShift-KD: Knowledge Distillation and Transfer for Fine-tuned Models

**Source** arXiv preprint · 2026-03-25 · [original](https://arxiv.org/abs/2603.24518) · Yushi Guan, Jeanine Ohene-Agyei, Daniel Kwan, Jean Sebastien Dandurand, Yifei Zhang, Nandita Vijaykumar
**Difficulty** L2 · **Verdict** CORE

## Abstract

Fine-tuning (e.g., LoRA) to inject domain-specialized knowledge into a pre-trained foundation model is common, but when a new LLM architecture/model appears, transferring this specialized knowledge to the new model becomes an important challenge. Since the original specialized data is often unusable due to privacy/commercial restrictions, knowledge distillation from a fine-tuned model to another pre-trained model is needed. TuneShift-KD proposes an approach that leverages the perplexity difference between the base model and the fine-tuned model to automatically identify specialized knowledge, and transfers the knowledge by generating a synthetic training dataset from only a few representative examples.
