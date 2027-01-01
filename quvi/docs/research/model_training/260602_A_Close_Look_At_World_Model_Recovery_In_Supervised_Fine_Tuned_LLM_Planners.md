# A Close Look At World Model Recovery In Supervised Fine-Tuned LLM Planners

**Source** arXiv preprint · 2026-06-02 · [original](https://arxiv.org/abs/2606.03685) · Patrick Emami, Peter Graf (**National Laboratory of the Rockies** — the affiliation as printed, `@nlr.gov`); Nan Qiang (**Epic Systems**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper takes a close look at whether, when supervised fine-tuning turns an LLM into a planner, the model *internally represents and reasons about* the planning problem it is solving — i.e., whether it learns a world model. The authors investigate world model recovery via two routes: internal representation (probing) and generative behavior (output probability). Key finding: **SFT on valid action sequences makes the model linearly encode action validity and some state predicates** — that is, reading the hidden state with a linear probe linearly separates which actions are valid. Interestingly, even a model that struggles to *classify* valid/invalid from output probability can internally hold a representation that distinguishes valid actions (the gap of behavior ≠ internal representation). Furthermore, **data that covers the state space more broadly, like random walk data, improves world model recovery**. The paper presents a recipe for applying interpretability techniques to planning LLMs.

⚠️ **That last abstract claim is looser than the body supports, and the record inherited the looseness.** The paper compares *three* fine-tuning corpora — **optimal plans**, **uniform random walks**, and **Random Walk++** (random walks with cycles removed to broaden coverage) — and the three recovery measures **rank them differently**:

| Measure | Best | Worst |
|---|---|---|
| Generative action classification | **uniform random walk** (80–83%) | optimal (4–9%) |
| Linear-probe reliability across seeds | **Random Walk++** | — |
| OOD generalization (6–10 blocks) | optimal ≈ **Random Walk++** | **uniform random walk (0% goal-reach at every size)** |

So the corpus that dominates the generative metric is the one that **fails completely out of distribution**, and the "broader coverage" variant (Random Walk++) is *worse* on the generative metric than the vanilla random walk it improves upon. "Broader coverage → better recovery" holds only once one fixes which definition of recovery is meant.

**Setup**: `gemma2-9b-instruct` fine-tuned with LoRA (4 epochs, lr 3e-4, **3 random seeds**) on two PDDL domains — **Blocksworld** (3–5 blocks) and the harder **Logistics** (3–4 packages), states rendered in STRIPS-like text. 166 held-out in-distribution test problems; the three corpora are down-sampled to equal plan counts. The resulting models are called **"Plansformers."**

## Progression
- **prev** [Fine-tuning vs. In-context Learning in Large Language Models: A Formal Language Learning Perspective](260425_Fine_tuning_vs_In_context_Learning_Formal_Language_Perspective.md) · 260425
- **peer** [A Mechanistic Investigation of Supervised Fine Tuning](260512_Paper_Mechanistic_Investigation_Supervised_Fine_Tuning.md) · 260512
- **see also** [Why Supervised Fine-Tuning Fails to Learn: A Systematic Study of Incomplete Learning in Large Language Models](260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md) · 260411 · [Reinforcement Learning without Verifiable Rewards — Will Brown, Prime Intellect](260731_Blog_Reinforcement_Learning_Without_Verifiable_Rewards_Will_Brown.md) · 260731
