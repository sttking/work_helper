# LLMflation — LLM Inference Cost is Going Down Fast

**Source** a16z · 2024-11-12 · [original](https://a16z.com/llmflation-llm-inference-cost/) · Guido Appenzeller (a16z / Andreessen Horowitz)
**Difficulty** L2 · **Verdict** CORE

## Summary
- LLM inference cost for equivalent performance is falling 10x per year, a trend the piece names "LLMflation" and backs with data.
- Tracking the price of models at the same performance level with the MMLU benchmark as anchor confirms roughly a 1,000x cost reduction over three years.
- The trend directly moves the API-vs-self-serving break-even point, the cost constraints of agent pipeline design, and model routing strategy.

## Progression
| Related document | Relationship |
|----------|------|
| [FrugalGPT (230509)](230509_FrugalGPT_How_To_Use_LLMs_Reducing_Cost.md) | Model-selection strategy for cost optimization. LLMflation further reinforces the need for cascade |

If 「Trends in the Dollar Training Cost of Machine Learning Systems (230131)」 quantified the time-series trend of training cost, and "Groq Inference Tokenomics: Speed, But At What Cost?" decomposed the inference side into cost-per-token·hardware BOM units, this piece shifts that axis to the **time series of inference unit cost at equivalent performance (MMLU anchor)** and names it the "LLMflation" trend of 10× annual decline. Decomposing the 1000× three-year decline into five drivers — GPU generation·quantization·software optimization·small models·competitive margin compression — is a more macro advance than prior cost analyses. It also holds that the cascade strategy of ["FrugalGPT: How to Use Large Language Models While Reducing Cost and Improving Performance"](230509_FrugalGPT_How_To_Use_LLMs_Reducing_Cost.md) is further reinforced amid the unit-cost-decline trend, connecting the cost-optimization discussion to "model selection·routing" design decisions.

- **prev** [FrugalGPT: How to Use Large Language Models While Reducing Cost and Improving Performance](230509_FrugalGPT_How_To_Use_LLMs_Reducing_Cost.md) · 230509
- **rival** [Why compute might get 10x more expensive in coming years](../foundations/260729_Blog_Why_Compute_Might_Get_10x_More_Expensive_In_Coming_Years.md) · 260729 — Monotone inference-cost decline vs a 10-15x price rise; opposite price vectors on the same market
