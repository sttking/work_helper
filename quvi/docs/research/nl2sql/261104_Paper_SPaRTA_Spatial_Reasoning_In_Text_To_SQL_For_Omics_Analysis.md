# SPaRTA: Spatial Reasoning in Text-to-SQL for Omics Analysis

**Source** bioRxiv · 2026-11-04 · [original](https://doi.org/10.64898/2026.10.31.763119) · Arka Dutta, Ashiqur KhudaBukhsh (Rochester Institute of Technology), Souvik Ghosh, Kenneth Prado, Hirak Sarkar (Vanderbilt University)
**Difficulty** L3 · **Verdict** CORE
**Source access**: only the abstract was readable — bioRxiv refused the PDF (HTTP 429) — so the 15 failure modes, the baselines and the per-model numbers are unverified beyond the abstract's ranges.

## Abstract
Spatial-omics data maps transcriptomic, proteomic and metabolomic activity within tissue, but querying it takes computational expertise most clinicians and pathologists lack. **SPaRTA** is a natural-language interface that translates free-text questions into executable spatial SQL over such data. The authors release **SPaRTA-Bench**: dataset-specific schemas, explicit query conventions and 7,500 question–SQL pairs validated by LLM-assisted verification and targeted human review, spanning breast cancer, pancreatic cancer and melanoma tissue sections, together with 15 failure modes in which a query runs but returns a wrong answer. Open-weight LLMs of the Llama, Mistral, Qwen, Gemma and Phi families reach 10–40% execution accuracy zero-shot and at most 61% with reasoning and execution feedback; fine-tuning raises them to 63–77%, losing at most 6 points on a tissue unseen in training. Execution feedback repairs queries that fail to run, but rarely queries that run and return a wrong answer.
