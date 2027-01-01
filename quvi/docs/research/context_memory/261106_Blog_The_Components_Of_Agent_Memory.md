# The components of agent memory

**Source** Anthropic · 2026-11-06 · [original](https://www.anthropic.com/research/components-of-agent-memory) · Lance Martin
**Difficulty** L3 · **Verdict** CORE
**Source access**: the article text was read in full; the charts are images and were not read, so the per-model CL-Bench scores and the size of the "record only failures" loss are in the figures only.

## Summary
- Memory is a prediction of what future sessions will need; newer Claude models judge it well unprompted, and a fixed "record only failures" rule cost Opus 4.7 and Opus 5 much of their memory gain.
- Offline "dreaming" checks notes against transcripts to fix errors, builds linked wikis and promotes a small index into every session; the injected top layer must stay small since its errors recur.
- Wikis pay when answers span documents: 87% vs 73% search-only on merger questions, 61% vs 53% with search on a 420M-token corpus, and no clear gain on single-document tasks.
