# CogniFold: Always-On Proactive Memory via Cognitive Folding

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.13438) · Suli Wang, Yiqun Duan, Yu Deng, Rundong Zhao, Dai Shi, Xinliang Zhou
**Difficulty** L3 · **Verdict** CORE

## Abstract
Existing agent memory is reactive — relevant memory is retrieved only when a query arrives. CogniFold proposes a brain-inspired "always-on" proactive memory. It extends Complementary Learning Systems (CLS) theory from 2 layers to 3 layers by adding a prefrontal intent layer. The memory structure operates via graph-topology self-organization and performs 5 autonomous operations: assemble, merge (merging similar structures), decay (weakening stale information), relink (associative reconnection), and activate (automatically surfacing intent once concept-cluster density exceeds a threshold). Validation is in two parts: **CogEval-Bench**, a *structural* diagnostic the authors introduce (6 synthetic scenarios, ~42 events each), and **7 downstream memory benchmarks spanning 5 cognitive domains**. The core shift is the paradigm from "retrieval-on-demand" to "memory that structures itself and proactively surfaces relevant information."

The argument for why this must live in the substrate rather than the application layer: existing memory is "**graph-as-product** — a finished artifact to retrieve from, never a substrate that metabolises under the stream," so agents bolt proactivity on as scheduled triggers or reflection loops, and "goals can only arise from sources the application layer was explicitly designed to handle."

⚠️ **One scope condition dominates how this paper should be read**: §3.3 states that "under the single-session QA protocols of §4, concept-cluster density **never reaches the emission threshold, so intents are not triggered there**." The headline proactive mechanism is measured only on the authors' own CogEval-Bench (Proactivity 0.614). (This sits oddly beside Table 3, which reports 2–22 intent nodes per downstream benchmark — an inconsistency in the paper, flagged rather than resolved here.)

## Progression
