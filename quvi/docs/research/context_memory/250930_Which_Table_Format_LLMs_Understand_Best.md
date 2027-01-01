# Which Table Format Do LLMs Understand Best? (Results for 11 Formats)

**Source** Improving Agents · 2025-09-30 · [original](https://www.improvingagents.com/blog/best-input-data-format-for-llms/) · Improving Agents
**Difficulty** L3 · **Verdict** CORE

## Summary

- Across 11 table data formats evaluated on GPT-4.1-nano with 1,000 records × 1,000 questions, Markdown-KV ranks #1 at 60.7% accuracy.
- CSV uses the fewest tokens (19,524) but lands in the lower tier at 44.3% accuracy, making the accuracy-cost trade-off stark.
- JSON (52.3%), commonly used as the default, is not optimal — format choice alone can raise accuracy by more than 16 percentage points.

## Progression
- **prev** [Context Engineering for AI Agents: Lessons from Building Manus](250718_Context_Engineering_Manus.md) · 250718
- **next** [Testing if "bash is all you need"](../agent_engineering/260122_Testing_If_Bash_Is_All_You_Need.md) · 260122
- **next** [Dynamic Context Discovery](260106_Dynamic_Context_Discovery.md) · 260106
- **next** [Structure for Reading, Prose for Writing: Asymmetric Structural Conditioning in Multi-Agent Document Authoring](260821_Paper_Structure_For_Reading_Prose_For_Writing_Asymmetric_Structural_Conditioning_In_Multi_Agent_Document_Authoring.md) · 260821 — read-side format ranking this reproduces on three reading tasks before showing the benefit does not transfer to conditioning
- **next** [Table Serialization Determines Which Relations Language Models Preserve](261017_Paper_Table_Serialization_Determines_Which_Relations_Language_Models_Preserve.md) · 261017 — ranks 11 flat-table formats by one accuracy number; this shows the winning layout flips with table aspect ratio and traces each layout's errors to the relation it drops
- **peer** [Which Nested Data Format Do LLMs Understand Best?](251014_Which_Nested_Data_Format_LLMs_Understand_Best.md) · 251014 · [JT-DA: Enhancing Data Analysis with Tool-Integrated Table Reasoning Large Language Models](../nl2sql/251207_Paper_JT_DA_Enhancing_Data_Analysis_With_Tool_Integrated_Table_Reasoning_Large_Language_Models.md) · 251207
- **theoretical_motivation** [Picking the right model](../agent_evaluation/260521_Blog_Picking_The_Right_Model.md) · 260521
