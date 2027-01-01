# Dr. NL2SQL: Detecting and Correcting Semantic Errors in NL2SQL Translation

**Source** Proceedings of the ACM on Management of Data (PACMMOD 4(6)) · 2026-12-10 · [original](https://doi.org/10.1145/3856328) · Xinyu Liu, Yuyu Luo (The Hong Kong University of Science and Technology (Guangzhou))
**Difficulty** L2 · **Verdict** CORE
**Source access** The ACM landing page and PDF returned 403 and no preprint copy was found, so this digest rests on the Crossref abstract alone. How the two checkers work, the corrector's risk rule, which base models were tested and the per-model numbers are unverified.

## Abstract

NL2SQL systems often produce SQL that runs but answers the wrong question. The paper reports that these **silent semantic errors** account for over 98% of failures on BIRD. Detecting them is hard because no exact oracle can check SQL against natural-language intent. And because detection is imperfect, a corrector acting on it can flag correct SQL as wrong and make it worse by revising it. **Dr. NL2SQL** is a *detection-first* framework that keeps error detection separate from SQL correction. Detection uses two checkers. An **NL-aware Checker** tests whether the SQL matches the question's intent, and a **DB-aware Checker** validates it against data and schema constraints. Together they produce fine-grained diagnostic signals. The **risk-aware corrector** assumes detection is imperfect. It treats those signals as suggestive evidence rather than verdicts, and it corrects only the queries flagged as wrong, leaving correct SQL unchanged. The framework consistently raises the execution accuracy of several state-of-the-art NL2SQL models on BIRD and Spider, by up to **7.4 points absolute overall on BIRD**.
