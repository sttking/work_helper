# From synthetic enterprise data evaluations to real Microsoft Copilot AI confidence

**Source** Microsoft Research · 2026-10-30 · [original](https://www.microsoft.com/en-us/research/blog/from-synthetic-enterprise-data-evaluations-to-real-microsoft-copilot-ai-confidence/) · Somya Chatterjee, Harshita Sahijwani, Min Chen, Sushmitha Rajeswari Muppa, Dayquan Julienne, Irene Shaffer, Chandra Inguva, Jenny Chen, Minha Hwang, Sam Ade Jacobs
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Copilot is evaluated on fully synthetic enterprise tenants (pharma, capital markets, IT/software) grounded in public O*NET, job postings and SEC filings, so no customer data is used.
- A six-stage pipeline turns generic query templates into industry-specific, environment-grounded queries; automation is estimated to save ~$100K per evaluation dataset.
- Quality is scored by an internal composite (+39% over their first approach, up to >0.9); the post gives no comparison of these scores against real Copilot outcomes.

## Progression
- **prev** [SynAE: A Framework for Measuring the Quality of Synthetic Data for Tool-Calling Agent Evaluations](260522_Paper_SynAE_Framework_Measuring_Quality_Synthetic_Data_Tool_Calling_Agents.md) · 260522 — SynAE measures how well synthetic tool-calling data replicates real trajectories; Copilot's synthetic tenants report no comparison against real outcomes
- **rival** [Predicting model behavior before release by simulating deployment](260616_Blog_Predicting_Model_Behavior_Before_Release_By_Simulating_Deployment.md) · 260616 — Opposite sources for an enterprise eval set: OpenAI replays real deployment traffic, Copilot synthesizes whole tenants because customer data cannot be used
