package com.daquv.quviagent.llm.gemini;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * API key 연결에서 운영자가 적은 주소 하나 → 부를 endpoint. 주소는 서버만 정하고 모델은 늘 등록한 이름이다 — 호스트, {@code …/v1beta},
 * {@code …/models/{model}:generateContent} 를 다 받고, 마지막 꼴에 적힌 모델은 읽지 않는다.
 *
 * <p>이중화 후보 목록이 아니라 후보 하나를 받는다. 생성 계열은 주소에 적힌 query 를 지킨다.
 */
public final class GeminiUrls {

    private static final String MODELS = "/models/";
    private static final Pattern ENDS_WITH_VERSION = Pattern.compile("/v\\d+[a-z0-9]*$");

    private GeminiUrls() {
    }

    public static String generate(String url, String model) {
        return modelUrl(url, model) + ":generateContent" + query(url, null);
    }

    static String stream(String url, String model) {
        return modelUrl(url, model) + ":streamGenerateContent" + query(url, "alt=sse");
    }

    static String countTokens(String url, String model) {
        return modelUrl(url, model) + ":countTokens" + query(url, null);
    }

    /** 모델 하나의 정보({@code models.get}). */
    static String modelUrl(String url, String model) {
        return base(url) + "/" + modelPath(model);
    }

    static String models(String url) {
        return base(url) + "/models";
    }

    /** gateway 가 {@code …/v1beta/models} 대신 여는 OpenAI 꼴 목록({@code /v1/models}). 주소에서 만들 수 없으면 empty. */
    static Optional<String> gatewayModels(String url) {
        String base = base(url);
        return base.endsWith("/v1") || !ENDS_WITH_VERSION.matcher(base).find()
                ? Optional.empty() : Optional.of(withoutVersion(base) + "/v1/models");
    }

    /** Decisions API 는 {@code v1beta} 에만 있다. */
    static String decisions(String url) {
        String base = base(url);
        return (ENDS_WITH_VERSION.matcher(base).find() ? withoutVersion(base) + "/v1beta" : base) + "/decisions";
    }

    /** Live API 의 WebSocket — 경로가 정해져 있고 {@code v1beta} 에만 있어 적힌 주소에서는 서버와 그 앞 경로만 가져온다. */
    static String live(String url) {
        String base = base(url);
        String server = ENDS_WITH_VERSION.matcher(base).find() ? withoutVersion(base) : base;
        return server.replaceFirst("^http", "ws")
                + "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
    }

    static String modelPath(String model) {
        return model.startsWith("models/") ? model : "models/" + model;
    }

    /** 주소에 적힌 모델 — 부르는 데는 쓰지 않는다. */
    public static Optional<String> writtenModel(String url) {
        String path = path(url);
        int models = path.lastIndexOf(MODELS);
        if (models < 0) {
            return Optional.empty();
        }
        String model = path.substring(models + MODELS.length());
        int action = model.indexOf(':');
        model = action < 0 ? model : model.substring(0, action);
        return model.isBlank() ? Optional.empty() : Optional.of(model);
    }

    /** 한 client 가 쓰는 endpoint 규칙 전부 — 다음 후보의 주소도 그 후보가 적힌 꼴과 무관하게 같은 규칙으로 만든다. */
    static List<UnaryOperator<String>> modes(String model) {
        return List.of(url -> generate(url, model), url -> stream(url, model), url -> countTokens(url, model),
                url -> modelUrl(url, model), GeminiUrls::models, url -> gatewayModels(url).orElseGet(() -> models(url)),
                GeminiUrls::decisions);
    }

    private static String base(String url) {
        String path = path(url);
        int models = path.lastIndexOf(MODELS);
        if (models >= 0) {
            // 모델 앞까지는 적은 그대로다 — /v1 이나 …/publishers/google 아래에 모델을 두는 서버도 있다.
            return path.substring(0, models);
        }
        path = path.replaceAll("/+$", "");
        if (path.endsWith("/models")) {
            path = path.substring(0, path.length() - "/models".length());
        }
        return ENDS_WITH_VERSION.matcher(path).find() ? path : path + "/v1beta";
    }

    private static String withoutVersion(String base) {
        return base.substring(0, base.lastIndexOf('/'));
    }

    private static String path(String url) {
        String u = url.trim();
        int query = u.indexOf('?');
        return query < 0 ? u : u.substring(0, query);
    }

    // alt 는 stream 인지가 정한다 — 적힌 stream 주소의 alt=sse 가 다른 호출에 남지 않게 뺀다.
    private static String query(String url, String own) {
        String u = url.trim();
        int at = u.indexOf('?');
        String written = at < 0 ? "" : Arrays.stream(u.substring(at + 1).split("&"))
                .filter(p -> !p.isEmpty() && !p.startsWith("alt=")).collect(Collectors.joining("&"));
        String joined = own == null ? written : written.isEmpty() ? own : own + "&" + written;
        return joined.isEmpty() ? "" : "?" + joined;
    }
}
