# OCR-Memory: Optical Context Retrieval for Long-Horizon Agent Memory

**Source** arXiv preprint · 2026-04-29 · [original](https://arxiv.org/abs/2604.26622) · Jinze Li, Jinfeng Xu, Shuo Yang, Edith Cheuk-Han Ngai (**HKU**) · Yang Zhang, Junhua Ding (**University of North Texas**) · Xin Yang (**Tsukuba**) · Jiayi Qu (**Yonsei**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Autonomous LLM agents operating in long-horizon, interactive settings live or die by their ability to reuse accumulated trajectories, yet existing agent memory systems are bound by text-context budget constraints. Storing and revisiting raw trajectories incurs a prohibitive token cost, while summarization and text-only retrieval must accept information loss and fragmented evidence in exchange for token savings. The authors propose the **OCR-Memory** framework, which leverages the visual modality as a high-density representation of agent experience, retaining arbitrarily long history while minimizing prompt overhead at retrieval time. The core idea is to render the historical trajectory as an image annotated with unique visual identifiers, and under a locate-and-transcribe paradigm to select the relevant region via visual anchors and then retrieve the corresponding verbatim text — avoiding free-form generation and reducing hallucination. On long-horizon agent benchmarks it achieves consistent gains under strict context limits, demonstrating that optical encoding increases effective memory capacity while preserving faithful evidence recovery.

⚠️ **This is a fine-tuned system, not a prompting technique.** The backbone is **DeepSeek-OCR (3B)**, whose image encoder is **frozen** while the **language decoder is fine-tuned** — because "the pre-trained model is optimized primarily for **literal transcription** and is **weak at instruction-following for relevance matching**." Training data is a **repurposed HotpotQA** (distractor split): the textual answer is discarded and the model is supervised only on the **binary supporting-fact indices**.

⚠️ **"Transcribe" is a deterministic fetch, not VLM transcription.** The retrieval model emits **only a binary relevance vector** over marked segments — "we ensure strict formatting by **constraining label tokens to be either '0' or '1'**" — and the text is then pulled **verbatim from a stored text log**. The VLM never reads text out, which is precisely why hallucination is eliminated rather than reduced.

⚠️ **A third mechanism, entirely absent from the earlier summary: optical forgetting.** Older memories are **downsampled to lower resolution** by age tier, "emulat[ing] the *vivid-to-fuzzy* property of human memory", with **Active Recall Upscaling** restoring full fidelity the moment a compressed memory is retrieved.

## Progression
- **prev** [FSFM: A Biologically-Inspired Framework for Selective Forgetting of Agent Memory](260422_FSFM_Biologically_Inspired_Selective_Forgetting_Agent_Memory.md) · 260422
- **next** [Remember Your Trace: Memory-Guided Long-Horizon Agentic Framework for Consistent and Hierarchical Repository-Level Code Documentation](260514_Paper_Remember_Your_Trace_Memory_Guided_Long_Horizon_Agentic_Framework.md) · 260514
- **next** [A Table Is Worth 64 Tokens: Pixel-level Compression for Multi-Table Document Question Answering](260827_Paper_A_Table_Is_Worth_64_Tokens_Pixel_Level_Compression_For_Multi_Table_Document_Question_Answering.md) · 260827 — the line's origin traded tokens for pixels on agent memory; this is the first member to measure the trade on tables — native-resolution images match HTML at fewer tokens, downscaling breaks cell reading but not relevance identification
- **peer** [Memex(RL): Scaling Long-Horizon LLM Agents via Indexed Experience Memory](260304_Memex_RL_Scaling_Long_Horizon_LLM_Agents_Indexed_Experience_Memory.md) · 260304
