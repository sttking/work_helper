package com.daquv.quviagent.mcp;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.Supplier;

import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 게이트가 MCP 서버에 보내는 도구 호출 하나 — 그 호출이 보내는 요청마다 같은 id 가 {@code X-Request-Id} 로 실려, 서버가 그 요청을
 * 서빙하며 남긴 Audit Log 줄이 이 id 를 요청 ID 로 든다. 열린 동안 {@link HttpMcpClient} 가 보낸 token 의 {@code jti} 를 여기 적는다
 * — 게이트의 줄이 그 둘로 서버의 줄과 이어진다.
 *
 * <p>계약: 연 스레드에서 닫는다(try-with-resources). 스레드를 건너지 않는다 — {@link HttpMcpClient} 는 부른 스레드에서 보낸다. 한 호출을 여러
 * 스레드로 나눠 보내는 곳은 {@link #each} 를, 남은 요청을 다른 스레드에 맡기는 곳은 {@link #carry} 를 쓴다.
 * 열린 호출 없이 보낸 요청(도구 목록, Semantic Context 읽기)은 요청마다 새 id 를 싣는다.
 */
public final class McpCall implements AutoCloseable {

    /** quvi-data 가 앞단이 아닌 호출자의 요청 ID 로 받는 헤더. */
    public static final String REQUEST_ID_HEADER = "X-Request-Id";

    /** 서버가 이 도구 호출의 턴으로 PC call 을 만들 때 내미는 값(SHL-C13) — 서버의 audience 마다 quring 이 찍어 싣는다. */
    public static final String TURN_HEADER = "X-Quring-Turn";

    /** 이 호출을 낸 턴의 Workflow id — quvi-data 가 Question 을 연 턴으로 남긴다(SUR-C3). 가리킬 뿐 아무 권한도 싣지 않는다. */
    public static final String WORKFLOW_HEADER = "X-Quring-Workflow-Id";

    private static final ThreadLocal<McpCall> CURRENT = new ThreadLocal<>();

    private final String id;
    private final McpCall previous;
    private final Function<String, String> turnTokens;
    private final Limits limits;
    private String tokenId;
    private String workflowId;

    /**
     * 이 호출이 보내는 요청 하나가 답을 다 받기까지의 한도.
     *
     * @param request  0 이면 한도가 없다
     * @param turnWait 턴 값을 받은 서버에 더 주는 시간 — 그 서버는 PC call 의 카드에 사람이 답하는 동안 아무것도 보내지 않을 수 있다
     */
    public record Limits(Duration request, Duration turnWait) {

        public static final Limits NONE = new Limits(Duration.ZERO, Duration.ZERO);
    }

    private McpCall(String id, McpCall previous, Function<String, String> turnTokens, Limits limits) {
        this.id = id;
        this.previous = previous;
        this.turnTokens = turnTokens;
        this.limits = limits;
    }

    /** 이 스레드에서 새 호출을 연다 — 앞서 열린 호출은 이것을 닫으면 돌아온다. */
    public static McpCall open() {
        return open(null);
    }

    /**
     * @param turnTokens 서버의 audience 로 그 서버에 줄 턴 값을 만드는 함수 — 주지 않을 서버에는 null 을 돌려준다. null 이면 어느 서버에도 주지 않는다
     */
    public static McpCall open(Function<String, String> turnTokens) {
        return open(turnTokens, Limits.NONE);
    }

    public static McpCall open(Function<String, String> turnTokens, Limits limits) {
        return open(null, turnTokens, limits);
    }

    /** @param id 사람의 확인을 기다린 호출을 잇는 것이면 처음 보낸 호출의 id. null 이면 새 호출이다 */
    public static McpCall open(String id, Function<String, String> turnTokens, Limits limits) {
        McpCall call = new McpCall(id == null ? newId() : id, CURRENT.get(), turnTokens, limits);
        CURRENT.set(call);
        return call;
    }

    /** 모델의 턴이 낸 호출이다 — 이 뒤로 보내는 요청이 그 턴의 Workflow id 를 싣는다. */
    public void ofTurn(String workflowId) {
        this.workflowId = workflowId;
    }

    private static McpCall partOf(McpCall call) {
        if (call == null) {
            return null;
        }
        McpCall part = new McpCall(call.id, null, call.turnTokens, call.limits);
        part.workflowId = call.workflowId;
        return part;
    }

    /**
     * 열린 호출 하나를 여러 스레드로 나눠 보낸다 — 일마다 같은 요청 id 와 턴 값, 부른 스레드의 언어를 싣는다. 답은 {@code items} 의 차례대로 다 끝난 뒤에 오고, jti 는
     * 차례가 앞선 일의 것이 남는다. 일이 하나면 부른 스레드에서 그대로 한다.
     *
     * @param work 던지지 않는다 — 실패도 답이다
     */
    static <T, R> List<R> each(List<T> items, Function<T, R> work) {
        if (items.size() < 2) {
            return items.stream().map(work).toList();
        }
        McpCall call = CURRENT.get();
        Supplier<Words.Scope> spoken = Words.capture();
        List<McpCall> parts = new ArrayList<>();
        List<CompletableFuture<R>> answers = new ArrayList<>();
        for (T item : items) {
            McpCall part = partOf(call);
            parts.add(part);
            answers.add(CompletableFuture.supplyAsync(() -> {
                CURRENT.set(part);
                try (Words.Scope here = spoken.get()) {
                    return work.apply(item);
                } finally {
                    CURRENT.remove();
                }
            }, SENDERS));
        }
        List<R> out = answers.stream().map(CompletableFuture::join).toList();
        if (call != null && call.tokenId == null) {
            call.tokenId = parts.stream().map(McpCall::tokenId).filter(Objects::nonNull).findFirst().orElse(null);
        }
        return out;
    }

    /** 지금 열린 호출의 요청 id 와 턴 값을 {@code work} 가 도는 스레드에서도 싣는다 — 이 호출이 먼저 닫혀도 된다. */
    public static Runnable carry(Runnable work) {
        McpCall call = CURRENT.get();
        McpCall part = partOf(call);
        return () -> {
            CURRENT.set(part);
            try {
                work.run();
            } finally {
                CURRENT.remove();
            }
        };
    }

    // 붙은 서버의 수만큼 잠깐 쓰고 논다 — 서버를 기다리는 스레드라 상한을 두면 느린 서버 하나가 다른 대화를 세운다.
    private static final ExecutorService SENDERS = Executors.newCachedThreadPool(task -> {
        Thread thread = new Thread(task, "mcp-read");
        thread.setDaemon(true);
        return thread;
    });

    /** 지금 보낼 요청에 실을 턴 값 — 열린 호출이 없거나 그 서버에 줄 값이 없으면 null. */
    static String turnToken(String audience) {
        McpCall call = CURRENT.get();
        if (call == null || call.turnTokens == null) {
            return null;
        }
        try {
            return call.turnTokens.apply(audience);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 지금 보낼 요청에 실을 Workflow id — 모델의 턴이 낸 호출이 아니면 null. */
    static String workflowId() {
        McpCall call = CURRENT.get();
        return call == null ? null : call.workflowId;
    }

    /** 지금 보낼 요청의 한도 — 0 이면 없다. 열린 호출 없이 보내는 요청에는 없다. */
    static Duration limit(boolean carriesTurn) {
        McpCall call = CURRENT.get();
        if (call == null || call.limits.request().isZero()) {
            return Duration.ZERO;
        }
        return carriesTurn ? call.limits.request().plus(call.limits.turnWait()) : call.limits.request();
    }

    public String id() {
        return id;
    }

    /** 이 호출이 처음 보낸 요청의 token 의 {@code jti}. 아직 보내지 않았거나 token 이 jti 를 싣지 않았으면 null. */
    public String tokenId() {
        return tokenId;
    }

    @Override
    public void close() {
        if (CURRENT.get() != this) {
            return;
        }
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    /** 지금 보낼 요청의 id — 열린 호출이 있으면 그 id, 없으면 이 요청만의 새 id. */
    static String requestId() {
        McpCall call = CURRENT.get();
        return call != null ? call.id : newId();
    }

    /** 요청 하나를 {@code bearer} 로 보냈다 — 열린 호출이 있고 아직 jti 를 적지 않았으면 적는다. token 자체는 두지 않는다. */
    static void sentWith(String bearer) {
        McpCall call = CURRENT.get();
        if (call != null && call.tokenId == null) {
            call.tokenId = jtiOf(bearer);
        }
    }

    // 서명은 보지 않는다 — 이 프로세스가 찍었거나 받아 둔 token 이고, 읽은 값은 기록에만 쓴다. 읽지 못하면 없는 것이다.
    static String jtiOf(String bearer) {
        if (bearer == null) {
            return null;
        }
        String[] parts = bearer.split("\\.", -1);
        if (parts.length != 3) {
            return null;
        }
        try {
            JsonNode claims = JsonMappers.DEFAULT.readTree(
                    new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
            JsonNode jti = claims.path("jti");
            return jti.isTextual() && !jti.asText().isBlank() ? jti.asText() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 보내기 전에 사람에게 먼저 묻는 호출의 id — 승인되면 {@link #open(String, Function, Limits)} 이 이 id 로 연다. */
    public static String newId() {
        return UUID.randomUUID().toString();
    }
}
