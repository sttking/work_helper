# LLM integration and the Portable Language Model — the off-grid claim, and where it is documented

## Overview
- **Vendor**: Pyramid Analytics
- **Product**: Pyramid Decision Intelligence Platform (GenBI)
- **Subsystem**: llm-integration
- **Doc URL**: https://help.pyramidanalytics.com/Content/Root/Guides/AI/LLM_Integration.htm (with https://www.pyramidanalytics.com/genbi-llms/)
- **Captured at**: 2026-08-31
- **Topics**: LLM Manager, Portable Language Model (PLM), watsonx, OpenAI, Azure AI, Mistral, Google Gemini, off-grid GenBI, model selection per data model

## Summary
Two Pyramid-owned pages disagree in scope, and the gap is the whole point of this capture. The **admin documentation** (`LLM_Integration`) lists five supported services — **watsonx, OpenAI (min GPT-4), Azure AI (min GPT-4), Mistral (min mistral-large-latest), Google Gemini (min gemini-1.5-pro-001)** — all of them external endpoints, with no local option described. The **product page** claims a built-in engine: *"The built-in engine is very fast and does not need to be connected to external services to run"* (the **Portable Language Model**, PLM), plus *"IBM's watsonx… can be deployed on-premises, on private clouds, or in hybrid environments. Watsonx integration allows off-grid GenBI applications."* Administration is centralized: *"With the LLM Manager, admins can easily add, remove, or edit LLM providers from a single, user-friendly dashboard"*, and providers can be bound per data model.

## Snapshot context
The second half of the leg-2 question opened by [deployment options](260831_deployment_options.md). Captured 2026-08-31. **The PLM claim is vendor-sourced but marketing-sourced**: it is on Pyramid's own site, not in the administrator guide retrieved here — so it is recorded as a claim with its location, not as a configured capability. Third-party articles restate it more strongly ("metadata only, never raw data, LLM returns a recipe"); that phrasing was not found on any Pyramid page in this capture and nothing below rests on it.

## Key Insights

### ⭐ Two documented paths to an air-gapped agent, and neither needs Pyramid's cloud
The PLM — a built-in engine requiring no external service — and **on-premise watsonx** are different answers to the same constraint. The second is the more verifiable one: watsonx's on-premise deployment is IBM's documented product, so *"off-grid GenBI"* is a composition of two vendors' shipped capabilities rather than a single unverifiable claim. **This is the only vendor in this directory with a documented path from a customer-run install to a disconnected AI surface.**

### The provider floor is a real constraint on the composer
Minimum versions are specified per provider (GPT-4, mistral-large-latest, gemini-1.5-pro-001). A composer that must fill drop zones from a catalog still needs a frontier-class model to do it, which tells against the intuition that constraining the output space lets a small model suffice.

### Per-data-model provider binding
Providers can be attached to different data models, so a deployment can route a sensitive domain to a local engine while leaving others on a cloud API. That granularity is a governance surface, and it is finer than "one LLM per tenant."

### What is documented and what is claimed are not the same shelf
The admin guide is the operational truth (how to configure five external services); the product page is where the disconnected story lives. A buyer asking *"can this run with no egress"* would be answered "yes" by marketing and would find no configuration page for it. **This must be resolved by asking the vendor, not by reading further** — the same disposition this directory reached for Alation's packaging boundary.

## Practical Takeaways
- For any AI-analytics vendor, the question is not *"which LLMs are supported"* but *"is any supported LLM one the customer can run themselves"*. It converts a feature list into a deployment fact.
- An off-grid claim that composes with a **named third-party on-premise model** is more checkable than a proprietary built-in engine, because half of it is somebody else's documented product.
- When marketing and the admin guide disagree in scope, cite both and say which is which. Citing only the stronger one is how a competitor gets over-credited.

## Related Posts
- [AI SDK text-to-VQL (Denodo)](../denodo/260821_ai_sdk_text_to_vql.md)
- [GenAI stack position (Wren AI)](../wrenai/260819_stack_position.md)

## Competitive read

**The first captured vendor with a documented path to a disconnected AI surface.**

(1) **⭐ The on-premise contrast this directory has been narrowing may not survive here.** On-premise topology was found at Wren and Alation, and the distinguishing question moved to the air-gap leg: Wren's air-gap is one pricing bullet with no deployment documentation, and Alation's agent surface is Cloud-only with BYO LLM refused in writing. **Pyramid is the first captured vendor with a documented composition that reaches a disconnected AI surface** — customer-run Kubernetes or Windows/Linux install, plus an LLM the customer hosts. The question: whether the segregated and air-gapped estate described at `README.md` is a room with a competitor already in it, and how well a composer performs there — no longer whether a competitor can enter.

(2) **A built-in language model is infrastructure the vendor owns and must keep current inside a customer's estate.** The PLM is a bundled engine: after delivery the model ages, and in a disconnected estate nothing outside tells anyone that it has. The question this decides: whether the model is vendor-shipped standing infrastructure or customer-supplied, and who bears the maintenance of a component that ages where it cannot be observed — a maintenance question before it is a capability one. → `README.md`.

(3) **Per-data-model provider binding — customer-chosen models at a granularity finer than one per tenant.** Against Alation, BYO LLM is a contrast because that refusal is in writing; here the vendor documents the opposite, so "bring your own LLM" alone distinguishes nothing against this vendor. The question: at what granularity model choice is configured (per deployment, per tenant, per data model), and whether model choice separates anything against this vendor at all. → `README.md`.

(4) **What to check before leaning on any of this.** The PLM's existence as a *configurable* option is unconfirmed: no admin page for it was retrieved. If it turns out to be marketing for a small assistive model rather than the NLQ engine, read (1) narrows to the watsonx path alone — which still stands, because that path is documented on both sides.
