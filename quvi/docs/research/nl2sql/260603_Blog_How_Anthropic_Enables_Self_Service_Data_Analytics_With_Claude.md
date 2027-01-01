# How Anthropic enables self-service data analytics with Claude

**Source** Anthropic · 2026-06-03 · [original](https://claude.com/blog/how-anthropic-enables-self-service-data-analytics-with-claude) · Chen Chang, Clement Peng, Justin Leder, Johanne Jiao, Josh Cherry
**Difficulty** L3 · **Verdict** CORE

## Summary

- Anthropic's data team reports Claude automating 95% of business analytics queries at about 95% accuracy, and treats accuracy as a context and verification problem, not SQL generation.
- Skills raised eval accuracy from 21% to above 95%, yet it drifted to about 65% in a month before skill docs were colocated with the data models under a code-review hook.
- Grep access to the raw query corpus moved accuracy under a point and LLM-generated metric definitions were net-negative, so humans own definitions and corrections become doc PRs.
