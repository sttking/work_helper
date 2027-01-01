package com.daquv.quviagent.llm.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Purpose: refactor-safety — context window 해석의 "목록에서 어느 항목의 한도를 쓸 것인가" (input → output)
 * 실제 조회({@code fetchContextWindow})와 연결 테스트의 캐시 선반영이 이 규칙 하나를 공유한다 —
 * 갈리면 캐시에 심긴 값과 조회했을 때 나올 값이 달라진다. 연결 테스트의 성패 판정에는 쓰지 않는다.
 */
public class ModelInfoTest {

    private static ModelInfo model(String id, Integer window) {
        return new ModelInfo(id, window);
    }

    @Test
    public void shouldResolveWindowOfExactlyMatchingId() {
        List<ModelInfo> models = List.of(model("other", 4096), model("qwen3-32b", 32768));
        assertThat(ModelInfo.resolveContextWindow(models, "qwen3-32b")).contains(32768);
    }

    @Test
    public void shouldNotGuessAcrossVendorPrefix() {
        // 설정값은 정규화 없이 요청 model 필드로 나간다 — "anthropic/x" 와 "x" 는 서로 다른 두
        // 문자열이고 어느 쪽이 통하는지는 provider 만 안다. 추측해서 틀리면 엉뚱한 모델의 한도가 잡힌다.
        List<ModelInfo> models = List.of(model("anthropic/claude-sonnet-4", 200000), model("openai/gpt-4o", 128000));
        assertThat(ModelInfo.resolveContextWindow(models, "claude-sonnet-4")).isEmpty();
        assertThat(ModelInfo.find(models, "claude-sonnet-4")).isEmpty();
    }

    @Test
    public void shouldFallBackToSingleEntryWhenIdMismatch() {
        // vLLM 단일 서빙 서버 — --served-model-name 이 설정과 달라도 후보가 하나뿐이다
        assertThat(ModelInfo.resolveContextWindow(List.of(model("served-name", 8192)), "qwen")).contains(8192);
    }

    @Test
    public void shouldNotGuessAmongMultipleEntries() {
        List<ModelInfo> models = List.of(model("a", 4096), model("b", 8192));
        assertThat(ModelInfo.resolveContextWindow(models, "qwen")).isEmpty();
    }

    @Test
    public void shouldTreatMissingOrNonPositiveWindowAsUnknown() {
        assertThat(ModelInfo.resolveContextWindow(List.of(model("qwen", null)), "qwen")).isEmpty();
        assertThat(ModelInfo.resolveContextWindow(List.of(model("qwen", 0)), "qwen")).isEmpty();
    }

    @Test
    public void shouldResolveNothingForEmptyInputs() {
        assertThat(ModelInfo.resolveContextWindow(List.of(), "gpt-4o")).isEmpty();
        assertThat(ModelInfo.resolveContextWindow(List.of(model("gpt-4o", 128000)), null)).isEmpty();
        assertThat(ModelInfo.resolveContextWindow(List.of(model("gpt-4o", 128000)), "  ")).isEmpty();
    }
}
