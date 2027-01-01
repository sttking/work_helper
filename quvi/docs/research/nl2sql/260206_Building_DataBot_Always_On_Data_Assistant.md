# Building DataBot: Our Always-On Data Assistant

**Source** Sourcegraph · 2026-02-06 · [original](https://sourcegraph.com/blog/building-databot-our-always-on-data-assistant) · Aditya Kalia, **Lead Data Engineer** at Sourcegraph (with Justin Dorfman and Robert Lin credited)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Sourcegraph built DataBot, a Slack agent, to end the "Data Shepherd Problem" — the data team as human router, at 5-10 minutes of context switching per question.
- On Google Cloud Functions and Gemini 2.5 Flash, it composes tools the way an analyst would: Deep Search over source code first, then table schema, then BigQuery, with PostHog and Looker alongside.
- A SCHEMA_CONTEXT prompt carries naming conventions, column semantics, and business logic, and every answer ships its SQL — turning the team's job from querying into auditing.

## Progression
Whereas [“Optimizing AlloyDB AI Text-to-SQL Accuracy”](251219_Google_AlloyDB_Text2SQL_Accuracy.md) presented a methodology for systematically raising accuracy via Descriptive/Prescriptive Context, this article shares the actual operation of a production NL2SQL agent — from the real-world evolution of the SCHEMA_CONTEXT prompt, to Deep-Search-based source-code-level schema understanding, to the Slack workflow shift.

- **prev** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **prev** [QueryGPT — Natural Language to SQL Using Generative AI](240919_Uber_QueryGPT.md) · 240919
- **prev** [Inside Our In-House Data Agent](251001_Inside_Our_In_House_Data_Agent.md) · 251001
- **prev** [Bloomberg PEXA Framework](251201_Bloomberg_PEXA_Framework.md) · 251201
- **prev** [Optimizing AlloyDB AI Text-to-SQL Accuracy](251219_Google_AlloyDB_Text2SQL_Accuracy.md) · 251219
- **prev** [Build Your Own AI Data Analyst](250828_Blog_Build_Your_Own_AI_Data_Analyst.md) · 250828 — in-house-data-agent lineage: general coding agent vs a purpose-built Slack-native assistant
- **peer** [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610
