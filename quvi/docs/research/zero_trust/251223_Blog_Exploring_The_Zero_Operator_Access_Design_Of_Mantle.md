# Exploring the zero operator access design of Mantle

**Source** AWS · 2025-12-23 · [original](https://aws.amazon.com/blogs/machine-learning/exploring-the-zero-operator-access-design-of-mantle/) · Anthony Liguori (AWS)
**Difficulty** L2 · **Verdict** PERIPHERAL
⚠️ A vendor's statement of its own design: the post names the properties and the access paths removed, not the mechanism behind them, and nothing in it is independently verified.

## Summary
- Mantle, Bedrock's next-generation inference engine, is built for zero operator access: AWS says it intentionally excluded any technical means for its operators to reach customer data.
- Systems are administered by automation and secure APIs; SSH, Session Manager and serial consoles are not installed anywhere in Mantle, and every inference software update must be signed and verified.
- Data-handling services run in an immutable environment backed by EC2 instance attestation and NitroTPM measurements; the post says no operator (AWS, customer or model provider) can access prompts.

## Progression
- **see also** [Securing Agents in Production: Agentic Runtime](../agent_engineering/260122_Securing_Agents_In_Production_Agentic_Runtime.md) · 260122
