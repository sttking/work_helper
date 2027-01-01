package com.daquv.quviagent.llm.config;

import lombok.Builder;
import lombok.Getter;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Collections;

import com.daquv.quviagent.llm.egress.EndpointCandidates;
import com.daquv.quviagent.llm.egress.EndpointHealth;
import com.daquv.quviagent.llm.auth.RequestCredential;

@Getter
public class LlmConfig {

    /**
     * 인증 타입을 명시적으로 정의하는 Enum
     */
    public enum AuthType {
        SERVICE_ACCOUNT,  // Vertex AI SDK with JSON key file
        ADC,              // Vertex AI SDK with the server's own account (Application Default Credentials)
        API_KEY,          // Generative Language API with API key
        NONE              // No authentication (for vllm)
    }

    // 필수 필드
    private final String url;
    private final String modelName;
    private final String modelType; // vllm, gemini, gpt, claude
    private final double temperature;
    /** temperature 를 어느 층도 정하지 않아 제품 기본값을 쓴 것인지 — gpt 와 추론하는 vllm 모델에는 싣지 않고 모델 권장값에 맡긴다. */
    private final boolean temperatureDefaulted;
    /** null = 비워 둠 — 요청에 싣지 않는다({@link #requestMaxTokens()}). */
    private final Integer maxTokens;
    /** null = 어느 층도 정하지 않음 — 싣지 않아 모델 서버의 권장값이 선다. 받는 provider 만 싣는다. */
    private final Double topP;
    /** null = 어느 층도 정하지 않음 — 싣지 않아 모델 서버의 권장값이 선다. 받는 provider 만 싣는다. */
    private final Integer topK;

    // 선택 필드 (기본값 제공)
    private final int thinkingBudget;
    private final String verbosity;
    private final String effortLevel;
    private final String apiKey;
    private final String jsonKeyFile;
    /** 서버 계정(ADC)으로 Google Cloud 를 부른다 — key 파일이 없어 project 는 {@code googleCloudProject} 가 준다. */
    private final boolean applicationDefaultCredentials;
    /** ADC 일 때만 쓰는 Google Cloud project ID. 서비스 계정 key 파일은 자기 {@code project_id} 를 쓴다. */
    private final String googleCloudProject;

    // 인증 타입
    private final AuthType authType;

    /**
     * 요청마다 새로 만드는 인증(Entra ID 토큰·AWS SigV4). null 이면 {@code apiKey} 를 그대로 싣는다. gpt·claude·vllm 만
     * 쓴다.
     */
    private final RequestCredential requestCredential;

    // 커스텀 헤더
    private final Map<String, String> customHeaders;

    /**
     * Chat Completions 요청 body 의 최상위 필드 조정. 값이 null 인 key 는 빼고, 그 밖의 값은 그 자리에
     * 넣거나 바꾼다. 비어 있으면 아무것도 하지 않는다.
     */
    private final Map<String, Object> bodyOverrides;

    /**
     * 토큰 스트리밍 기본값. {@code LlmRequest.streaming} 이 설정되지 않은 경우 이 값을 사용한다.
     * 호출 측이 매번 지정하는 경우가 많으므로 대부분 false 로 둔다.
     */
    private final boolean streamingDefault;

    /**
     * 한 턴에 여러 tool 을 동시에 부를 수 있는지 여부의 session 기본값.
     * null = 호출 측에서 per-request 로 결정, non-null 이면 {@code LlmRequest.parallelToolCalls} 가 null 일 때 이 값 사용.
     */
    private final Boolean parallelToolCalls;

    // Vertex AI (OpenAI-compatible) 전용 필드
    /**
     * Vertex AI 리전 (예: {@code us-central1}, {@code asia-northeast3}, {@code global}).
     * {@code modelType=vertex}(managed: Gemini · MaaS) 일 때 {@code endpoints/openapi} URL 조립에 사용.
     * project ID 는 SA json 에서, ADC 면 {@code googleCloudProject} 에서 온다.
     * {@code modelType=vertex-endpoint}(self-deployed) 는 이 필드 대신 {@code url} 을 그대로 사용한다.
     */
    private final String vertexLocation;

    /**
     * 모델 context window(입력 토큰 한도). null = 미지정 — 호출 측이
     * {@code fetchContextWindow()} 자동 조회 또는 자체 fallback 으로 해석한다.
     * 값이 있으면 커스텀 고정값으로 자동 조회보다 우선.
     */
    private final Integer contextWindowTokens;

    /**
     * 이 config 를 쓰는 사람의 개인 조정. <b>아직 적용되지 않은 층</b>이라 여기 실려 다닌다 —
     * node 조정보다 나중에 얹혀야 하므로 base 에 미리 접을 수 없다. 적용은 node 조정과 함께
     * 한 자리에서 일어난다.
     *
     * <p>대개 null 이다(개인 조정이 없는 것이 정상). 사람 없이 만드는 config(관리·테스트 경로)에도
     * 없다.
     */
    private final LlmOverride personalOverride;

    /**
     * 단일 construction 경로 — 모든 {@code LlmConfig} 는 {@code LlmConfig.builder()} (신규) 또는
     * {@code base.toBuilder()} (rebind) 로만 생성된다. 생성자 본문이 유일한 default/normalization 지점:
     * customHeaders·bodyOverrides 방어적 복사·unmodifiable wrap, 선택 String 필드 null→"" 보정, {@code authType} 파생.
     * (생성자가 {@code private} 이므로 telescoping 으로 회귀 불가 — {@code new LlmConfig(...)} 자체가 컴파일 불가)
     */
    @Builder(toBuilder = true)
    private LlmConfig(String url, String modelName, String modelType, double temperature, boolean temperatureDefaulted,
                     Integer maxTokens, Double topP, Integer topK, int thinkingBudget, String verbosity, String effortLevel, String apiKey,
                     String jsonKeyFile, boolean applicationDefaultCredentials, String googleCloudProject,
                     Map<String, String> customHeaders, Map<String, Object> bodyOverrides,
                     boolean streamingDefault,
                     Boolean parallelToolCalls, String vertexLocation,
                     Integer contextWindowTokens, LlmOverride personalOverride,
                     RequestCredential requestCredential) {
        this.url = url;
        this.modelName = modelName;
        this.modelType = modelType;
        this.temperature = temperature;
        this.temperatureDefaulted = temperatureDefaulted;
        this.maxTokens = maxTokens;
        this.topP = topP;
        this.topK = topK;
        this.thinkingBudget = thinkingBudget;
        this.verbosity = verbosity != null ? verbosity : "";
        this.effortLevel = effortLevel != null ? effortLevel : "";
        this.apiKey = apiKey != null ? apiKey : "";
        this.jsonKeyFile = jsonKeyFile != null ? jsonKeyFile : "";
        this.applicationDefaultCredentials = applicationDefaultCredentials;
        this.googleCloudProject = googleCloudProject != null ? googleCloudProject : "";
        this.customHeaders = customHeaders != null ? Collections.unmodifiableMap(new HashMap<>(customHeaders)) : Collections.emptyMap();
        // Map.copyOf 는 null 값을 거부한다 — null 이 "빼기" 라서 쓸 수 없다.
        this.bodyOverrides = bodyOverrides != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(bodyOverrides)) : Collections.emptyMap();
        this.streamingDefault = streamingDefault;
        this.parallelToolCalls = parallelToolCalls;
        this.vertexLocation = vertexLocation != null ? vertexLocation : "";
        this.contextWindowTokens = contextWindowTokens;
        this.personalOverride = personalOverride;
        this.requestCredential = requestCredential;

        // AuthType 결정 로직
        this.authType = determineAuthType(apiKey, jsonKeyFile, applicationDefaultCredentials);
    }

    private static AuthType determineAuthType(String apiKey, String jsonKeyFile, boolean applicationDefaultCredentials) {
        boolean hasApiKey = apiKey != null && !apiKey.isEmpty();
        boolean hasJsonKeyFile = jsonKeyFile != null && !jsonKeyFile.isEmpty();

        // 둘 다 설정된 경우 JSON Key File을 우선 (SERVICE_ACCOUNT)
        if (hasJsonKeyFile) {
            return AuthType.SERVICE_ACCOUNT;
        } else if (applicationDefaultCredentials) {
            return AuthType.ADC;
        } else if (hasApiKey) {
            return AuthType.API_KEY;
        } else {
            return AuthType.NONE;
        }
    }
    
    /** 서비스 계정 key 파일이든 서버 계정(ADC)이든 Google Cloud 자격 증명으로 Vertex AI 를 부르는 연결인지. */
    public boolean usesGoogleCloudCredentials() {
        return authType == AuthType.SERVICE_ACCOUNT || authType == AuthType.ADC;
    }

    /** 운영자가 적은 그대로 — 이중화면 쉼표·공백으로 이은 후보 목록. 다른 설정으로 옮겨 담거나 키로 쓸 때 이것을 쓴다. */
    public String getUrlSpec() {
        return url;
    }

    /**
     * 요청에 싣는 출력 상한. 비워 둔 모델은 null — 그 필드를 싣지 않아 모델 서버의 기본값이 선다. 필드가 필수인 Claude 만 채워 보낸다.
     */
    public Integer requestMaxTokens() {
        if (maxTokens != null) {
            return maxTokens;
        }
        return "claude".equalsIgnoreCase(modelType) ? LlmSettings.CLAUDE_REQUIRED_MAX_TOKENS : null;
    }

    /** 입력 천장을 셀 때 출력 몫으로 떼는 토큰 — 설정한 출력 상한, 비웠으면 {@link LlmSettings#OUTPUT_RESERVE_TOKENS}. */
    public int outputReserveTokens() {
        return maxTokens != null ? maxTokens : LlmSettings.OUTPUT_RESERVE_TOKENS;
    }

    /** 같은 모델 endpoint 를 가리키는 프로세스 전역 key — 캐시·실측 profile 이 모두 이것으로 모델을 구분한다. */
    public String modelKey() {
        return modelType + "|" + url + "|" + modelName;
    }

    /** 모델 서버를 가리키는 식별자로 쓸 때의 값 — 후보가 여럿이어도 늘 첫 후보라 살아 있다는 판단이 바뀌어도 바뀌지 않는다. */
    public String primaryUrl() {
        List<String> candidates = EndpointCandidates.parse(url);
        return candidates.size() > 1 ? candidates.get(0) : url;
    }

    /** 이 호출이 쓸 주소. 후보가 여럿이면 살아 있다고 판단한 첫 후보라 부를 때마다 달라질 수 있다 — 한 번 읽어 쥐고 쓴다. */
    public String getUrl() {
        List<String> candidates = EndpointCandidates.parse(url);
        return candidates.size() > 1 ? EndpointHealth.shared().resolve(candidates) : url;
    }

    /**
     * 모든 커스텀 헤더를 반환
     */
    public Map<String, String> getAllCustomHeaders() {
        return customHeaders;
    }
}
