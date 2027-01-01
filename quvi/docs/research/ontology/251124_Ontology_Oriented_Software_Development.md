# Ontology-Oriented Software Development

**Source** Palantir · 2025-11-24 · [original](https://blog.palantir.com/ontology-oriented-software-development-68d7353fdb12) · **Peter Wilczynski, Product Lead for the Ontology System** (byline verbatim), Palantir Blog. **14 min read**
**Difficulty** L3 · **Verdict** CORE
> ⚠️ **Filename/date pattern across the Palantir series.** Three documents now verified: this one (`251124_` → actual **2024-01-22**), [Logic Tools](251124_Building_With_AIP_Logic_Tools_RAG_OAG.md) (`251124_` → **2024-01-31**), and the Data Tools instalment (`240207_` → body date **2023-12-04**). In each case the body/publication date is internally consistent with the series' own back-references while the prefix is not. Renaming is a mover-pays structural change (`build_catalog.py mv`) affecting many inbound links, so it is flagged for a single series-wide decision rather than done piecemeal.

## Summary
- Palantir's Ontology System product lead proposes ontology-oriented software development, diagnosing enterprise software's core failure as fragmentation sold as modularity.
- The ontology is an abstraction layer whose payoff is translating each component's representation into a shared conceptual model once, so every later application reuses that translation.
- On that single model it exposes three interfaces — GUI, API and NLI — which is its answer to Licklider's human/computer language gap and the basis for human-AI collaboration.

## Progression
[「Ontology — Finding Meaning In Data」](230414_Ontology_Finding_Meaning_In_Data.md) establishes the 3-layer ontology concept; [「Semantic Search」](231129_Building_With_AIP_Semantic_Search.md), 「Process Mining」, [「Data Tools (RAG+OAG)」](240207_Building_With_AIP_Data_Tools_RAG_OAG.md), and 「Virtual Tables」 extend the data integration infrastructure; then [「Reducing Hallucinations With Ontology」](250806_Reducing_Hallucinations_With_Ontology.md) formalizes the hallucination-reduction mechanism with OAG, and [「Connecting AI To Decisions With Ontology」](251124_Connecting_AI_To_Decisions_With_Ontology.md) synthesizes a decision-making architecture with a Data + Logic + Action unified model. This article elevates that ontology into a software development paradigm (OOSD) in its own right, presenting the "Translate Once" principle and a unified model of the three interfaces GUI/API/NLI.

- **prev** [Ontology: Finding Meaning in Data](230414_Ontology_Finding_Meaning_In_Data.md) · 230414
- **prev** [Reducing Hallucinations with the Ontology in Palantir AIP](250806_Reducing_Hallucinations_With_Ontology.md) · 250806
- **prev** [Building with AIP: Semantic Search](231129_Building_With_AIP_Semantic_Search.md) · 231129
- **prev** [Building with AIP: Data Tools for RAG/OAG](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 240207
- **next** [Building with AIP: The Ontology SDK](251125_Building_With_AIP_Ontology_SDK.md) · 251125
- **next** [A Better Conversation: Palantir's CSE Pt 1](251126_Customer_Service_Engine_Pt1.md) · 251126
- **next** [How Palantir AIP Enables UNS for Industry AI](251126_AIP_Enables_UNS_For_Industry_AI.md) · 251126
- **peer** [Connecting AI to Decisions with the Palantir Ontology](251124_Connecting_AI_To_Decisions_With_Ontology.md) · 251124 · [Building with AIP: Logic Tools for RAG/OAG](251124_Building_With_AIP_Logic_Tools_RAG_OAG.md) · 251124
