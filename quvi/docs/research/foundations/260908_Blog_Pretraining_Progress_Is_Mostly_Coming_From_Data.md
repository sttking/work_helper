# Pretraining progress is mostly coming from data

**Source** Dwarkesh Podcast (Substack) · 2026-09-08 · [original](https://www.dwarkesh.com/p/pretraining-progress-is-mostly-data) · Dwarkesh Patel, Jerry Han
**Difficulty** L4 · **Verdict** CORE

## Summary

- Training year-representative 2019–2025 model recipes on year-representative public corpora, up to 1e19 FLOPs, attributes a 12.0x compute-efficiency gain to data versus 3.7x to model changes.
- Gains are largely additive (88% of OLMES variance from model plus data effects), and joint year-over-year efficiency growth is 1.57x, well below Ho et al.'s 3x estimate, at this small scale.
- Model work mattered by removing constraints to scaling rather than buying efficiency; data gains are curation of a finite Common Crawl stock, so synthetic data's efficacy is the open question.
