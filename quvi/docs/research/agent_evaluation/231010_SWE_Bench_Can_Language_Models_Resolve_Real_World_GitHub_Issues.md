# SWE-bench: Can Language Models Resolve Real-World GitHub Issues?

**Source** arXiv · 2023-10-10 · [original](https://arxiv.org/abs/2310.06770) · Carlos E. Jimenez, John Yang, Alexander Wettig, Shunyu Yao, Kexin Pei, Ofir Press, Karthik Narasimhan (Princeton University)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Proposing real-world software engineering as a challenging testbed for LLM evaluation, this paper introduces SWE-bench, a benchmark constructed from real issues and pull requests on GitHub. It consists of 2,294 software engineering tasks collected from 12 popular Python repositories, where the model receives a codebase and an issue description as input and must edit the code. The tasks require changes spanning many functions, classes, and files, along with interaction with an execution environment, processing of extremely long context, and complex reasoning. The paper's own headline figure is the **oracle-retriever** setting, where Claude 2 and GPT-4 resolve only **4.8%** and **1.7%** of instances respectively; under realistic BM25 retrieval Claude 2 falls to 1.96% and GPT-4 to 0%. Both proprietary models and the authors' fine-tuned SWE-Llama can resolve only the simplest issues, clearly demonstrating the limits of then-current LLMs' real-world software engineering capabilities.

## Progression
- **next** [TRAJEVAL: Decomposing Code Agent Trajectories for Fine-Grained Diagnosis](260325_TRAJEVAL_Decomposing_Code_Agent_Trajectories_Fine_Grained_Diagnosis.md) · 260325
