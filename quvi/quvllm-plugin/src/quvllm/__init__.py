"""Decode-time value penalty for SQL literals, as a vLLM logits processor (quvi#5560).

Everything except `penalty`, `processor` (vLLM's V1 adapter) and `processor_v2` (Model Runner V2) is pure Python with
no torch or vLLM import, so the decoding logic is testable without a GPU.
"""

# The one place the version is written: the wheel takes it from here (pyproject), and a release tag must match it.
__version__ = "0.8.4"

PAYLOAD_KEY = "quvi_value_penalty"

# The payload protocol: what a probe reply and a linking reply start with. It changes only when a quvi written for the
# old protocol could no longer talk to this package.
PROTOCOL_MARKER = b"quvllm/1"
