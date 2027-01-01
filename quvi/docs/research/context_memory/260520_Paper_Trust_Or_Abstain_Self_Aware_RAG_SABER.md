# Trust or Abstain? A Self-Aware RAG Approach

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.18792) · Xi Zhu, Ziqi Wang, Kai Mei, Wujiang Xu, Minghao Guo, Dimitris N. Metaxas (**Rutgers University**); Bangji Yang, Jiajun Fan (**University of Illinois Urbana-Champaign**). *(Corrected: affiliations are on the title page; the earlier "presumed Rutgers/MIT" guess had the second institution wrong.)*
**Difficulty** L2 · **Verdict** CORE
- **Code**: `github.com/xizhu1022/SABER`

## Abstract
In a RAG system, when retrieved context and parametric knowledge conflict, the model must decide which source to trust.
**Where [Does RAG Know (260514)](260514_Paper_Does_RAG_Know_When_Retrieval_Is_Wrong_Context_Compliance_Knowledge_Conflict.md) stopped at diagnosing knowledge conflict, this paper moves beyond diagnosis to action decision — SABER decides without fine-tuning among four branches parametric/contextual/either/abstain, refusing to answer when it cannot trust, improving both accuracy·faithfulness over 10 baselines.**
This paper argues that "faithful RAG requires LLM self-awareness," and builds a benchmark evaluating about 69,000 query-context instances. The proposed system SABER (Self-Aware Belief Estimator) keeps the LLM backbone frozen and decides among four options: trust parametric knowledge (PK), trust contextual knowledge (CK), trust either, or abstain. Across **four LLM backbones** (Llama and Qwen families, 3B and 7–8B) it improves end-to-end accuracy and conflict-specific faithfulness over **ten inference-time and fine-tuning baselines**, "with the largest gains on conflict-heavy datasets," and under abstention "SABER's risk-coverage curve **Pareto-dominates every prompt-based abstainer**."

⚠️ **"No fine-tuning" means the *backbone* is frozen — it does not mean training-free.** SABER reads **hidden states from the frozen LLM** and trains **two lightweight correctness predictors** with binary cross-entropy on ground-truth labels: "The LLM backbone remains frozen throughout. **Only the parameters of predictors are updated**, adding few trainable parameters and negligible inference cost." The benchmark itself is **model-specific** — "approximately 69K query-context instances **per backbone**," drawn from **five** conflict-QA datasets. The earlier characterization of SABER as "prompt-based / statistical measurement" was wrong, and the consequences for QUVI are material.

## Progression
- **prev** [Self-RAG: Learning to Retrieve, Generate, and Critique through Self-Reflection](231017_Self_RAG_Learning_To_Retrieve_Generate_Critique.md) · 231017
- **prev** [RAGognizer: Hallucination-Aware Fine-Tuning via Detection Head Integration](260417_RAGognizer_Hallucination_Aware_Fine_Tuning_Detection_Head.md) · 260417
- **prev** [Ask Only When Needed: Proactive Retrieval from Memory and Skills for Experience-Driven Lifelong Learning](260422_ProactAgent_Ask_Only_When_Needed_Proactive_Retrieval.md) · 260422
- **prev** [Does RAG Know When Retrieval Is Wrong? Diagnosing Context Compliance under Knowledge Conflict](260514_Paper_Does_RAG_Know_When_Retrieval_Is_Wrong_Context_Compliance_Knowledge_Conflict.md) · 260514
- **next** [Knowing Before Answering: Decoding Language Models for Reliable RAG](260827_Paper_Knowing_Before_Answering_Decoding_Language_Models_For_Reliable_RAG.md) · 260827 — SABER also trains light predictors on a frozen LLM's hidden states, but decides trust-parametric / trust-context / either / abstain; this reframes the decision as a three-way evidence state (answerable / insufficient / conflicting) read from one middle layer before generation, across 16 models
- **peer** [EARS: Explanatory Abstention for Reliable Sub-Agent Modeling in Large-scale Multi-Agent Systems](../agent_engineering/260617_Paper_EARS_Explanatory_Abstention_For_Reliable_Sub_Agent_Modeling_In_Large_Scale_Multi_Agent_Systems.md) · 260617
