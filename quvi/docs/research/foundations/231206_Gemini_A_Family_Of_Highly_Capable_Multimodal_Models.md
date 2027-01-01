# Gemini: A Family of Highly Capable Multimodal Models

**Source** arXiv preprint (Google DeepMind) · 2023-12-06 · [original](https://arxiv.org/abs/2312.11805) · Gemini Team, Google DeepMind (1,000+ authors)
**Difficulty** L3 · **Verdict** CORE

## Abstract
This report announces **Gemini**, a family of AI models that processes text, images, audio, and video as **native multimodal**. It comes in three sizes — Ultra, Pro, Nano — and Gemini Ultra is the first to surpass the human-expert threshold (89.8%) with **MMLU 90.04%**, achieving **SOTA on 30 of 32 benchmarks** — broken down as 10 of 12 text/reasoning, **9 of 9 image, 6 of 6 video, and 5 of 5 speech**, i.e. every one of the 20 multimodal benchmarks examined. By training multiple modalities together from the start rather than text alone, it enables integrated cross-modal reasoning.

⚠️ **The 90.04% carries a prompting asterisk**. It is a CoT@32 uncertainty-routed-consensus score, not a 5-shot score, and the comparison the doc previously drew against GPT-4 was not like-for-like.

### Native Multimodal Design
```
Conventional approach (GPT-4V, etc.):
  text LLM → later attach a vision encoder (post-hoc integration)

Gemini:
  text + image + audio + video → jointly trained in a single model (native multimodal)
```

- Integrates per-modality encoders into a **Transformer-based** architecture
- Text, image, audio, and video are interleaved starting from the training data
- Cross-modal transfer: knowledge from one modality improves performance on another

### Model Family
| Model | Use | Characteristics |
|------|------|------|
| **Ultra** | Complex tasks requiring top performance | MMLU 90%, multimodal reasoning |
| **Pro** | Performance-cost balance | General-purpose deployment |
| **Nano** | On-device deployment | Mobile/edge optimized |

### Training Infrastructure
- Large-scale training on Google TPU v4/v5e
- Distributed-training management via the Pathways system

## Progression
- **prev** [Learning Transferable Visual Models From Natural Language Supervision](210226_Learning_Transferable_Visual_Models_From_Natural_Language_Supervision.md) · 210226
- **prev** [PaLM: Scaling Language Modeling with Pathways](220405_PaLM_Scaling_Language_Modeling_With_Pathways.md) · 220405
- **prev** [GPT-4 Technical Report](230315_GPT4_Technical_Report.md) · 230315
- **next** [Gemini 1.5: Unlocking multimodal understanding across millions of tokens of context](240308_Gemini_1_5_Unlocking_Multimodal_Understanding_Across_Millions_Of_Tokens.md) · 240308
- **next** [Decoding Google Gemini — Jeff Dean](240911_jeff_dean_decoding_gemini_google_deepmind.md) · 240911
