package com.daquv.quviagent.llm.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.support.JsonMappers;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Purpose: boundary — provider 모델 목록 응답({@code GET …/models}) 파싱 contract
 * 목록 조회 하나를 두 소비자가 공유하므로(연결 테스트 = id, context window 해석 = 한도)
 * 두 wire 포맷(OpenAI 계열 {@code data[].id}, Google Generative Language {@code models[].name})
 * 에서 <b>id 와 토큰 한도를 함께</b> 뽑는지, 목록이 아닌 응답을 예외 없이 빈 목록으로 흡수하는지
 * (호출 측이 "목록 조회 불가" 로 처리) 검증.
 */
public class ModelListParserTest {

    @Test
    public void shouldExtractOpenAiStyleIds() {
        String body = "{\"object\":\"list\",\"data\":["
                + "{\"id\":\"qwen3-32b\",\"object\":\"model\",\"max_model_len\":32768},"
                + "{\"id\":\"gpt-4o\",\"object\":\"model\"}"
                + "]}";
        assertThat(ModelListParser.openAiStyle(JsonMappers.DEFAULT, body))
                .containsExactly(new ModelInfo("qwen3-32b", 32768), new ModelInfo("gpt-4o", null));
    }

    @Test
    public void shouldExtractOpenRouterContextLengthUnderTheSameStyle() {
        // vLLM 은 max_model_len, OpenRouter 는 context_length — 같은 OpenAI 계열 목록에서 키만 다르다
        String body = "{\"data\":[{\"id\":\"anthropic/claude-sonnet-4\",\"context_length\":200000}]}";
        assertThat(ModelListParser.openAiStyle(JsonMappers.DEFAULT, body))
                .containsExactly(new ModelInfo("anthropic/claude-sonnet-4", 200000));
    }

    @Test
    public void shouldStripModelsPrefixForGeminiStyle() {
        // models.list 의 name 은 "models/{id}" — 설정(llm_model_name)과 같은 축으로 맞춰야
        // 모델명 포함 여부 판정이 항상 불일치로 떨어지지 않는다.
        String body = "{\"models\":["
                + "{\"name\":\"models/gemini-2.5-flash\",\"inputTokenLimit\":1048576},"
                + "{\"name\":\"models/gemini-2.5-pro\"}"
                + "]}";
        assertThat(ModelListParser.geminiStyle(JsonMappers.DEFAULT, body))
                .containsExactly(new ModelInfo("gemini-2.5-flash", 1048576),
                        new ModelInfo("gemini-2.5-pro", null));
    }

    @Test
    public void shouldTreatNonPositiveWindowAsAbsent() {
        // 0/음수는 placeholder·미채움 — 신뢰하면 압축 임계가 0 으로 잡힌다
        String body = "{\"data\":[{\"id\":\"a\",\"max_model_len\":0},{\"id\":\"b\",\"context_length\":-1}]}";
        assertThat(ModelListParser.openAiStyle(JsonMappers.DEFAULT, body))
                .containsExactly(new ModelInfo("a", null), new ModelInfo("b", null));
    }

    @Test
    public void shouldSkipEntriesWithoutId() {
        String body = "{\"data\":[{\"object\":\"model\"},{\"id\":\"\"},{\"id\":\"only-real\"}]}";
        assertThat(ModelListParser.openAiStyle(JsonMappers.DEFAULT, body))
                .containsExactly(new ModelInfo("only-real", null));
    }

    @Test
    public void shouldReturnEmptyListWhenArrayFieldMissing() {
        // 200 이지만 목록 형태가 아닌 응답(프록시 안내 페이지 등) — 예외가 아니라 빈 목록이어야
        // 호출 측이 "실제 호출 fallback" 으로 넘어간다.
        assertThat(ModelListParser.openAiStyle(JsonMappers.DEFAULT, "{\"error\":\"nope\"}")).isEmpty();
        assertThat(ModelListParser.geminiStyle(JsonMappers.DEFAULT, "{\"data\":[{\"id\":\"x\"}]}")).isEmpty();
    }

    @Test
    public void shouldReturnEmptyListOnMalformedOrBlankBody() {
        assertThat(ModelListParser.openAiStyle(JsonMappers.DEFAULT, "not-json")).isEmpty();
        assertThat(ModelListParser.openAiStyle(JsonMappers.DEFAULT, "")).isEmpty();
        assertThat(ModelListParser.openAiStyle(JsonMappers.DEFAULT, null)).isEmpty();
    }

    // vLLM 은 서빙 이름(id) 뒤의 원 모델 경로를 root 로 준다 — 이름이 계열을 감출 때 계열을 읽는 자리다
    @Test
    public void shouldKeepVllmRootBesideTheServedName() {
        String body = "{\"data\":[{\"id\":\"llm\",\"root\":\"openai/gpt-oss-120b\",\"max_model_len\":40960}]}";
        List<ModelInfo> models = ModelListParser.openAiStyle(JsonMappers.DEFAULT, body);

        assertThat(models).containsExactly(new ModelInfo("llm", 40960, "openai/gpt-oss-120b"));
        assertThat(ModelInfo.resolveRoot(models, "llm")).contains("openai/gpt-oss-120b");
        assertThat(ModelInfo.resolveRoot(models, "renamed")).contains("openai/gpt-oss-120b");
    }

    // owned_by 는 같은 OpenAI 호환 wire 뒤의 서버를 가린다 — vllm 이름에 붙은 게이트웨이와 vLLM 서버를 나누는 자리다
    @Test
    public void shouldKeepOwnedByToTellTheServerBehindTheWire() {
        String body = "{\"data\":[{\"id\":\"llm\",\"owned_by\":\"vllm\",\"max_model_len\":40960}]}";
        List<ModelInfo> models = ModelListParser.openAiStyle(JsonMappers.DEFAULT, body);

        assertThat(ModelInfo.resolveOwner(models, "llm")).contains("vllm");
        assertThat(ModelInfo.resolveOwner(ModelListParser.openAiStyle(JsonMappers.DEFAULT,
                "{\"data\":[{\"id\":\"llm\"}]}"), "llm")).isEmpty();
    }

    @Test
    public void shouldReadTheGeminiOutputLimitAndASingleModelEntry() {
        String list = "{\"models\":[{\"name\":\"models/gemini-2.5-flash\",\"inputTokenLimit\":1048576,"
                + "\"outputTokenLimit\":65536}]}";
        assertThat(ModelListParser.geminiStyle(JsonMappers.DEFAULT, list))
                .containsExactly(new ModelInfo("gemini-2.5-flash", 1048576, null, null, 65536));

        String single = "{\"name\":\"models/gemini-2.5-flash\",\"inputTokenLimit\":1048576,\"outputTokenLimit\":65536}";
        assertThat(ModelListParser.geminiModel(JsonMappers.DEFAULT, single))
                .contains(new ModelInfo("gemini-2.5-flash", 1048576, null, null, 65536));
        assertThat(ModelListParser.geminiModel(JsonMappers.DEFAULT, "{\"error\":{\"message\":\"not found\"}}")).isEmpty();
        assertThat(ModelListParser.geminiModel(JsonMappers.DEFAULT, "not json")).isEmpty();
    }
}
