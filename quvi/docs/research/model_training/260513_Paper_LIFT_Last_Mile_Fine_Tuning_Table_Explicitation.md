# LIFT: Last-Mile Fine-Tuning for Table Explicitation

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.13424) · Divij Khaitan (**Microsoft Corporation**, Bangalore), Ashish Tiwari (**Microsoft Corporation**, Redmond)
**Difficulty** L2 · **Verdict** CORE

## Abstract

For the task of converting unstructured clipboard text into a structured table (table explicitation), end-to-end fine-tuning requires large-scale training data and format consistency. This paper proposes a two-stage pipeline, **LIFT (Last-Mile Fine-Tuning)** — (1) a pretrained large language model (**GPT-4o** throughout) extracts an initial table from the raw text, and (2) a fine-tuned small language model (1B-24B SLM) repairs errors in the extracted table as a last mile. On a benchmark of **2,596 tables** from 3 datasets it "matches or exceeds end-to-end SLM fine-tuning on the **tree-edit-distance-based similarity (TEDS)** metric while requiring as little as **1,000 training examples** — where it outperforms end-to-end fine-tuning by up to **0.144 TEDS points**."

The concrete motivating scenario, worth keeping because it shapes every design choice: a **copy-paste paradigm** — a user selects part of a table in a PDF, copies it, and pastes it as a real table. The clipboard receives unstructured text with "almost negligible information about the table structure." Copy-paste is chosen deliberately over document upload because it gives the user control over what is extracted and "eliminates any requirement to share or upload the full PDF document."

⚠️ **Three qualifications the record flattened, all from the paper itself:**

- **The +0.144 is one model at one training size.** At 1,000 examples LIFT beats EEFT by 0.144 on **Mistral-7B** (0.875 vs 0.731) — but on **Llama-3.2-3B at the same size EEFT wins** (0.740 vs 0.710), which the paper calls out as "surprisingly." One of two models tested at that size.
- **There is a *third* approach, self-debug (SD)**, entirely absent from the record: the *un-fine-tuned* base SLM repairs GPT-4o's table. LIFT beats SD on every model, but SD needs no training at all.
- **On cost, the paper's verdict runs the other way**: "purely from cost and latency point of view, **EEFT is the best**" — it needs one SLM call and no LLM, while LIFT keeps a GPT-4o call in the serving path forever.

## Progression
- **prev** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](../nl2sql/250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
