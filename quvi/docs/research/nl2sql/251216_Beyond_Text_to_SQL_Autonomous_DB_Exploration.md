# Beyond Text-to-SQL: Autonomous Research-Driven Database Exploration with DAR

**Source** arXiv · 2025-12-16 · [original](https://arxiv.org/abs/2512.14622) · Ostap Vykhopen, Viktoria Skorik, Maksym Tereshchenko, Veronika Solopova (Mantis Analytics)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes DAR (Data Agnostic Researcher), a multi-agent system that **autonomously explores a database without a user query**, going beyond Text-to-SQL. DAR consists of a 3-layer orchestration architecture of initialization, execution, and synthesis, and leverages BigQuery's native generative AI functions (ML.GENERATE_TEXT, AI.GENERATE, etc.) to **perform all AI computation inside the DB without data movement**. DAR completed the exploratory analysis task in 16 minutes against a human baseline of 7 h 10 m. That said, human experts still hold an edge in contextual interpretation and detection of subtle relationships, so rather than replacing humans, DAR plays a complementary role as an autonomous **"first reader."**

🔴 **The paper contradicts itself on its own headline number** _(flagged 2026-08-01)_. The **abstract and the contributions list** say *"16 minutes, compared to **8.5 hours** for a professional analyst (approximately **32×** faster)"*; **Table 2 and the Discussion** say **7 h 10 m** and *"roughly **27×** faster… (16 minutes vs. 7 hours 10 minutes)."* Both figures are in v2. This archive follows **Table 2 (27:1)**, since it is the one backed by a per-metric breakdown — but the number a reader meets first in the paper is 32×, and citing either without the caveat overstates precision.

⚠️ **The human baseline is two people, not one**: *"a professional data analyst **and a data scientist**"*, and Table 2's column header is **"Human (AVG Time)"** — an average over the pair, n=2.
