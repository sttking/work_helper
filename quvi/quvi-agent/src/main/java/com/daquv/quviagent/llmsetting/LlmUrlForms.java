package com.daquv.quviagent.llmsetting;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 공급자(LLM 공급자 종류)마다 받는 Endpoint URL 의 꼴. 어긋남을 알리는 데만 쓴다 — 꼴 검사는 어림이라 막는 근거로 쓰지 않는다
 * (서비스 계정 gemini 는 주소를 쓰지 않는다). 화면(quring-web 의 LLM 설정)이 같은 꼴을 따로 적으니 함께 고친다.
 */
public final class LlmUrlForms {

    private static final Pattern CLAUDE = Pattern.compile("/messages/?$");
    private static final Pattern GEMINI = Pattern.compile(":(stream)?generateContent", Pattern.CASE_INSENSITIVE);
    private static final Pattern OPENAI = Pattern.compile("/(chat/completions|responses)/?$");
    private static final Pattern VERTEX_ENDPOINT = Pattern.compile("/endpoints/[^/?]+");
    private static final Pattern OPENROUTER = Pattern.compile("/api/v1(/|$)");

    private LlmUrlForms() {}

    /** @return 이 공급자가 받는 주소 꼴의 설명(화면 언어와 무관하게 적는다), 주소를 쓰지 않는 공급자(vertex)는 null */
    public static String expected(String modelType) {
        if (modelType == null) {
            return null;
        }
        return switch (modelType.toLowerCase(Locale.ROOT)) {
            case "claude" -> "…/v1/messages";
            case "gemini" -> "host, …/v1beta or …/v1beta/models/<model>:generateContent";
            case "openrouter" -> "…/api/v1";
            case "gpt", "vllm" -> "host, …/v1 or …/v1/chat/completions";
            case "vertex-endpoint" -> "…/endpoints/<id>";
            default -> null;
        };
    }

    /**
     * 이 주소가 이 공급자의 꼴이 아닌가. 모르면 false — 어긋난다고 말할 수 있을 때만 true.
     * gpt·vllm·gemini 는 호스트·/v1·전체 경로를 다 받으므로, 다른 공급자만 쓰는 꼴이 남은 것만 어긋남이다.
     */
    public static boolean unfits(String modelType, String url) {
        if (modelType == null || url == null || url.isBlank()) {
            return false;
        }
        String u = url.trim();
        return switch (modelType.toLowerCase(Locale.ROOT)) {
            case "claude" -> !CLAUDE.matcher(u).find();
            case "gemini" -> CLAUDE.matcher(u).find() || OPENAI.matcher(u).find() || VERTEX_ENDPOINT.matcher(u).find();
            case "vertex-endpoint" -> !VERTEX_ENDPOINT.matcher(u).find();
            case "openrouter" -> !OPENROUTER.matcher(u).find();
            case "gpt", "vllm" -> CLAUDE.matcher(u).find() || GEMINI.matcher(u).find() || VERTEX_ENDPOINT.matcher(u).find();
            default -> false;
        };
    }
}
