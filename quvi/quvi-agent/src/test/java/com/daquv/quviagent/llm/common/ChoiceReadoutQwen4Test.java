package com.daquv.quviagent.llm.common;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.LlmMessage;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — Qwen4 의 판정 prompt 는 모델 저장소의 encoder(encoding_qwen4.py)가 reasoning_effort=off 로 그리는 글과
 * 같다. 한 글자만 달라도 모델이 낯선 prompt 를 보고, chat 경로와 앞머리가 갈려 prefix cache 도 맞지 않는다.
 */
class ChoiceReadoutQwen4Test {

    @Test
    void theReadoutIsWhatTheModelsEncoderRendersWithThinkingOff() {
        // encoding_qwen4.py(4d35041) render_string(add_generation_prompt=True, reasoning_effort="off") 의 출력
        String encoder = "<|im_start|>system\nReasoning effort is set to off.<|im_end|>\n"
                + "<|im_start|>system\nS<|im_end|>\n"
                + "<|im_start|>user\nu1<|im_end|>\n"
                + "<|im_start|>assistant\n<think></think>a: Y<|im_end|>\n"
                + "<|im_start|>user\nu2<|im_end|>\n"
                + "<|im_start|>assistant\n<think></think>";

        assertThat(ChoiceReadout.render("qwen4", "S", List.of(LlmMessage.user("u1"), LlmMessage.assistant("a: Y")), "u2"))
                .isEqualTo(encoder);
    }
}
