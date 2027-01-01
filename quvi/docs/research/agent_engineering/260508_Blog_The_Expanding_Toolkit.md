# The expanding toolkit

**Source** Anthropic (Code with Claude) · 2026-05-08 · [original](https://www.youtube.com/watch?v=KLCuxMDZSDg) · Lucas (Research PM, Anthropic) — Code with Claude conference talk on the Claude channel
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: auto-transcript only; it renders "Claude" as "Cloud" in several product names (Claude Code, Code with Claude) and "cache" as "cash". Corrected below.

## Summary
- The thesis in one sentence: "the scaffolding that you had to build last year actually ships with the model today."
- Four absorptions carry it — tool routing and retries, context management, code execution, computer use — each once hundreds of lines of harness, now config or a single API turn.
- The rule that falls out: code compensating for model unreliability has a half-life of months, code connecting the model to your world compounds, so build the agent front door.

## Progression
This is the vendor-side, four-capability statement of a thesis the collection has been assembling piecemeal. 「On Engineering AI Systems that Endure The Bitter Lesson」 argued the general principle — build the thin layer that survives the next model — but as a design heuristic without a list of what specifically was about to be absorbed; this talk supplies that list and dates it. On the individual threads: 「Writing Tools for Agents」 established Anthropic's tool-authoring guidance, which the output-schema tip here extends in a small but concrete way; [Code execution with MCP: Building more efficient agents](251104_blog_anthropic_code_execution_with_mcp.md) argued for code as the agent's interface and is now shipped as a first-party hosted sandbox; and 「Evolving Claude APIs for Agents」 introduced the context-editing and memory primitives that here become "a few lines of config." The context tip has a direct research counterpart in [Squeez: Task-Conditioned Tool-Output Pruning for Coding Agents](../context_memory/260404_Squeez_Task_Conditioned_Tool_Output_Pruning.md), which formalizes exactly the move recommended — drop the raw tool payload, keep the decision it informed. What is genuinely new is the **compensating-versus-connecting split** as an explicit investment rule with a stated half-life, and the "agent front door" framing that turns it into a strategy claim rather than an engineering one.

- **prev** [Code execution with MCP: Building more efficient agents](251104_blog_anthropic_code_execution_with_mcp.md) · 251104 — code-as-interface argument now shipped as a first-party hosted sandbox collapsing the loop into one API turn
- **rival** [The 100-Tool Agent Is a Trap](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md) · 260628 — measured contrary case for pre-filtering: ~78%→~13% selection accuracy over 10→~1000 tools, prescribing an embedding router
- **peer** [Squeez: Task-Conditioned Tool-Output Pruning for Coding Agents](../context_memory/260404_Squeez_Task_Conditioned_Tool_Output_Pruning.md) · 260404 · [Memory and dreaming for self-learning agents](../context_memory/260508_Blog_Memory_And_Dreaming_For_Self_Learning_Agents.md) · 260508
