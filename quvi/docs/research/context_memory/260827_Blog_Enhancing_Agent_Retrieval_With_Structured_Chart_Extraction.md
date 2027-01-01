# Enhancing Agent Retrieval with Structured Chart Extraction

**Source** Databricks · 2026-08-27 · [original](https://www.databricks.com/blog/enhancing-agent-retrieval-structured-chart-extraction) · Databricks AI Research Team — Amrutha Srivatsav, Ivan Zhou, Jasmine Collins, Michael Bendersky, Adyasha Maharana, Erich Elsen, Xing Chen, Matei Zaharia (Databricks)
**Difficulty** L3 · **Verdict** CORE

## Summary

- Charts extracted into **structured JSON and indexed in a 300M-parameter text embedder** beat four multimodal embedders at roughly **10× fewer parameters**.
- The winning configuration reaches **75.9% answer correctness on a ViDoRe V3 subset** and **75.1%** on a 114-question chart-RAG set, passing only **three** images.
- Images still earn **+2.6–4 pp** — but **at answer time only**, not at retrieval time, which splits the pipeline by modality.

## Progression
This attaches to **CE-4**'s ingestion sub-thread (parse upstream, preserve structure, specialized parsers over VLMs) and contacts **CE-Optical** from the opposite direction. Nearest priors: 「Document OCR Is Not Getting Commoditized」, 「Structuring the Unstructured」, and 「Can Coding Agents Solve Repository-Level Issues with Rendered Code?」.

Those priors argue parsing **accuracy** — specialized parsers beat VLMs on extraction and grounding. This is the first member to carry the argument into the **retrieval index** and benchmark textual-structured against multimodal embedding directly, plus the modality-split recipe (**JSON to retrieve, image to answer**). Line census: `CE-4 DENSE n=39 +18/60d` (the line it extends), bridged to `CE-Optical SPARSE n=4 +1/60d`, which this supplies with the positive-direction counterpart to 260810's negative boundary result — so the DENSE two-step demotion does not apply. **CORE**.

- **peer** [A Table Is Worth 64 Tokens: Pixel-level Compression for Multi-Table Document Question Answering](260827_Paper_A_Table_Is_Worth_64_Tokens_Pixel_Level_Compression_For_Multi_Table_Document_Question_Answering.md) · 260827
