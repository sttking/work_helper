# Installing quvllm-plugin on a vLLM server

For the person who runs the GPU server. quvi (the application) needs nothing from you beyond this; it finds the
plugin by asking the model server (step 4).

## What it is, and what it does not do

- A vLLM logits processor, loaded into the vLLM process by a command-line flag. It is pure Python with no dependencies;
  it uses the torch and vLLM already installed.
- It acts only on requests from quvi that carry its payload (`vllm_xargs.quvi_value_penalty`). Every other request is
  left untouched.
- **Decoding Rule**: while the model writes SQL, it lowers the probability of a literal value that is not in the
  column's known values.
- **Decision Head**: it reads the model's hidden state at chosen positions of a request, and scores it with a small
  head quvi sends. To train that head, it writes hidden states as files into `/var/lib/quvllm/capture`, only when
  that directory exists. quvi reads each file back once through `GET /quvllm/capture/{id}`, and the read deletes it.
- It makes no network connection and writes no file other than those captures. Its log lines (`quvllm event {json}`)
  carry counts and probabilities, never values, SQL or prompts.

## 1. Pick the class for your vLLM

| vLLM | Model runner | `--logits_processors` | Decoding Rule | Decision Head |
|---|---|---|---|---|
| 0.12.0 – 0.30.x | V1 | `quvllm.processor:ValuePenaltyLogitsProcessor` | yes | yes |
| 0.31.0 – 0.33.x | V1 (`VLLM_USE_V2_MODEL_RUNNER=0`) | `quvllm.processor:ValuePenaltyLogitsProcessor` | yes | yes |
| 0.31.0 – 0.33.x | V2 (the default) | `quvllm.processor_v2:ValuePenaltyLogitsProcessorV2` | yes | yes |
| 0.34.x | V2 | `quvllm.processor_v2:ValuePenaltyLogitsProcessorV2` | yes | yes |
| later | V2 | `quvllm.processor_v2:ValuePenaltyLogitsProcessorV2` | yes | if the probe says `hidden=yes` |

Decision Head reads hidden states from inside vLLM's model runner, which vLLM does not publish as an interface; the
fields it reads were checked up to 0.34. On a later vLLM, the check in step 4 says whether it still works. It does not
work with batch-sharded sampling (`--enable-batch-sharded-sampling`).

Speculative decoding (MTP included) must be off on the V1 model runner: vLLM refuses custom logits processors with
it there. On Model Runner V2 (0.31.0 and later) Decoding Rule and Decision Head both work with it on.

## 2. Install the wheel

The wheel is one file, `quvllm_plugin-<version>-py3-none-any.whl`, with a `SHA256SUMS` beside it. It needs no network.

```bash
sha256sum -c SHA256SUMS
pip install --no-index --no-deps quvllm_plugin-<version>-py3-none-any.whl     # into the Python vLLM runs in
```

In a container, add it to the vLLM image you already run, so it survives a restart:

```dockerfile
FROM vllm/vllm-openai:<the tag you run>
COPY quvllm_plugin-<version>-py3-none-any.whl /tmp/
RUN pip install --no-index --no-deps /tmp/quvllm_plugin-<version>-py3-none-any.whl && rm /tmp/*.whl
```

## 3. Start vLLM with it

Add to the arguments you already pass:

```bash
vllm serve <model> ... \
  --logits_processors quvllm.processor:ValuePenaltyLogitsProcessor \
  --middleware quvllm.capture_route.CaptureRoute
```

On vLLM 0.31 and later the class is `quvllm.processor_v2:ValuePenaltyLogitsProcessorV2` (step 1).

Serving a Decision Head needs nothing more. To run a Training Run against this server, also mount a directory at
`/var/lib/quvllm/capture` — only the server the Training Run uses needs it. In docker compose:

```yaml
services:
  vllm:
    volumes:
      - /var/lib/quvllm/capture:/var/lib/quvllm/capture
```

A capture is from about ten KB to a few hundred MB (thousands of positions) and is deleted when quvi reads it; a
capture quvi never reads stays until you remove it. With several vLLM servers behind one gateway, point the Training
Run at one server, or route `GET /quvllm/capture/{id}` to the server that answered the request it belongs to. Serving
does not read captures, so it needs no such route.

## 4. Check

```bash
curl -s http://<vllm>/v1/completions -H 'Content-Type: application/json' -d '{
  "model": "<served model name>", "prompt": "ping", "max_tokens": 32, "temperature": 0,
  "vllm_xargs": {"quvi_value_penalty": "{\"probe\": true}"}}'
```

`choices[0].text` must be `quvllm/1 plugin=<version> hidden=yes capture=<yes|no>`:

| `hidden=` | Meaning |
|---|---|
| `yes` | Decoding Rule and Decision Head both work |
| `runner` | Decoding Rule works; this vLLM's model runner is newer than the plugin can read — use a newer plugin |
| `sharded` | Decoding Rule works; turn off batch-sharded sampling for Decision Head |

| `capture=` | Meaning |
|---|---|
| `yes` | A Training Run can read hidden states back from this server |
| `no` | Serving works; mount `/var/lib/quvllm/capture` here to run a Training Run against this server |

Any other text means the plugin is not in the request path (check the flag, or a gateway that drops `vllm_xargs`).

For a Training Run, also check the capture route: `curl -s http://<vllm>/quvllm/capture/%21` must answer
`{"error": "bad capture id"}`. vLLM's own 404 means `--middleware` is missing.

In quvi, the Pipeline screen's SQL_AGENT card stops showing "no decoding processor was found" once quvi has asked.

## Undo

Remove the two flags (and the mount) and restart vLLM. quvi notices on its next check and goes back to generation for
everything; nothing in quvi stops or needs changing.
