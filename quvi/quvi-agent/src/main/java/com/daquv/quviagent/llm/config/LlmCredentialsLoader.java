package com.daquv.quviagent.llm.config;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import lombok.Data;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import com.daquv.quviagent.llm.auth.AwsSigV4Credential;
import com.daquv.quviagent.llm.auth.EntraIdCredential;
import com.daquv.quviagent.llm.auth.RequestCredential;

/**
 * 화면에서 등록한 공급자의 자격 항목(DB 에 봉인돼 있다가 열린 JSON 객체 하나)에서 LLM 인증 정보를 읽는다. 파일은 읽지 않는다.
 *
 * 항목의 모양 — 공급자 종류마다 이렇다(vertex 는 vertex-endpoint 와 같은 항목):
 * <pre>
 *   openai·claude·openrouter: { "type": "api_key", "api_key": "sk-..." }
 *   gemini:  { "type": "api_key", "api_key": "AIza..." }
 *            또는 { "type": "service_account", "json_key_file": "/path/to/service-account.json" }
 *            또는 { "type": "adc", "project": "my-gcp-project" }    // 서버 계정(Application Default Credentials)
 *   vllm:    { "type": "none", "api_key": "",
 *              "headers": { "X-Tenant-Id": "...",             // 선택. 모든 provider 공통 — 요청마다 실린다
 *                           "x-session-id": "{cache_key}" },   // 값이 {cache_key} 면 그 요청의 대화 cache 라우팅 키(없으면 빠짐)
 *              "body": { "chat_template_kwargs": null } }       // 선택. Chat Completions 경로만 — null 은 빼기, 값은 바꾸기
 *   vertex:  { "json_key_file": "/path/to/vertex-sa.json",      // Service Account (Bearer; project ID도 여기서 도출)
 *              "location": "us-central1" }                       // modelType=vertex(managed)용 리전. vertex-endpoint 는 공급자 주소를 쓴다
 *            또는 { "type": "adc", "project": "my-gcp-project" }
 * </pre>
 *
 * openai·claude·vllm 항목은 api_key 대신 요청마다 새로 만드는 인증을 쓸 수 있다:
 *   Azure OpenAI(키 접근이 막힌 리소스) —
 *     { "type": "entra_id", "tenant_id": "...", "client_id": "...", "client_secret": "...",
 *       "scope": "...",            // 선택. 기본 https://cognitiveservices.azure.com/.default
 *       "authority_host": "..." }  // 선택. 기본 https://login.microsoftonline.com (국가 cloud 만 바꾼다)
 *   Amazon Bedrock(IAM 서명) —
 *     { "type": "aws_sigv4", "access_key_id": "AKIA...", "secret_access_key": "...",
 *       "session_token": "...",    // 선택. STS 임시 자격증명일 때
 *       "region": "us-east-1",     // 선택. 비면 요청 host 에서 정한다
 *       "service": "bedrock" }     // 선택. 비면 host 로 정한다(bedrock-mantle 은 bedrock-mantle)
 *
 * type 필드:
 * - "api_key": api_key 필드만 사용
 * - "service_account": json_key_file 필드만 사용
 * - "adc": key 파일 없이 서버 계정(Application Default Credentials) + project 필드 (gemini·vertex 만)
 * - "entra_id" / "aws_sigv4": 요청마다 새로 만드는 인증 (openai·claude·vllm 만)
 * - "none": 인증 불필요 (vllm 등)
 * - 없음: 기본값으로 "api_key"로 처리
 */
@Slf4j
public class LlmCredentialsLoader {

    // 요청 인증을 LlmHttpClient 에서 얹는 provider — gemini 는 SDK 경로, openrouter·vertex 는 자기 인증이라 없다.
    private static final Set<String> SIGNED_REQUEST_PROVIDERS = Set.of("openai", "claude", "vllm");

    // Vertex AI 로 가는 provider — 그 길만 Google Cloud 자격 증명을 받는다.
    private static final Set<String> GOOGLE_CLOUD_PROVIDERS = Set.of("gemini", "vertex");

    /**
     * LLM 인증 정보를 담는 내부 클래스.
     */
    @Data
    public static class LlmCredentials {
        // @Data 의 toString 은 모든 필드를 찍는다 — 이 객체가 로그에 실려도 키·gateway 인증 header 값이 새지 않게 뺀다.
        @ToString.Exclude
        private String apiKey;
        private String jsonKeyFile;
        // type 이 adc 일 때만. project 가 비었으면 false 로 두어 "자격증명 없음" 이 된다.
        private boolean applicationDefaultCredentials;
        private String googleCloudProject;
        private String modelName;
        // vertex 전용 (Vertex AI OpenAI-compat). vertex-endpoint 는 url 을 쓰므로 location 무시.
        private String vertexLocation;
        // 운영자가 provider 항목에 적은 추가 header·body 조정. 없으면 빈 map.
        @ToString.Exclude
        private Map<String, String> headers = Map.of();
        private Map<String, Object> body = Map.of();
        // type 이 entra_id·aws_sigv4 일 때만. 필수 값이 빠졌으면 null 이고 apiKey 도 비어 "자격증명 없음" 이 된다.
        private RequestCredential requestCredential;
    }

    /**
     * 한 공급자의 자격 항목(그 항목의 JSON 객체 그대로)에서 인증을 읽는다 — 배포가 화면에서 등록한 공급자의 자격이 이 모양이다.
     *
     * @return 항목이 null 이면 null. 그 밖에는 문자열 칸을 "" 로 채운다
     */
    public static LlmCredentials fromEntry(Map<String, Object> entry, String modelType) {
        if (entry == null) {
            return null;
        }
        String providerKey = normalizeModelTypeToProviderKey(modelType);
        LlmCredentials credentials = extractCredentialsForModelType(
                Map.of("credentials", Map.of(providerKey, entry)), providerKey);
        credentials.setApiKey(stringOrEmpty(credentials.getApiKey()));
        credentials.setJsonKeyFile(stringOrEmpty(credentials.getJsonKeyFile()));
        credentials.setVertexLocation(stringOrEmpty(credentials.getVertexLocation()));
        credentials.setGoogleCloudProject(stringOrEmpty(credentials.getGoogleCloudProject()));
        return credentials;
    }

    /**
     * modelType을 항목의 프로바이더 키로 변환합니다.
     * 
     * @param modelType 모델 타입 (gpt, gemini, claude, vllm)
     * @return 프로바이더 키 (openai, gemini, claude, vllm)
     */
    private static String normalizeModelTypeToProviderKey(String modelType) {
        if (modelType == null || modelType.isBlank()) {
            return "";
        }
        
        String normalized = modelType.toLowerCase(Locale.ROOT).trim();
        
        // gpt -> openai 변환
        if ("gpt".equals(normalized)) {
            return "openai";
        }
        // vertex-endpoint(self-deployed) 는 vertex 와 같은 credentials 항목(SA)을 공유
        if ("vertex-endpoint".equals(normalized)) {
            return "vertex";
        }

        return normalized;
    }

    /** {@code root} 가 null 이면 빈 {@link LlmCredentials} — null 을 돌려주지 않는다. */
    @SuppressWarnings("unchecked")
    private static LlmCredentials extractCredentialsForModelType(Map<String, Object> root, String modelType) {
        if (root == null) {
            return new LlmCredentials();
        }

        Object credentialsObj = root.get("credentials");
        if (!(credentialsObj instanceof Map)) {
            log.warn("LLM 자격 항목에 'credentials' 섹션이 없습니다.");
            return new LlmCredentials();
        }

        Map<String, Object> credentials = (Map<String, Object>) credentialsObj;
        
        // modelType에 해당하는 인증 정보 추출
        String normalizedModelType = modelType != null ? modelType.toLowerCase(Locale.ROOT) : "";
        Object providerObj = credentials.get(normalizedModelType);
        if (providerObj == null) {
            log.warn("LLM 자격 항목에 '{}' 프로바이더가 없습니다.", normalizedModelType);
            return new LlmCredentials();
        }

        if (!(providerObj instanceof Map)) {
            log.warn("LLM 자격 항목의 '{}' 프로바이더 형식이 올바르지 않습니다.", normalizedModelType);
            return new LlmCredentials();
        }

        Map<String, Object> provider = (Map<String, Object>) providerObj;
        LlmCredentials result = new LlmCredentials();

        Object typeObj = provider.get("type");
        String type = typeObj != null ? typeObj.toString() : "";
        String typeLower = type.toLowerCase(Locale.ROOT);

        if ("adc".equals(typeLower)) {
            if (!GOOGLE_CLOUD_PROVIDERS.contains(normalizedModelType)) {
                log.warn("등록한 자격의 {}.type=adc 는 지원하지 않습니다 (gemini·vertex 만).",
                        normalizedModelType);
            } else if (stringOrEmpty(provider.get("project")).isBlank()) {
                log.warn("등록한 자격의 {} (adc) 에 project 가 있어야 합니다.", normalizedModelType);
            } else {
                result.setApplicationDefaultCredentials(true);
                result.setGoogleCloudProject(provider.get("project").toString());
            }
            if ("vertex".equals(normalizedModelType)) {
                result.setVertexLocation(stringOrEmpty(provider.get("location")));
            }
        } else if ("vertex".equals(normalizedModelType)) {
            // vertex / vertex-endpoint 공용: Service Account(json_key_file) + (managed용) Vertex 리전
            Object jsonKeyFileObj = provider.get("json_key_file");
            if (jsonKeyFileObj != null && !jsonKeyFileObj.toString().isBlank()) {
                result.setJsonKeyFile(jsonKeyFileObj.toString());
            } else {
                log.warn("vertex 프로바이더에 json_key_file이 없습니다. vertex 자격의 json_key_file을 확인하세요.");
            }
            result.setVertexLocation(stringOrEmpty(provider.get("location")));
        } else if ("service_account".equals(typeLower)) {
            Object jsonKeyFileObj = provider.get("json_key_file");
            if (jsonKeyFileObj != null && !jsonKeyFileObj.toString().isBlank()) {
                result.setJsonKeyFile(jsonKeyFileObj.toString());
            } else {
                log.warn("service_account 타입인데 json_key_file이 없습니다. modelType: {}", normalizedModelType);
            }
        } else if ("api_key".equals(typeLower) || typeLower.isEmpty()) {
            // API Key 방식: api_key 사용 (type이 없으면 기본값으로 api_key로 처리)
            Object apiKeyObj = provider.get("api_key");
            if (apiKeyObj != null && !apiKeyObj.toString().isBlank()) {
                result.setApiKey(apiKeyObj.toString());
            }
        } else if ("entra_id".equals(typeLower) || "aws_sigv4".equals(typeLower)) {
            if (!SIGNED_REQUEST_PROVIDERS.contains(normalizedModelType)) {
                log.warn("등록한 자격의 {}.type={} 은 지원하지 않습니다 (openai·claude·vllm 만).",
                        normalizedModelType, type);
            } else {
                result.setRequestCredential("entra_id".equals(typeLower)
                        ? entraId(provider, normalizedModelType) : awsSigV4(provider, normalizedModelType));
            }
        } else if ("none".equals(typeLower)) {
            // 인증 불필요 (vllm 등)
            // 빈 credentials 반환
        } else {
            log.warn("알 수 없는 인증 타입: {}. 기본값(api_key)으로 처리합니다.", type);
            Object apiKeyObj = provider.get("api_key");
            if (apiKeyObj != null && !apiKeyObj.toString().isBlank()) {
                result.setApiKey(apiKeyObj.toString());
            }
        }

        result.setHeaders(readHeaders(provider.get("headers"), normalizedModelType));
        result.setBody(readBody(provider.get("body"), normalizedModelType));

        log.debug("LLM 인증 정보 추출 완료 - modelType: {}, type: {}, hasApiKey: {}, hasJsonKeyFile: {}, adc: {}, hasRequestCredential: {}",
                normalizedModelType, typeLower.isEmpty() ? "default" : type,
                result.getApiKey() != null && !result.getApiKey().isBlank(),
                result.getJsonKeyFile() != null && !result.getJsonKeyFile().isBlank(),
                result.isApplicationDefaultCredentials(),
                result.getRequestCredential() != null);

        return result;
    }

    // header 값은 문자열만 받는다 — 숫자·객체를 toString 하면 운영자가 의도하지 않은 값이 wire 에 실린다.
    private static Map<String, String> readHeaders(Object obj, String providerKey) {
        if (obj == null) {
            return Map.of();
        }
        if (!(obj instanceof Map<?, ?> raw)) {
            log.warn("등록한 자격의 {}.headers 가 객체가 아니라 무시합니다.", providerKey);
            return Map.of();
        }
        Map<String, String> headers = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : raw.entrySet()) {
            if (e.getValue() instanceof String value && !value.isBlank()) {
                headers.put(String.valueOf(e.getKey()), value);
            } else {
                log.warn("등록한 자격의 {}.headers.{} 값이 비었거나 문자열이 아니라 무시합니다.",
                        providerKey, e.getKey());
            }
        }
        return headers;
    }

    // null 값은 "그 필드를 빼라" 는 뜻이라 그대로 보존한다.
    private static Map<String, Object> readBody(Object obj, String providerKey) {
        if (obj == null) {
            return Map.of();
        }
        if (!(obj instanceof Map<?, ?> raw)) {
            log.warn("등록한 자격의 {}.body 가 객체가 아니라 무시합니다.", providerKey);
            return Map.of();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        raw.forEach((k, v) -> body.put(String.valueOf(k), v));
        return body;
    }

    private static EntraIdCredential entraId(Map<String, Object> provider, String providerKey) {
        String tenantId = stringOrEmpty(provider.get("tenant_id"));
        String clientId = stringOrEmpty(provider.get("client_id"));
        String clientSecret = stringOrEmpty(provider.get("client_secret"));
        if (tenantId.isBlank() || clientId.isBlank() || clientSecret.isBlank()) {
            log.warn("등록한 자격의 {} (entra_id) 에 tenant_id·client_id·client_secret 이 모두 있어야 합니다.",
                    providerKey);
            return null;
        }
        return new EntraIdCredential(tenantId, clientId, clientSecret,
                stringOrEmpty(provider.get("scope")), stringOrEmpty(provider.get("authority_host")));
    }

    private static AwsSigV4Credential awsSigV4(Map<String, Object> provider, String providerKey) {
        String accessKeyId = stringOrEmpty(provider.get("access_key_id"));
        String secretAccessKey = stringOrEmpty(provider.get("secret_access_key"));
        if (accessKeyId.isBlank() || secretAccessKey.isBlank()) {
            log.warn("등록한 자격의 {} (aws_sigv4) 에 access_key_id·secret_access_key 가 모두 있어야 합니다.",
                    providerKey);
            return null;
        }
        return new AwsSigV4Credential(accessKeyId, secretAccessKey, stringOrEmpty(provider.get("session_token")),
                stringOrEmpty(provider.get("region")), stringOrEmpty(provider.get("service")));
    }

    private static String stringOrEmpty(Object obj) {
        return obj != null ? obj.toString() : "";
    }

}
