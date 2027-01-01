# Deployment options — every topology named except the one that matters

## Overview
- **Vendor**: Pyramid Analytics
- **Product**: Pyramid Decision Intelligence Platform
- **Subsystem**: deployment
- **Doc URL**: https://www.pyramidanalytics.com/decision-intelligence-platform/deployment-options/
- **Captured at**: 2026-08-31
- **Topics**: on-premises, private cloud, public cloud, multi-cloud, Windows, Linux, Kubernetes, containers, AWS, Azure

## Summary
Pyramid states the full topology matrix: *"On-premises, private cloud, public cloud, multi cloud, any hyper-scale"*, with native installation on **Windows or Linux servers**, **container deployment in Kubernetes**, and named support for AWS and Azure. What the page does **not** contain is any statement about air-gapped or disconnected operation, and it says nothing about where the language model runs.

## Snapshot context
Captured 2026-08-31 as the leg-2 evidence for whether Pyramid can operate in the estates `README.md` describes. The platform half of that question is answered here; the agent half is not, and moves to [LLM integration](260831_llm_integration_and_plm.md).

## Key Insights

### The platform is genuinely customer-operated
Native Windows/Linux installation and Kubernetes containers are both offered, so the deployment is one the customer runs on hardware it owns. This is not the "single-tenant VPC, fully managed" shape that several vendors offer under the word *on-premise* — nothing here implies vendor operation.

### The absence is the finding, and it is load-bearing
An on-premise product page that never says *air-gapped*, *disconnected*, or *no internet access* is not evidence of the capability's absence — but it is evidence that the capability is **not a selling point the vendor leads with**. Compare Denodo, which names Ollama on both its LLM and embedding provider lists in a public repo, and Wren, whose air-gap claim turned out to be one bullet on a pricing page.

### Deployment breadth says nothing about the AI surface
This is the trap the 2026-08-31 sweep was built to catch: Qlik, SAP and Strategy all ship on-premise platforms whose **agent** is cloud-only. A deployment-options page is therefore not an answer to the leg-2 question on its own — it is one of two required documents.

## Practical Takeaways
- Read a deployment page for *who operates it*, not for the word "on-premise" — the word covers both a customer-run Kubernetes install and a vendor-run VPC.
- For any AI-analytics vendor, the deployment page and the LLM configuration page must be read **together**; either alone will mislead.
- A vendor that can run disconnected usually says so in the product documentation, not only in marketing. Silence in the docs is a question, not an answer.

## Related Posts
- [AI SDK text-to-VQL (Denodo)](../denodo/260821_ai_sdk_text_to_vql.md)
- [Stack position (Wren AI)](../wrenai/260819_stack_position.md)

## Competitive read

**On-premise topology is standard for the third vendor in a row, and the pattern is stable enough to state as a rule.**

(1) **Customer-operated on-premise topology, in full.** Native Windows/Linux installation and Kubernetes containers on hardware the customer owns — the third vendor (after Wren and Alation) where an on-premise contrast separates nothing, and the pattern is stable enough to encode: **assume every serious enterprise vendor ships on-premise; the question that separates vendors is segregated and air-gapped operation, not on-premise as such.** → `README.md`.

(2) **The page shows a topology, not a chain of consequences.** An on-premise argument can be "installs locally", or it can be what follows from delivery into an estate that cannot be observed afterwards: what may be permanently running, which external dependencies are admitted, in what shapes the artifact is delivered. Pyramid's page shows the topology and none of that chain. Whether the chain is needed depends entirely on where its LLM runs — [the next document](260831_llm_integration_and_plm.md) is where that is decided. The question: whether a vendor's on-premise story is a topology or a chain of consequences. → `README.md`.

(3) _DEFER — the subject is Kubernetes/Windows/Linux packaging detail; the delivery shapes on the other side are listed at `README.md`, and packaging breadth is not a finding on its own._
