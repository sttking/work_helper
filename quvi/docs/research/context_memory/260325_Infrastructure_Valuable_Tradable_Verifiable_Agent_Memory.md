# Infrastructure for Valuable, Tradable, and Verifiable Agent Memory

**Source** arXiv · 2026-03-25 · [original](https://arxiv.org/abs/2603.24564) · Mengyuan Li, Lei Gao, Haoxuan Xu, Jiate Li, Potung Yu, Yue Zhao, Murali Annavaram (**University of Southern California**) + Lingke Cheng (Independent Researcher). Licence CC BY-NC-ND 4.0; code at `github.com/sept-usc/ClawGang`.
**Difficulty** L2 · **Verdict** CORE

## Abstract

It presents the vision that **"every API token you spend is an accumulated asset, and once its value is verified it becomes tradable."** It proposes two named systems: **ClawGang**, which binds memory to verifiable computational provenance, and **MeowTrade**, a market layer for listing, transferring and governing certified memory artifacts. The goal is to convert one-off API spend into reusable, transferable assets and to reduce redundant exploration in agent systems.

⚠️ **What is certified is effort, not correctness — the paper says this three times and it is the load-bearing distinction.** "This certification **does not need to establish semantic correctness or task relevance** for every prompt, but it must show that **the artifact is not a fabrication**." "ClawGang **does not guarantee** that a memory artifact has high use-value, is unbiased, or is semantically aligned with its declared task." "Certification proves **provenance and integrity, but not usefulness**." The architecture is therefore deliberately two-tier: **cryptography establishes that real computation happened; market reputation establishes whether it was worth anything.**

⚠️ **It is also not vision-level.** There is a working design and an **AMD SEV-SNP/SVSM prototype** with a specific TCB split, an attestation scheme, a Merkle-style selective-disclosure construction, four stated security guarantees, and an audited open-source template repo.

## Progression
