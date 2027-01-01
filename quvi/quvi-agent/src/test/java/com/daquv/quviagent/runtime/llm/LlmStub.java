package com.daquv.quviagent.runtime.llm;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;

/** OpenAI 호환 provider 자리의 가짜 서버 — 받은 요청의 header 를 남기고 정한 status 와 본문으로 답한다. */
public final class LlmStub implements AutoCloseable {

    /** provider 가 거절에 되풀이하는 키 조각 — 화면·턴의 오류에 나오면 안 된다. */
    public static final String REFUSAL_BODY =
            "{\"error\":{\"message\":\"Incorrect API key provided: sk-live-123\",\"type\":\"invalid_request_error\"}}";

    private final HttpServer server;
    public final List<Map<String, List<String>>> headers = new CopyOnWriteArrayList<>();
    public final List<String> paths = new CopyOnWriteArrayList<>();
    public volatile int status = 401;
    /** 거절({@link #status})에 싣는 본문 — 기본은 키 조각을 되풀이하는 {@link #REFUSAL_BODY}. */
    public volatile String refusalBody = REFUSAL_BODY;
    /** 비어 있지 않으면 {@code …/models} 에 200 으로 이 글을 낸다 — 모델 목록(창)을 서빙하는 서버. */
    public volatile String modelsBody = "";
    /** 모델 호출({@code chat/completions}) 요청의 본문. */
    public final List<String> chatBodies = new CopyOnWriteArrayList<>();

    public LlmStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String requestBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            headers.add(Map.copyOf(ex.getRequestHeaders()));
            String path = ex.getRequestURI().getPath();
            paths.add(path);
            if (path.endsWith("/chat/completions")) {
                chatBodies.add(requestBody);
            }
            boolean models = path.endsWith("/models") && !modelsBody.isEmpty();
            byte[] body = (models ? modelsBody : refusalBody).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(models ? 200 : status, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "llm-stub");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    /** {@code …/v1} — provider 가 그 뒤에 자기 경로를 붙인다. */
    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    /**
     * 모델 호출({@code chat/completions}) 의 {@code name} header 값들 — 요청 순서대로. 모델 목록 같은 곁 요청은 뺀다. HttpServer 는
     * 이름의 첫 글자만 대문자로 둔다.
     */
    public List<String> header(String name) {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < headers.size(); i++) {
            if (paths.get(i).endsWith("/chat/completions")) {
                values.add(headers.get(i).entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                        .map(e -> e.getValue().get(0)).findFirst().orElse(null));
            }
        }
        return values;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
