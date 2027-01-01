# dbryh0. A Decision Node is decided by a trained head on the served model — Decision Record

> Date: 2026-11-23
> Decision: a Pipeline node that picks one of fixed choices is decided, on a self-served vLLM model, by a Decision Head
>   — a small weight over the model's hidden state at the answer slot, applied by the decoding processor in one
>   forward pass on the serving instance. The head is trained in the deployment on answers a person picks. Everywhere
>   else the node generates as before. LABEL_REVIEW is the first Decision Node.
> Rejected: zero-shot readout of the choice tokens — measured on gpt-oss, the pick follows the letter and the
>   instruction language, not the content; a pooling/classify runner — one engine runs one runner, so a second process
>   would load the weights twice; extending `compute_logits` with extra vocabulary rows — a model-internal method,
>   more fragile across vLLM versions than a logits processor; a server-wide `processed_logprobs` mode — it changes
>   what every other logprobs reader gets, while spelling the probabilities as output passes any gateway; generated
>   verdicts as labels — they froze period-value columns and dropped columns; storing hidden states — they go stale with
>   the model and the answers are enough to extract them again.
> 영향 도메인: decision, column_label_gate, pipeline, ui_glossary

## 1. Context

LABEL_REVIEW decides, per result column, whether a turn's Column Label freezes as it is, freezes reworded, or is held
(CL-I12). It generated that decision: 16–28 s of reasoning per turn on gpt-oss-120b. The decision is a choice among
three, which a classifier over the model's own hidden state can make in one forward pass. A shadow measured the
untrained version first — reading the probabilities of the choice letters at the answer slot — over real turns: the
pick followed the letter (B in English, reassigned letters gave every meaning at high confidence), and permuting the
order or calibrating against a content-free input lowered the confidence without moving the pick. The hidden-state
capture on the same requests worked on a live server, and the decoding processor gained a decision readout that adds a
head's correction to the label logits and spells the probabilities as its output.

## 2. Decision

- A **Decision Node** is a Pipeline node with a fixed choice set; it stays a Pipeline node. LABEL_REVIEW is the first;
  Schema Linking (in place of TABLE_SELECTOR) and the places that use lexical search are the later ones, where vLLM
  paths drop BM25 and n-gram search.
- On `vllm` with a known answer-slot format and the decoding processor confirmed, a node with a Decision Head on that
  fits its prompt hash and model is decided by the head. LABEL_REVIEW generates only the wording of the columns the head
  picks "reword", and any column whose score did not come back. Other providers generate as before; no new fallback.
- The deployment's knowledge reaches the head through the node prompt (Version axis) and the Training Set only; custom
  context is not read on the head path.
- Answers are picked by people on the Decision Training page (Context bundle): Training Set, Training Run and Decision
  Head tabs. A Training Run renders each answered example with the chosen Version's node prompt, sends it with a
  capture id, reads the hidden state back from the model server, trains an L2-regularized softmax correction from zero
  on the label scores the processor itself reports, and evaluates on a held-out share against the untrained readout and
  the recorded verdicts. A person applies the head.
- Storage is three Universe-axis tables (`v3.0.0`): Training Example, Training Run, Decision Head; decision inputs,
  results and weights live in text_store, decision inputs sealed.

## 3. Why

The head keeps one copy of the weights and one KV cache: a decision request is batched with generation on the same
instance. Training only the correction keeps the untrained readout as the starting point and the backbone frozen, so
a head costs seconds of CPU in quvi and no GPU of its own. Binding it to the prompt hash and model makes every change
that would invalidate it visible as a resting head instead of a silently wrong one. People pick answers because the
generated verdicts that would have been the cheap labels are wrong in exactly the cases the head must get right.

## 4. Consequences

- **`decision.md`** — new domain: DN-I1–DN-I10, DN-C1–DN-C4, DN-A1–DN-A3.
- **`column_label_gate.md`** — CL-I12: with a Decision Head on, the review is per column by the head, and generation
  covers only the reworded and unscored columns (DN-I2).
- **`pipeline.md`** — LABEL_REVIEW's note: one LLM call, or per-column head decisions plus that call.
- **`ui_glossary.md`** — Decision Node, Decision Head, Training Set, Training Example, Training Run, Schema Linking.
- The LABEL_REVIEW readout shadow and its yml key are removed.

## Appendix

### Changelog
- **2026-11-23** — Written.
