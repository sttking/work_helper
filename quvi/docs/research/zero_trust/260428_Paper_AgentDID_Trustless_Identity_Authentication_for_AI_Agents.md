# AgentDID: Trustless Identity Authentication for AI Agents

**Source** arXiv preprint (accepted by ICDCS 2026, per the arXiv comment) · 2026-04-28 · [original](https://arxiv.org/abs/2604.25189) · Minghui Xu (Quancheng Laboratory & Shandong University), Xiaoyu Liu (Shandong University), Yihao Guo (The Hong Kong Polytechnic University), Chunchi Liu (Huawei Technologies), Yue Zhang (Quancheng Laboratory & Shandong University), Xiuzhen Cheng (Shandong University)
**Difficulty** L3 · **Verdict** KEEP
**Source access** Full text read from the PDF; the latency and throughput plots (Figs. 6-8) did not extract legibly, so those numbers are taken from the prose.

## Abstract

AgentDID is a decentralized identity framework for agent-to-agent (A2A) interaction. Each agent gets a W3C DID anchored on-chain (ERC-1056 on the Ethereum Sepolia testnet) with a separate administrative key and operational key. Issuers sign Verifiable Credentials for static attributes: provenance (including the base model, checked with a publicly detectable watermark), capabilities (declared tools tested through probe queries, plus benchmark scores) and compliance. Authentication has two phases. First, the verifier sends a nonce, the holder returns a signed Verifiable Presentation, and the verifier resolves the DID and checks issuer trust list, subject binding and VC validity period. Second, state verification: a Readiness Probe (a verifier-defined task that must call named tools, scored by an LLM-as-a-Judge plus a deterministic hash check) and a Context Consistency Check (comparing hashes of the serialized interaction context on both sides). A reduction-style argument shows identity and state forgery are negligible under standard assumptions. In a Python/LangChain prototype, DID registration costs 58,238 gas (about $0.88, 15.37 s) and a VC adds 1.23 KB; with 1 to 50 concurrent holder-verifier pairs, total protocol latency stays near 13.5 s (identity authentication about 6.5 s, dominated by on-chain DID resolution) and throughput rises from 0.07 to 3.25 TPS.

## Progression
- **peer** [Who is the "I" in AI? Establishing Decentralized Identity and Accountability for Autonomous Agents](261012_Paper_Who_Is_The_I_In_AI_Establishing_Decentralized_Identity_And_Accountability_For_Autonomous_Agents.md) · 261012
