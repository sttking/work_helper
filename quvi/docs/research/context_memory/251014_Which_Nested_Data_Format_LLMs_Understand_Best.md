# Which Nested Data Format Do LLMs Understand Best? JSON vs. YAML vs. XML vs. Markdown

**Source** Improving Agents · 2025-10-14 · [original](https://www.improvingagents.com/blog/best-nested-data-format/) · Improving Agents
**Difficulty** L2 · **Verdict** CORE

## Summary
- Nested data (a 6-7 level Terraform configuration) was evaluated in JSON, YAML, XML and Markdown across GPT-5 Nano, Llama 3.2 3B and Gemini 2.5 Flash Lite, 1,000 questions each.
- YAML recorded the highest accuracy on GPT-5 Nano (62.1%) and Gemini (51.9%), while XML was lowest across all models.
- Markdown is the most token-efficient (34-38% savings vs JSON) while keeping decent accuracy, making it a good choice for cost optimization.

## Progression
Where [「Which Table Format Do LLMs Understand Best?」](250930_Which_Table_Format_LLMs_Understand_Best.md) explored the optimal representation of flat data, for nested structures YAML shows the best performance at 62.1%, empirically demonstrating that format choice varies with data structure.

- **prev** [Context Engineering for AI Agents: Lessons from Building Manus](250718_Context_Engineering_Manus.md) · 250718
- **next** [Testing if "bash is all you need"](../agent_engineering/260122_Testing_If_Bash_Is_All_You_Need.md) · 260122
- **next** [Dynamic Context Discovery](260106_Dynamic_Context_Discovery.md) · 260106
- **next** [Structure for Reading, Prose for Writing: Asymmetric Structural Conditioning in Multi-Agent Document Authoring](260821_Paper_Structure_For_Reading_Prose_For_Writing_Asymmetric_Structural_Conditioning_In_Multi_Agent_Document_Authoring.md) · 260821 — nested-format comprehension measured on the document side; this uses nested XML as the instruction side instead
- **next** [Table Serialization Determines Which Relations Language Models Preserve](261017_Paper_Table_Serialization_Determines_Which_Relations_Language_Models_Preserve.md) · 261017 — finds the best format depends on data structure; this locates the dependence inside a flat table, as row-major vs column-major locality of row and column bindings
- **peer** [Which Table Format Do LLMs Understand Best? (11 Formats)](250930_Which_Table_Format_LLMs_Understand_Best.md) · 250930
