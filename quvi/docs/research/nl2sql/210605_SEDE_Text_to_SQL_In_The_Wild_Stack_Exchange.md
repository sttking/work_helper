# Text-to-SQL in the Wild: A Naturally-Occurring Dataset Based on Stack Exchange Data

**Source** NLP4Prog at ACL 2021 · 2021-06-09 · [original](https://arxiv.org/abs/2106.05006) · Moshe Hazoom, Vibhor Malik, Ben Bogin (Tel Aviv University / Rupert AI)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Proposes SEDE, a naturally-occurring text-to-SQL dataset written by real users. **It is the naturally-occurring counter-turn to [Spider (180924)](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md)'s curated construction — where Spider had 11 college students write 5,693 queries over 200 databases, SEDE takes 12,023 pairs users had already written for their own data exploration, and that swap is precisely what surfaces the difficulty curation cannot manufacture: underspecification in 87 of 100 sampled queries against Spider's 14.** It consists of 12,023 natural-language–SQL pairs collected from the Stack Exchange Data Explorer and includes real-world challenges rarely present in prior academic benchmarks — underspecification and hidden assumptions (87/100 samples), parameters (40), numerical/text manipulation (35), date arithmetic (15), `DECLARE`/`WITH` (11), `CASE` (10), window functions (8). It points out that conventional exact match and execution accuracy are unsuitable for underspecified queries, and introduces **PCM-F1** (partial-clause comparison).

🔴, perform poorly on our dataset, with a **PCM-F1 value of 50.6%**."* The real gap is nearly three times what the document reported.)_

🔴 _(Also corrected: **"ambiguous column names (11%)" does not exist in the paper.** No such category appears in Table 2; the string `ambig` occurs only in prose about *utterance* ambiguity. The 11 is almost certainly the `DECLARE/WITH` row.)_

## Progression
- **prev** [Spider: A Large-Scale Human-Labeled Dataset for Complex and Cross-Domain Semantic Parsing and Text-to-SQL Task](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md) · 180924 — curated-annotator construction vs naturally-occurring collection; SEDE's Table 2 uses Spider as its comparator column (underspec 87 vs 14)
- **next** [Can LLM Already Serve as A Database Interface? A Big Bench for Large-Scale Database Grounded Text-to-SQL (BIRD)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · 230504
- **next** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112
- **next** [ARCS: Towards Precise Text-to-SQL via Structured Disambiguation](261007_Paper_ARCS_Towards_Precise_Text_To_SQL_Via_Structured_Disambiguation.md) · 261007 — SEDE argued the collection method is the confound and that naturally occurring questions carry the underspecification curation cannot manufacture; ARCS collects ambiguity the same way and enumerates every valid interpretation with its SQL
