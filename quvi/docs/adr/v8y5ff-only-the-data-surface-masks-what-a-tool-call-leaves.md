# v8y5ff. Only the data surface masks what a tool call leaves — Decision Record

> Date: 2026-12-15
> Relation: partly supersedes ADR xzm66j (its masking before storing).
> Decision: `quvi-agent` stores a tool call's input and output as they arrived or were produced. A data tool's result is already masked by the data surface under the caller's Access Rules; `quvi-agent` adds no masking of its own to the output of Bash, file or any other tool.
> Rejected: masking every string before storing, as a Generation's is — the Masking quvi has is for data columns under Access Rules, and Bash or file output is not data columns, so there is nothing for it to apply to; a pattern filter for secrets in command output — it cannot be exact, and a record that looks masked and is not is worse than one that is plainly not.
> 영향 도메인: conversation_model

## 1. Context

ADR xzm66j kept a tool call's input and output "the way quvi keeps a Generation's", which includes masking before storing (TR-I17). In `quvi-agent` no such masking exists, and the question was whether it should for Bash output, which can carry a token someone printed.

## 2. Decision

Store as arrived or produced. The record is still read only (CNM-I18), erased with the turn (TR-C5), and opened under the turn's scope check (TR-I22).

## 3. Why

The record is read by people who may already see the turn, and the conversation is the person's own work (as qp0169 judged for the chat). Masking exists to keep data a reader may not see from reaching them; it does not fit command output. Data results, the customer data, are masked at the only place that knows the caller's rules.

## 4. Consequences

- **`conversation_model.md`** — CNM-I14 says the data surface masks data results and that other tool output is stored unmasked.
