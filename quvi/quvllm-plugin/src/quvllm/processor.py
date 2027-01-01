"""vLLM adapter on the V1 logits processor interface — vLLM 0.12.0 up to 0.33.x, on the V1 model runner.

vLLM 0.31-0.33 start Model Runner V2 by default and refuse this class there; use `processor_v2` (README, "Install and
serve"), or set VLLM_USE_V2_MODEL_RUNNER=0. vLLM 0.34 removed this interface.

    vllm serve <model> ... --logits_processors quvllm.processor:ValuePenaltyLogitsProcessor

A request without the payload key is left alone, so other clients of the same server are unaffected.
On this runner vLLM refuses custom logits processors when speculative decoding is on; Model Runner V2 (`processor_v2`)
takes them.
"""

import torch

try:
    from vllm import SamplingParams
    from vllm.tokenizers import cached_tokenizer_from_config
    from vllm.v1.sample.logits_processor import AdapterLogitsProcessor
    from vllm.model_executor.layers.logits_processor import LogitsProcessor as ModelLogitsProcessor
except ImportError as e:  # a vLLM without this interface: say what is needed instead of a bare missing name
    raise ImportError(
        "quvllm.processor needs vLLM 0.12.0-0.33.x (V1 AdapterLogitsProcessor, vllm.tokenizers); "
        f"on 0.31 or later use quvllm.processor_v2: {e}"
    ) from e

from . import capture, positions
from .penalty import PenaltyCore


class ValuePenaltyLogitsProcessor(AdapterLogitsProcessor):
    def __init__(self, vllm_config, device: torch.device, is_pin_memory: bool) -> None:
        super().__init__(vllm_config, device, is_pin_memory)
        tokenizer = cached_tokenizer_from_config(vllm_config.model_config)
        self.runner_read = False
        self.core = PenaltyCore(tokenizer, vllm_config.model_config.get_vocab_size(), device,
                                lambda: "yes" if self.runner_read else "runner")
        capture.install(ModelLogitsProcessor)
        try:
            from vllm.v1.worker.gpu_model_runner import GPUModelRunner
        except ImportError:  # a vLLM without this runner: positions are not read, and the probe says so
            pass
        else:
            positions.install(GPUModelRunner, self.core)
            self.runner_read = True

    def is_argmax_invariant(self) -> bool:
        return False

    @classmethod
    def validate_params(cls, sampling_params: SamplingParams):
        PenaltyCore.validate(sampling_params)

    def new_req_logits_processor(self, params: SamplingParams):
        return self.core.request(params)

    def apply(self, logits: torch.Tensor) -> torch.Tensor:
        # The base class hands each request only its row; a capture or a decision needs the row's index into the hidden
        # states the logits were computed from, which is the request's batch index. A request whose prompt is still being
        # computed in chunks gets a row too, but it is not the answer slot yet.
        ready = capture.ready_rows()
        for req_idx, req_lp in self.req_info.items():
            fn = getattr(req_lp, "func", None)
            if hasattr(fn, "take_hidden"):
                fn.waiting = ready is not None and req_idx not in ready
                if not fn.waiting and not fn.hidden_done:
                    fn.take_hidden(capture.last_hidden(), req_idx, logits.shape[0])
                if not fn.waiting and hasattr(fn, "take_positions"):
                    fn.take_positions(capture.step_positions().get(req_idx))
        return super().apply(logits)
