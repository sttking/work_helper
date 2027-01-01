# Dynamic context discovery

**Source** Cursor · 2026-01-06 · [original](https://cursor.com/blog/dynamic-context-discovery) · Jediah Katz (Cursor)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Cursor replaces up-front injection with dynamic context discovery: the agent fetches what it needs itself, "in contrast to *static context* which is always included".
- Five surfaces — long tool outputs, chat history, Agent Skills, MCP tool descriptions, terminal sessions — become files, leaving only a pointer or a name in the prompt.
- Only one of the five carries a number: syncing MCP tool descriptions to a folder cut total tokens 46.9% in runs that called an MCP tool.

## Progression
Building on the foundation laid by [How agents can use filesystems for context engineering](251121_Agents_Filesystems_Context_Engineering.md), which presented a structural approach to leveraging the filesystem as a context source, this post generalizes that principle to the MCP standard, abstracting tool responses, chat history, and terminal sessions into queryable files. As a result it achieves a 46.9% reduction in total agent token usage, and demonstrates in a production product the effectiveness of the filesystem principle: shrinking the initial context while preserving on-demand retrieval capability.

- **prev** [Which Table Format Do LLMs Understand Best? (11 Formats)](250930_Which_Table_Format_LLMs_Understand_Best.md) · 250930
- **prev** [Which Nested Data Format Do LLMs Understand Best?](251014_Which_Nested_Data_Format_LLMs_Understand_Best.md) · 251014
- **prev** [How Agents Can Use Filesystems](251121_Agents_Filesystems_Context_Engineering.md) · 251121
- **next** [Context Management for Deep Agents](260128_Context_Management_For_DeepAgents.md) · 260128
