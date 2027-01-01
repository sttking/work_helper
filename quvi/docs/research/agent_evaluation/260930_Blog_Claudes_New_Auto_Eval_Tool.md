# Claude's new auto eval tool

**Source** Hamel Husain · 2026-09-30 · [original](https://hamel.dev/blog/posts/claude-auto-evals/) · Hamel Husain (with Isaac Flath)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Anthropic's build_eval/hill-climb plugin pushes you to pick an eval before error analysis, so you commit to failures you have not seen.
- It reviews labels via Markdown files in chat and bundles four checks into one pass/fail evaluator; scope one error per evaluator instead.
- Its one-shot issue discovery is the strongest seen, but hold off for now: an eval tool must put looking at data at the center.
