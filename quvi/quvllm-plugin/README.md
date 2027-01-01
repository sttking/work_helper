# quvllm-plugin

A vLLM logits processor for quvi. While the model writes SQL, it **lowers the probability of a literal
leaving the column's collected value set** — a soft penalty `log ε`, applied once per value; ε = 0 makes it a
hard mask. Design: [quvi#5560](https://github.com/daquv-core/quvi/issues/5560).

Status: the V1 adapter runs on quvi's test server (Decoding Rule, Decision Head, positions). The V2 processor,
hidden states included, and the linking readout (0.4.0) are tested against the runner's fields with vLLM stubbed and
have not yet run on a live server. Installing on a GPU server: [docs/install.md](docs/install.md).

## How it works

1. quvi sends a payload with each SQL_AGENT request (`vllm_xargs`, below).
2. The processor reads the generated tokens as bytes. It waits for the reasoning to end and the SQL
   argument of the target tool call (`ExecuteSql.sql`) to start.
3. A scanner spots value positions — `col =`, `<>`, `!=`, `[NOT] IN (…, …)`, including inside
   `CASE WHEN`. `src/quvllm/sqlscan.py` is a stand-in for quvi's `sqlast` prefix mode.
4. At a value position for a column in the payload, an automaton follows two byte tries: the column's
   values in SQL form (dialect escaping, closing quote included), and spans of the user's question, which are
   exempt: what the question quotes, as written and whatever its length, and runs of whole words, both cut at
   punctuation and, from 0.8.3, with the punctuation as written (`(주)한빛`, `A.B`). No run crosses a line break. Every
   span is a string the question contains. A token whose bytes would leave both gets `T·log ε` added. Once the
   literal has left, it is not penalized again.
5. Each request that carries the payload logs one `request` event (trace id, column and value counts),
   even if its SQL never reaches a value position.
6. Each value position ends in one event — `in_set`, `question_span` or `leave` — with two probability masses, each
   the maximum over the literal's steps, before the penalty: `mass_out` on tokens the penalty hits (leaving both the
   value set and the question spans), and `mass_off_set` on tokens leaving the value set alone. A high `mass_off_set`
   on a `question_span` is the model wanting a value the set lacks — the signal for "that value does not exist".
   Values and SQL text are never logged.

ε = 1 measures without penalizing. ε = 0 masks: a token leaving both the values and the question spans cannot be
chosen. If no token could stay, the literal is left alone rather than leaving nothing to sample.

## Install and serve

Install into the venv vLLM runs in, then name the class explicitly. There is no entry point on purpose:
vLLM loads every processor in `vllm.logits_processors` for every model in the venv.

```bash
pip install --no-index --no-deps quvllm_plugin-<version>-py3-none-any.whl   # the tag's Release asset; development: uv pip install -e <clone>

vllm serve <model> ... --logits_processors <class below>
```

**vLLM 0.12.0 or later; no upper bound is pinned.** The vLLM version is the one the served model needs, so this
package declares no vLLM dependency. Which class depends on vLLM's logits processor interface — vLLM has two:

| vLLM | Model runner | Class |
|---|---|---|
| 0.12.0 – 0.30.x | V1 | `quvllm.processor:ValuePenaltyLogitsProcessor` |
| 0.31.0 – 0.33.x | V2 (the default) | `quvllm.processor_v2:ValuePenaltyLogitsProcessorV2` |
| 0.31.0 – 0.33.x | V1 (`VLLM_USE_V2_MODEL_RUNNER=0`) | `quvllm.processor:ValuePenaltyLogitsProcessor` |
| 0.34.0 and later | V2 | `quvllm.processor_v2:ValuePenaltyLogitsProcessorV2` |

Where the bounds come from (vLLM's release tags):
- **V1 adapter.** `vllm.v1.sample.logits_processor.AdapterLogitsProcessor` exists from 0.11.0. `vllm.tokenizers.cached_tokenizer_from_config` exists from 0.12.0, and 0.11.x keeps it elsewhere. 0.34.0 removed the V1 interface.
- **V2 processor.** `vllm.v1.worker.gpu.sample.logits_processor.interface.LogitsProcessor` exists from 0.31.0, unchanged through 0.34.0.
- **Refusal.** From 0.31.0 the V2 runner refuses a processor that is not a V2 `LogitsProcessor` at startup.

Measured on vLLM 0.32.0: the V1 adapter loads under `VLLM_USE_V2_MODEL_RUNNER=0`. The V2 processor is tested
against the interface with vLLM stubbed, but has not yet run on a live server. Check both again when a vLLM release
changes either interface.

Both adapters read hidden states (capture, positions, decisions, linking) from the model runner itself, which vLLM does not
publish as an interface: each wraps its runner's `sample_tokens` and reads the step's hidden states and batch layout
before the sampler runs. On V2 that is `execute_model_state.hidden_states` and its `input_batch` (`idx_mapping_np`,
`query_start_loc_np`, `num_scheduled_tokens`, `num_computed_tokens_np`, `prefill_len_np`), the same from 0.31.0 to
0.34.0, and on the Qwen4 branch (vllm-project/vllm#71659 at `c427d05`) as read from its source, not yet on a live
server. Check them again when a vLLM release changes the runner; where they are missing the probe says so (below).

- Tool-call formats — quvi names the one in the payload's `format`:

  | `format` | Tool call | Models |
  |---|---|---|
  | `qwen3_xml` | `<function=NAME><parameter=KEY>` raw | Qwen3-Coder, Qwen3.5+, K-EXAONE 2.0, Granite 4.2, Nemotron 3, Step-3.5, MiMo-V2.6 |
  | `qwen4` | the same, between control tokens (below) | Qwen4 |
  | `seed_oss` | the same, in `<seed:tool_call>`, reasoning `<seed:think>` | Seed-OSS |
  | `hermes_json` | `{"name": NAME, "arguments": {...}}` | Hermes, Qwen2.5, Qwen3 (to 2507, Next), EXAONE 4.x, Mi:dm 2.0, kanana-2, A.X, VAETKI, Tri, Motif-3 |
  | `llama3_json` | `{"name": NAME, "parameters": {...}}` | Llama 3.1+ |
  | `harmony` | `to=functions.NAME` … `<\|message\|>{...}` | gpt-oss |
  | `glm` | `<tool_call>NAME<arg_key>KEY</arg_key><arg_value>` raw | GLM-4.5 to 5.x, Ling 3, HyperCLOVA X SEED Think, Gravity |
  | `longcat`, `hy3` | the same, tags `longcat_…` / `…:opensource` | LongCat, Hunyuan 3 |
  | `deepseek_dsml` | `<｜DSML｜invoke name="NAME"><｜DSML｜parameter name="KEY" …>` raw | DeepSeek V3.2, V4 |
  | `minimax`, `ernie` | `<invoke name="NAME"><parameter name="KEY">` raw | MiniMax M2.x, ERNIE 5.5 |
  | `deepseek_v3` | `NAME<｜tool▁sep｜>{...}` or `function<｜tool▁sep｜>NAME` + ```` ```json ```` | DeepSeek V3, R1, V3.1 |
  | `kimi_k2` | `functions.NAME:0<\|tool_call_argument_begin\|>{...}` | Kimi K2 |
  | `kimi_k3` | `<\|open\|>call tool="NAME"…<\|open\|>argument key="KEY"…<\|sep\|>` raw | Kimi K3 |
  | `gemma4` | `<\|tool_call>call:NAME{KEY:<\|"\|>VALUE<\|"\|>}` | Gemma 4 |
  | `mistral` | `[TOOL_CALLS]NAME[ARGS]{...}`, older `[TOOL_CALLS][{"name": …}]` | Mistral, Magistral, Devstral |
  | `solar_open`, `solar_open2` | `<\|tool_call:name\|>NAME<\|tool_call:args\|>{...}` / `<\|tool_arg:value\|>` raw | Solar Open 100B / Open2 |
  | `pythonic` | `[NAME(KEY="VALUE")]` | Llama 4, Llama 3.2 |

  "raw" is the SQL as written; `{...}` is JSON. Each format's markers are in `src/quvllm/formats.py`, from the model's
  chat template or encoder. A format without reasoning markers (`llama3_json`, `pythonic`) ignores `reasoning: true`.
  A `pythonic` value in single quotes is not found.
- vLLM's Mistral tokenizer mode (`--tokenizer-mode mistral`) hands the processor a tekken tokenizer, whose bytes are
  read through `mistral_common`; any other mode reads the Hugging Face tokenizer.
- `qwen4` writes the `qwen3_xml` tool call, but its `<think>`, `</think>`, `<tool_call>` and `</tool_call>` are control
  tokens the tokenizer never forms from text. The plugin takes the tokenizer's added tokens as those, so the same text
  written in ordinary tokens (in the reasoning, the content or an argument) neither ends the reasoning nor opens a call.
  Its prompt ends with `<think>` (`reasoning: true`), or `<think></think>` with reasoning off (`reasoning: false`).
- Speculative decoding (MTP included): on the V1 model runner vLLM refuses custom logits processors with it. Model Runner V2
  takes them and gives a request one logits row per draft token; the V2 processor penalizes each row as if its drafts
  had been written, and a draft row's probability masses reach an event only once its drafts are committed. Decision
  Head works too: the answer slot is the row of the last prompt token, which never has drafts after it in the same step,
  and the spelled probabilities are forced on draft rows as on the others. A step whose drafts adaptive verification
  cut is not read for hidden states.
- Events go to the vLLM server log (`docker logs`) as `quvllm event {json}` lines, through the `vllm.quvllm` logger. With
  tensor parallelism only the first device logs. There is no setting.

## Request payload

`vllm_xargs` takes only flat values, so the payload is one JSON string under `quvi_value_penalty`:

```json
{"vllm_xargs": {"quvi_value_penalty": "{\"format\":\"qwen3_xml\", ...}"}}
```

| Field | Meaning |
|---|---|
| `v` | `1` |
| `format` | One of the tool-call formats above (default `qwen3_xml`) |
| `tool`, `argument` | Default `ExecuteSql`, `sql` |
| `reasoning` | `true` if the output starts inside the reasoning |
| `dialect` | `ansi`, `mysql` or `tsql`; per column overrides it |
| `epsilon` | Default strength in [0, 1] (1 measures, 0 masks); per column overrides it |
| `columns` | Bare column name (case-insensitive) → `{"type": "string"\|"number", "values": [...], "epsilon", "dialect"}` |
| `question` | Recent user messages; their quoted values and word spans are exempt |
| `trace_id` | quvi workflow id, copied into events |
| `probe` | `true` makes this a probe request (above); other fields are ignored |
| `positions` | UTF-8 byte offsets into the prompt whose hidden states are read (Positions, below); needs `capture` or `linking` |
| `linking` | `{"threshold", "head"}`: score the positions here and spell the picks (Linking readout, below) |

A request without `quvi_value_penalty` is left untouched.

## Character-set rule

`rules` in the payload carries rules of kinds besides the value penalty. One is read today:

```json
{"rules": [{"kind": "CHARSET_PENALTY", "site": "ANSWER_TEXT", "sets": ["HAN", "CYRILLIC"], "epsilon": 0.0,
            "allow": "株式會社"}]}
```

While the model writes the **answer text** — after the reasoning and before the first tool call of any tool — a token
that would write a character of one of the sets gets `log ε` added (ε = 1 measures, 0 masks), the way the value penalty
does. It never acts in the reasoning or inside a tool call, so a value the data holds is still written as it is.

| Set | Characters |
|---|---|
| `HAN` | every Han ideograph |
| `TRADITIONAL` | Han characters with a distinct simplified form |
| `SIMPLIFIED` | Han characters that are the simplified form of a distinct traditional one |
| `SHINJITAI` | the Japanese simplified forms (jōyō kanji with an older form) |
| `HIRAGANA`, `KATAKANA`, `CYRILLIC` | the scripts |

The sets overlap (国 is both `SIMPLIFIED` and `SHINJITAI`); the rule blocks their union. A character that reads the same
in traditional and simplified writing is in neither. `allow` lists characters of those sets that the call's context
already holds (what the user wrote, what a tool returned); the model may repeat them.

- A token is judged from the bytes it adds to the incomplete UTF-8 sequence the output ends in. A token that ends
  inside a sequence is penalized when everything the sequence can still become is blocked, so a mask never leaves the
  model in half a character. A lead byte shared with other scripts (E4 also leads the hexagram symbols) is not penalized
  alone; at strength 10 the model that wrote it can only finish with one of them.
- The answer text ends where a tool call of any tool begins: each format names that marker (`Format.call_open`). Text
  written after a call is not answer text.
- `reasoning` must say whether the output starts inside the reasoning. With `true` for a model that does not reason,
  the answer text never opens.
- A rule of a kind or a set this version does not read is left out and named under `skipped` in the `request` event.
- Events: `request` names the sets and how many characters are allowed; `charset` carries the probability mass the
  blocked tokens held at a step (steps of at least 0.01, at most 50 per request), never a character or text. With
  speculative decoding a draft row's mass is not logged.
- The sets that cut inside Han come from Unihan (`tools/gen_charsets.py` writes `src/quvllm/charset_data.py`; the
  generated file is committed).

## Template grammar

A `rules` entry of kind `TEMPLATE_GRAMMAR` keeps what the model writes inside the holes of quvi's answer template — the
`template` argument of `MakeDataResponse` — to the hole grammar quvi reads:

```json
{"kind": "TEMPLATE_GRAMMAR", "site": "TEMPLATE", "tool": "MakeDataResponse", "argument": "template",
 "columns": ["매출", "지역"], "epsilon": 0.0}
```

- A name in a hole is a table (`df`, `table1` …), a column of `columns` (the columns the call's context showed), a
  function the grammar calls (`len`, `round`, `abs`, `int`, `float`, `str`, `min`, `max`, `sum`, `sorted`), a keyword
  (`if`, `else`, `and`, `or`, `not`) or `True`/`False`/`None`.
- After `.` comes `iloc` or an aggregation (`sum`, `mean`, `count`, `tolist`, `to_list`), or, from 0.8.2, an operation
  on rows quvi knows by name (`.loc`, `.groupby`, `.idxmax` …). quvi refuses that hole and tells the model to do it in
  SQL, so the rest of the hole is left alone. Kept out, a model that wanted `.idxmax()` wrote `.iloc[0]` in its place and
  quvi filled the wrong value. Right after a bare table, `.iloc` cannot either: a row is picked from a column
  (`table1['매출'].iloc[0]`).
- A quoted key right after `[` is a column of `columns`.
- A name is kept wherever in a token it starts: a tokenizer writes `.values` or `(name` as one token. From 0.8.1; before,
  only a name that began a token was kept, so `.values` passed. Text before a hole joined with its first name is not read.
- From 0.8.2 the shape around the names is kept too: an aggregation is `()` with nothing inside; `.iloc` is followed by
  `[`; nothing is taken from one value (`.sum().tolist()`), and a list gives a row by `[…]` or `.iloc[…]` only; no slice,
  list or dict; where a value is due, no `if`, `else`, `and`, `or`. Before, a model whose word was kept out went on with
  the names it was left (`.tolist().tolist()…`) to its token limit, and the call came out empty.
- Kept to the grammar is not kept to the right answer: a hole quvi can fill may still not say what the sentence says.
- Literal text around the holes, the `!conversion` and the `:format` are left alone, and so is every other argument.
- Without `columns`, names and keys are left alone; the attributes and the shape are kept.
- The rule names the tool and argument it reads. From 0.8.0 a request may carry it beside value rules (`columns`), which
  read the request's own `tool` and `argument`; the two must differ. Before 0.8.0 this rule replaced them, so the value
  rules of the same request did nothing: quvi sends an older processor only one of the two.

## Prompt judge

A `rules` entry of kind `PROMPT_JUDGE` scores the request's **prompt** before anything is decoded:

```json
{"kind": "PROMPT_JUDGE", "site": "PROMPT", "labels": ["PII", "INJECTION"], "thresholds": [0.5, 0.5], "enforce": [true, true],
 "head": {"dim": 2880, "A": "<base64 float32, K*dim>", "b": [0.0, 0.0], "mean": "<b64 dim>", "scale": "<b64 dim>"}}
```

- At the answer slot (the row of the last prompt token) the head reads that token's final hidden state:
  `p_k = sigmoid(A_k . ((h - mean) / scale) + b_k)`, one independent probability per label (1 to 8 labels).
- `enforce` is one flag per label, or one for all. A label at or over its threshold that is enforced refuses the prompt: nothing is decoded, every row is forced to
  spell `[quvllm:blocked PII,INJECTION]` (the labels that hit), then the end token. A model that starts inside its
  reasoning writes it there, so a client reads both. A label not enforced is only logged.
- Under every threshold the request is decoded under its other rules (value penalty, character sets).
- The hidden state is read the way a decision reads it (both runners, chunked prefill, speculative decoding), so it needs
  the probe's `hidden=yes`. A prompt it cannot score — no hidden state that step, a head of another width — is let
  through, and the `judge` event names why (`skipped`).
- Images and audio need nothing more: the model's own encoders put them into the prompt, and the last token has read
  them. Whether a head trained on a model's text prompts also catches what its images carry is measured per head.
- Events: the `request` event names the labels; `judge` carries `probs`, `hit` and `blocked` — never a token of the
  prompt.
- The final layer only. Reading a middle layer needs a hook inside the model's forward pass, which CUDA graphs and
  `torch.compile` capture; it is not offered.

## Probe

quvi does not take a setting that says "this model server runs the processor"; it asks. A request whose payload is
`{"probe": true}` gets every token forced to spell `quvllm/1 plugin=<version> hidden=<value> capture=<value>`, then
the end token. quvi sends it to `/v1/completions` with a raw prompt and a few output tokens, so no chat template or reasoning
parser touches the output, and treats the marker `quvllm/1` (the payload protocol) coming back as proof that the
processor sits in the decoding path. A server without the processor ignores `vllm_xargs` and answers with ordinary
text.

`hidden` says whether this server can read hidden states, which a decision and a linking request need: `yes`,
`runner` when the model runner is not one whose fields this package reads, and `sharded` under batch-sharded sampling
(`--enable-batch-sharded-sampling`), where each tensor-parallel rank samples only its own rows. quvi decides by
generation when it is not `yes`; a reply with no fields (0.1.0 and before) is taken as `yes`. Before 0.4.0 it also
said `nodir`, when hidden states were read only with the capture directory.

`capture` (0.4.0) says whether a Training Run's capture can be written here: `yes` with the capture directory
mounted, `no` without. Serving never needs it.

## Hidden-state capture

For training a decision head on the served model (quvi#6828); serving does not use it. A request whose payload is `{"capture": "<id>"}` changes
no logits; the processor writes the final hidden state at the request's first sampled position (for a `max_tokens: 1`
completion, the answer slot) to `/var/lib/quvllm/capture/<id>.pt` as `{"id", "h"}` (float32 on CPU), and logs a
`capture` event.

- The directory is the switch: a box that has not mounted it writes nothing (`capture_skipped`, `no_dir`). No setting.
- The id is 1–200 characters from `[A-Za-z0-9_.:-]`; anything else is refused (HTTP 400).
- The logits processor sees no hidden states, so the V1 adapter wraps vLLM's model-side `LogitsProcessor.forward` to
  keep the batch's hidden states for the same step, and the V2 processor reads them where the V2 runner keeps them
  until it samples (`runner_v2`). Rows are matched to requests by slot, since the sampler may reorder them.
- With tensor parallelism only the first device writes. The hidden states are replicated across ranks.
- The answer slot is the row of the step that computes the request's last prompt token. vLLM also hands a request to the
  logits processors on the steps before that — when its prompt is longer than `--max-num-batched-tokens`, or other
  requests used up the step's token budget — and a capture or a decision taken there would read the middle of the
  prompt. On both runners the plugin wraps `sample_tokens` to tell which rows are answer slots, and
  leaves the others alone: no capture, no scoring, no forced text. Where it cannot wrap the runner, every row counts, as
  before.

### Positions

For a head that reads each candidate of one request in place (quvi#7169). A request that carries
`"positions": [offset, ...]` — UTF-8 byte offsets into its prompt, 1 to 8192 of them, each at least 1 — reads the final
hidden state at the token that holds the last byte before each offset. A linking request scores them here (next
section); a capture request gets them written, besides the answer slot. `GET /quvllm/capture/{id}`
then adds `positions: {"dim", "tokens", "ends", "h"}`: the token index and its end byte for each offset in the order asked
(a token that straddles an offset is read whole, so `ends` can exceed the offset), and `h` as base64 float32, one row per
offset.

- The model runner keeps the whole step's hidden states until `sample_tokens` consumes them; the plugin wraps that method
  (both runners) and reads the rows of the requests that asked, so a prompt computed in several chunks is
  collected over its steps. Reading positions changes no logits and needs no directory; only writing a capture does.
- The prefix cache skips computing a cached token, so a wanted position inside the cached part is not available: the
  request is skipped (`capture_skipped`, `prefix_cached`, or a linking reply `skipped`) and quvi asks again with a
  unique `cache_salt`.
- Other reasons for `capture_skipped`: `past_prompt` (an offset beyond the prompt), `no_prompt_ids`.
- Runs on the V1 runner of quvi's test server for Schema Linking; the tests stub both runners.

## Linking readout

For quvi's Linking nodes (Schema Linking, Expression Linking; #18), where one prompt lists every candidate and ends with
one answer slot per candidate. A request whose payload carries `"positions"` and
`{"linking": {"threshold": t, "head": {...}}}` is scored where it is served: at each position,
`p = softmax(A . ((h - mean) / scale) + b)[0]`, the probability that the candidate is needed (a slot has no label logits,
so the head alone scores it). `head` is a decision head over two labels, needed first. At the answer slot the output is
forced to spell the picked positions — those with `p >= t`, or the likeliest one when none reaches it — as
`quvllm/1 3=0.91,17=0.55`: each pick's index into `positions` and its probability, in the order asked, then the end
token. It answers `skipped` when the positions could not be read (`prefix_cached`, `past_prompt`, `dim`, `rows`, or
`no_positions` when the runner could not be read that step), and logs a `linking` or `linking_skipped` event.

- The reply is the whole answer: nothing is written and nothing waits to be read back, so any number of servers behind
  any gateway serve it alike, with or without the capture directory.
- The reply grows with the picks, not with the candidates. Send `max_tokens` for the picks you accept, about 12 per pick
  plus the marker; a reply cut short does not parse.
- The marker tells the reply from text a server without the processor wrote: a gateway that spreads requests over
  servers with and without it gets ordinary text back from the latter.
- Rows are scored on the device as each step is read, so a request keeps two floats per position, not its hidden states.

## Decision readout

For quvi's decision nodes (quvi#6828). A request whose payload carries `{"decision": {"labels": [...], "head": {...}}}`
is scored at its answer slot: `z_k = logit(label_k) + A_k . ((h - mean) / scale) + b_k`, softmax over the labels. Its
output is then forced to spell `A=0.1234,B=0.8213,...` in label order, followed by the end token. The probabilities
travel as text, so the server needs no `--logprobs-mode` change, and any gateway passes them.

- Without `head`, the scores are the label logits alone (the untrained head).
- `head` holds `dim`, `A` (K×dim), `mean` and `scale` (dim) as base64 float32, and `b` (K) as numbers. It is decoded
  once per content hash.
- The output is `skipped` when a label is not one token of the served model, or a head came without the hidden state.
- Send `max_tokens` large enough for the text: about 4 tokens per label.
- Both adapters. On V2 the hidden state comes from `runner_v2`; without it the output is `skipped`.

### Reading a capture back

`--middleware quvllm.capture_route.CaptureRoute` adds `GET /quvllm/capture/{id}` to vLLM's API server.
- It answers `{"id", "dim", "h", "labelLogits"?}`, with `h` as base64 little-endian float32. A decision request's
  capture adds `labelLogits`, the raw label logits at the answer slot in label order. These are the fixed term a head
  is trained against, and the spelled probabilities only approximate them at 4 decimals.
- A read removes the file.
- A capture is on the box that served the request, so a gateway in front must route this path to that box. Only a
  Training Run reads captures; serving reads its answer in the reply (decision and linking readouts).

## Versions and releases

- The version is written once, `__version__` in `src/quvllm/__init__.py`; the wheel takes it from there. Raise it in the
  pull request that changes what ships.
- A tag `quvllm-v<version>` on `main` runs the repository's `.github/workflows/quvllm-plugin-release.yml`: it refuses a
  tag that differs from `__version__`, runs the tests, builds the wheel and attaches it with `SHA256SUMS` to the tag's
  Release. Nothing else publishes. The tag never starts with `v` — a `v*` tag is quvi's product release.
- Up to 0.7.0 the wheel was published from the former repository `daquv-core/quvllm-plugin` (tags `v0.2.0` … `v0.7.0`);
  those Releases stay there.
- The probe marker's number (`quvllm/1`) is the payload protocol, not the package version. It changes only when a quvi
  written for the old protocol could no longer talk to the new plugin.
- 0.1.0 was never tagged: a server that reports no `plugin=` field runs a build from before 0.2.0.

## Develop

```bash
uv venv && uv pip install torch --index-url https://download.pytorch.org/whl/cpu && uv pip install -e '.[dev]' numpy
.venv/bin/python -m pytest
```

Everything but `processor.py` is pure Python, without torch or vLLM.

## Known limits

- The scanner is a heuristic: a column inside a function call (`UPPER(col) =`) or a value compared from
  the left (`'x' = col`) is not a value position, so it is not constrained.
- A token that closes one literal and opens the next (`', '`) is not checked past the close.
- A model that writes Hangul as `\uXXXX` inside JSON arguments leaves the trie on the first escape.
- Korean particles are stripped from question words with a fixed list.
