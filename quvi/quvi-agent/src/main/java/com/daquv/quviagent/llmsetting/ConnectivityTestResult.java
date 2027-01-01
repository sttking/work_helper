package com.daquv.quviagent.llmsetting;

/**
 * LLM 공급자 연결 시험의 판정 — quvi-data 의 것을 옮겼다. 영속하지 않는다.
 *
 * @param message   실패 사유, 또는 성공 시 어떻게 확인했는지(nullable). 어느 쪽이든 노출 길이 제한을 적용한다
 * @param latencyMs 왕복에 걸린 시간(ms) — 성공/실패 모두 계측
 * @param warning   붙기는 했으나 그대로는 못 쓰는 것(nullable) — 화면은 성공 대신 경고로 그린다
 */
public record ConnectivityTestResult(boolean ok, String message, Long latencyMs, String warning) {

    private static final int MAX_MESSAGE_LEN = 500;

    /**
     * 성공 + 부가 정보(어떤 probe 로 확인했는지 — 예: "모델 목록 12개 조회").
     * 실패 사유와 같은 필드를 쓰므로 표시 측은 {@link #ok()} 로 성패를 가른 뒤 메시지를 덧붙인다.
     */
    public static ConnectivityTestResult ok(String message, long latencyMs) {
        return new ConnectivityTestResult(true, truncate(message), latencyMs, null);
    }

    /** 성공했으나 사람이 알아야 할 것이 있다 — 연결은 됐는데 일부를 쓸 수 없는 경우. */
    public static ConnectivityTestResult okWithWarning(String message, String warning, long latencyMs) {
        // warning 은 자르지 않는다 — 외부 예외 문구가 아니라 quvi-data 가 쓴 목록(예: 싣지 못할 tool 전부와 사유)이라,
        // 자르면 저장 전에 고쳐야 할 tool 이 "…" 뒤로 사라진다.
        return new ConnectivityTestResult(true, truncate(message), latencyMs, warning);
    }

    public static ConnectivityTestResult fail(String message, long latencyMs) {
        return new ConnectivityTestResult(false, truncate(message), latencyMs, null);
    }

    /** nanoTime 시작점으로부터 경과 ms. 호출부가 {@code System.nanoTime()} 시작값을 넘긴다. */
    public static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    /** cause 체인을 따라 내려가 가장 구체적인(deepest) 비어있지 않은 메시지. */
    public static String rootMessage(Throwable t) {
        if (t == null) return "Unknown error";
        Throwable cur = t;
        String best = cur.getMessage();
        int hop = 0;
        while (cur.getCause() != null && cur.getCause() != cur && hop < 12) {
            cur = cur.getCause();
            if (cur.getMessage() != null && !cur.getMessage().isBlank()) {
                best = cur.getMessage();
            }
            hop++;
        }
        if (best == null || best.isBlank()) {
            best = t.getClass().getSimpleName();
        }
        return best;
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() <= MAX_MESSAGE_LEN ? s : s.substring(0, MAX_MESSAGE_LEN) + "…";
    }
}
