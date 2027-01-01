# Bridge: Database-Grounded Interactive Disambiguation for Text-to-SQL

**Source** arXiv · 2026-11-13 · [original](https://arxiv.org/abs/2611.17770) · Sau Lai Yip, Yue Pang, Shiwen Wu, Xiaofang Zhou (HKUST)
**Difficulty** L2 · **Verdict** KEEP
**Source access** Abstract and introduction read from the PDF; the remaining sections were not read, so figures beyond the abstract are unverified.

## Abstract

Underspecified questions admit several plausible SQL interpretations. Recent interactive work recovers the intended one through iterative clarification, but relies heavily on LLM parametric knowledge for ad hoc reasoning, which limits effectiveness and raises LLM cost. The authors observe that many ambiguity errors come from ambiguous column grounding, which is poorly handled. Bridge, built on an existing iterative protocol, feeds the LLM's ambiguity detection with offline-distilled knowledge of the target database. Offline, it builds a Column Ambiguity Graph by first finding potentially ambiguous column pairs from complementary database-grounded signals and then verifying them with an LLM, and it builds a value similarity index. Online, the columns and values mentioned in a previous incorrect SQL prediction serve as anchors to retrieve alternatives from the graph and the index respectively; the results are pruned and consolidated for the next round of ambiguity detection. On BIRD-dev without the benchmark-provided evidence, at comparable LLM cost, Bridge beats the strongest baseline by 11.60% in execution accuracy and improves recall and precision of column usage in the final SQL by 5.25% and 12.37%.
