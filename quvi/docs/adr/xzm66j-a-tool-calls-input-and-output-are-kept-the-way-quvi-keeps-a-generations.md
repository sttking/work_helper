# xzm66j. A tool call's input and output are kept the way quvi keeps a Generation's — Decision Record

⚠️ **Partially superseded by ADR [v8y5ff](v8y5ff-only-the-data-surface-masks-what-a-tool-call-leaves.md)** (2026-12-15) — the part that says every string is masked before storing; the rest (kept in full, erased with the turn, opened under the turn's scope check, read only) stays.

> Date: 2026-12-15
> Decision: the input and output of a `quvi-agent` tool call are kept as the body of its item, the way quvi keeps a Generation's: masked before storing, erased with the turn under the deployment's retention, opened under the turn's scope check. An MCP tool's result is kept like any other. No cut is applied to what is kept.
> Rejected: qp0169's cut (20 lines · 2,000 characters) and its rule that an MCP tool's result is never kept, applied to what is stored — it was decided for what the chat screen unfolds, and an operator following a failure back needs the whole result; keeping nothing — an operator cannot follow a failure once the sandbox is gone (#10461).
> 영향 도메인: conversation_model

## 1. Context

#10461 asks for a tool call's input and output to survive the sandbox so a failure can be followed. ADR qp0169 settled what the chat unfolds of a call: a cut, and no MCP result content, because the result can be customer data and the chat's store is searched. That ADR did not decide what a durable record keeps.

quvi already keeps what an LLM call was given and returned, masked before storing, for the turn's retention, readable only by whoever may see the turn (TR-I17 · TR-C5 · TR-I22). A tool's result is the same kind of text.

## 2. Decision

Follow what quvi does. Input and output are stored in full as the item's body, every string passing the turn's Masking first; they live and die with the turn; the turn's scope check opens them; the record is read only and not copied (CNM-I18). The chat screen keeps its own display cut from qp0169.

## 3. Why

A second rule for tool text would need its own Masking, retention and access check beside the ones Generations already have. Masking before storing is what makes keeping an MCP result safe enough; a result that cannot be read back cannot explain a failure.

## 4. Consequences

- **`conversation_model.md`** — CNM-I14 says input and output are kept as the item's body under TR-I17, TR-C5 and TR-I22, and that qp0169's cut is display only.
