package com.daquv.quviagent.llm.common;

import java.util.List;
import java.util.Optional;

/**
 * provider 모델 목록({@code GET …/models}) 한 항목 — 모델 id + (있으면) 입력 토큰 한도.
 *
 * <p>목록 조회 하나를 두 소비자가 공유한다. 보는 것이 다르다:
 * <ul>
 *   <li><b>연결 테스트</b>({@code LlmConnectivityTester}) — {@link #find} 로 설정 모델이 목록에
 *       있는지만 본다. 있으면 거기서 판정을 끝내고, 없으면 실패가 아니라 실제 호출 1회로 내려간다
 *       (한도는 보지 않는다).</li>
 *   <li><b>context window 해석</b>({@link com.daquv.quvi.service.workflow.ContextWindowResolver}) —
 *       설정 모델 행의 한도를 골라야 하므로 {@link #resolveContextWindow} 로 내용을 본다.</li>
 * </ul>
 * 목록 응답이 이미 한도를 실어 보내므로 <b>한 번 받아 둘 다 채운다</b> — 이 레코드가 그 자리다.
 *
 * @param id             모델 식별자 (provider 목록이 준 그대로. gemini 는 {@code models/} 접두어 제거 후)
 * @param contextWindow  입력 토큰 한도 — 목록 응답에 없거나 0 이하면 {@code null}
 *                       (예: OpenAI {@code /v1/models}, Anthropic 목록은 한도를 주지 않는다)
 * @param root           vLLM 이 그 이름 뒤에 올린 원 모델 경로(목록의 {@code root}) — 다른 provider 나 없으면 {@code null}
 * @param ownedBy        목록의 {@code owned_by} — 같은 OpenAI 호환 wire 뒤의 서버를 가린다(vLLM 은 {@code "vllm"}). 없으면 {@code null}
 * @param outputLimit    모델이 낼 수 있는 출력 토큰 상한(Gemini {@code outputTokenLimit}) — 목록이 주지 않으면 {@code null}
 */
public record ModelInfo(String id, Integer contextWindow, String root, String ownedBy, Integer outputLimit) {

    public ModelInfo(String id, Integer contextWindow) {
        this(id, contextWindow, null, null, null);
    }

    public ModelInfo(String id, Integer contextWindow, String root) {
        this(id, contextWindow, root, null, null);
    }

    public ModelInfo(String id, Integer contextWindow, String root, String ownedBy) {
        this(id, contextWindow, root, ownedBy, null);
    }

    /**
     * 목록에서 설정 모델명과 <b>완전히 같은</b> id 를 가진 항목.
     *
     * <p>부분/접두어 관용을 두지 않는다 — {@code llm_model_name} 은 운영자가 입력해 정규화 없이
     * 요청 {@code model} 필드로 나가는 값이라, {@code anthropic/claude-sonnet-4} 와
     * {@code claude-sonnet-4} 는 우리 입장에서 서로 다른 두 문자열이고 어느 쪽이 통하는지는
     * provider 만 안다. 추측해서 맞히면 이득이 없고(한도 하나) 틀리면 엉뚱한 모델의 한도가 잡힌다.
     */
    public static Optional<ModelInfo> find(List<ModelInfo> models, String modelName) {
        if (models == null || models.isEmpty() || modelName == null || modelName.isBlank()) {
            return Optional.empty();
        }
        String target = modelName.trim();
        return models.stream().filter(model -> target.equals(model.id())).findFirst();
    }

    /**
     * 설정 모델의 입력 토큰 한도 — {@link #find} 결과의 한도, 없으면 <b>항목이 하나뿐일 때</b>
     * 그 하나의 한도.
     *
     * <p>실제 조회({@link AbstractLlmProvider#fetchContextWindow()})와 연결 테스트의 캐시
     * 선반영이 이 규칙 하나를 공유한다 — 갈리면 캐시에 심긴 값과 조회했을 때 나올 값이 달라진다.
     * <b>연결 테스트의 성패 판정에는 쓰지 않는다</b>: 여기서 못 찾으면 "한도를 모른다"(→ 호출 측
     * char 임계 fallback)일 뿐, "잘못된 모델"이 아니다.
     *
     * <p>단일 항목 fallback 은 vLLM 때문이다: {@code --served-model-name} 으로 붙인 이름이 설정과
     * 달라도 서빙 모델이 하나면 후보가 그것뿐이다. 여러 항목 중에서는 추측하지 않는다 — 엉뚱한
     * 모델의 한도로 압축 임계를 잡으면 조용히 잘린다.
     *
     * @return 양수 한도, 없으면 empty
     */
    public static Optional<Integer> resolveContextWindow(List<ModelInfo> models, String modelName) {
        // 모델명이 없으면 단일 항목 fallback 도 태우지 않는다 — 설정이 불완전한 것이지
        // "이름만 다른 같은 모델" 이 아니다.
        if (models == null || models.isEmpty() || modelName == null || modelName.isBlank()) {
            return Optional.empty();
        }
        return find(models, modelName)
                .or(() -> models.size() == 1 ? Optional.of(models.get(0)) : Optional.empty())
                .map(ModelInfo::contextWindow)
                .filter(window -> window != null && window > 0);
    }

    /** 설정 모델의 출력 토큰 상한 — 항목을 고르는 규칙은 {@link #resolveContextWindow} 와 같다. */
    public static Optional<Integer> resolveOutputLimit(List<ModelInfo> models, String modelName) {
        return resolveEntry(models, modelName)
                .map(ModelInfo::outputLimit)
                .filter(limit -> limit != null && limit > 0);
    }

    /** 설정 모델의 원 모델 경로 — 항목을 고르는 규칙은 {@link #resolveContextWindow} 와 같다. */
    public static Optional<String> resolveRoot(List<ModelInfo> models, String modelName) {
        return resolveEntry(models, modelName)
                .map(ModelInfo::root)
                .filter(root -> !root.isBlank());
    }

    /** 설정 모델 항목의 {@code owned_by} — 항목을 고르는 규칙은 {@link #resolveContextWindow} 와 같다. */
    public static Optional<String> resolveOwner(List<ModelInfo> models, String modelName) {
        return resolveEntry(models, modelName)
                .map(ModelInfo::ownedBy)
                .filter(owner -> !owner.isBlank());
    }

    private static Optional<ModelInfo> resolveEntry(List<ModelInfo> models, String modelName) {
        if (models == null || models.isEmpty() || modelName == null || modelName.isBlank()) {
            return Optional.empty();
        }
        return find(models, modelName)
                .or(() -> models.size() == 1 ? Optional.of(models.get(0)) : Optional.empty());
    }
}
