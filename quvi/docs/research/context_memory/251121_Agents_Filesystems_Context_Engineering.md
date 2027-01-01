# How agents can use filesystems for context engineering

**Source** LangChain · 2025-11-21 · [original](https://blog.langchain.com/how-agents-can-use-filesystems-for-context-engineering/) · Nick Huang (LangChain)
**Difficulty** L2 · **Verdict** CORE

## Summary
- An agent's core challenge is filling the context window with information appropriate for the next step.
- Filesystem tools let it store large results externally, retrieve them selectively, and perform structural search with grep/glob rather than relying on semantic search alone.
- File-based planning lets it manage multi-step tasks, and it can even update its own instructions based on user interactions.

## Progression
- **prev** [Context Engineering for Agents](250702_Context_Engineering_LangChain.md) · 250702
- **prev** [Why Grep Beat Embeddings in Our SWE-Bench Agent](250911_Why_Grep_Beat_Embeddings.md) · 250911
- **prev** [Code execution with MCP: Building more efficient agents](../agent_engineering/251104_blog_anthropic_code_execution_with_mcp.md) · 251104
- **next** [Did Filesystem Tools Kill Vector Search?](260113_Did_Filesystem_Tools_Kill_Vector_Search.md) · 260113
- **next** [Dynamic Context Discovery](260106_Dynamic_Context_Discovery.md) · 260106
