# How we eliminated $1 million a year of wasted AI agent spend in one hour

**Source** Databricks · 2026-09-01 · [original](https://www.databricks.com/blog/how-we-eliminated-1-million-year-wasted-ai-agent-spend-one-hour) · Alkis Polyzotis
**Difficulty** L2 · **Verdict** CORE
- **Source access**: direct fetch of the post is blocked by the site's CDN; only a condensed rendering of the article was reachable, so figures, code, and the full prose are **unverified**. The reachable text is archived alongside this document.

## Summary
- Broken MCP tool calls fail silently: agents retry and work around them, so seven small tool-server bugs cost an estimated $499K/year in tokens and 12,000 engineering hours.
- One argument-shape mismatch — a Jira search tool expecting a comma-separated string but receiving a JSON array — fired 535 times a day, about $87K/year on its own.
- The stated design lesson is that tools should adapt to how LLMs naturally call them rather than crash on plausible-but-unexpected inputs; tracing every invocation is what made the waste visible.
