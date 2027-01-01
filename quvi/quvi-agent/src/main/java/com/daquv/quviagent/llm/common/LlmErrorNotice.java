package com.daquv.quviagent.llm.common;

/**
 * provider 실패 → 사용자 답변에 실을 안내 문구. 갈아끼울 것이 없으면 {@code null}.
 *
 * <p><b>why</b>: 실패 예외의 message 는 provider 원문
 * ({@code HTTP request failed: 503 - {"error":{...}}})이라 진단에는 필요하고 사용자에게는 뜻이 없다.
 * 그래서 원문을 지우는 것이 아니라 <b>사용자 자리에서만</b> 갈아끼운다 — 예외 message 는 그대로 남아
 * generation trace·로그로 간다.
 *
 * <p><b>계약</b>: 여기서 문구를 주는 자리는 <b>원문을 trace 에 남기는 것과 짝</b>이다 — 화면에서 원문을
 * 지우므로 운영자가 원인을 짚을 곳이 generation trace 하나뿐이다. notice 를 쓰면서 원문 기록을 빠뜨리면
 * 401(잘못된 키) 같은 설정 오류가 아무 데도 남지 않는다.
 *
 * <p><b>함정</b>: <b>"잠시 후 다시" 라고 말해도 되는 것은 기다리면 실제로 나아지는 상태뿐이다</b>.
 * 설정이 틀려서 나는 실패는 사용자가 몇 번을 다시 보내도 같은 자리에서 실패하므로 관리자를 부르게 한다.
 */
public final class LlmErrorNotice {

    private LlmErrorNotice() {
    }

    /** 안내 문구가 가리키는 provider 실패의 종류 — 실패한 turn 의 사유 분류가 읽는다. */
    public enum Kind {
        RATE_LIMIT, AUTH, CONNECTION, TIMEOUT, PROVIDER
    }

    /** @param throwable async 래퍼로 감싸여 있어도 된다 — cause chain 전체를 훑는다 */
    public static String of(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            // 압축 후 재시도가 처방인 실패라 "사용자에게 할 말"이 아직 없다. 감싼 413/400 이 아래
            // status 분기에 걸리지 않도록 먼저 끊는다.
            if (t instanceof ContextOverflowException) {
                return null;
            }
            if (t instanceof LlmRateLimitException) {
                return RATE_LIMIT_NOTICE;
            }
            // 키·권한이 틀린 배포 설정이라 고칠 수 있는 사람은 관리자뿐이다 — "계속되면" 이 아니라 매번 실패한다
            if (t instanceof LlmAuthenticationException authEx) {
                return AUTH_PREFIX + authEx.getStatusCode() + "). 관리자에게 LLM 설정 확인을 요청해 주세요.";
            }
            if (t instanceof LlmHttpException httpEx) {
                return statusNotice(httpEx.getStatusCode());
            }
            if (t instanceof LlmConnectionException) {
                return CONNECTION_NOTICE;
            }
            if (t instanceof LlmTimeoutException) {
                return TIMEOUT_NOTICE;
            }
        }
        return null;
    }

    /** {@link #of} 가 문구를 주는 실패의 종류. 문구를 주지 않는 실패면 null. */
    public static Kind kindOf(Throwable throwable) {
        return kindOfNotice(of(throwable));
    }

    /**
     * 답이 {@link #of} 가 쓴 문구면 그 종류, 아니면 null — node 가 예외를 답으로 접어 예외가 남지 않은 실패를 가른다.
     *
     * <p>함정: 문장을 고치면 이 대조도 함께 바뀐다 — 문구와 대조가 한 파일에 있는 이유다.
     */
    public static Kind kindOfNotice(String answer) {
        if (answer == null) {
            return null;
        }
        if (answer.equals(RATE_LIMIT_NOTICE)) {
            return Kind.RATE_LIMIT;
        }
        if (answer.startsWith(AUTH_PREFIX)) {
            return Kind.AUTH;
        }
        if (answer.equals(CONNECTION_NOTICE) || answer.startsWith(GATEWAY_PREFIX)) {
            return Kind.CONNECTION;
        }
        if (answer.equals(TIMEOUT_NOTICE)) {
            return Kind.TIMEOUT;
        }
        if (answer.startsWith(UNAVAILABLE_PREFIX) || answer.startsWith(REFUSED_PREFIX)) {
            return Kind.PROVIDER;
        }
        return null;
    }

    private static String statusNotice(int status) {
        // 게이트웨이가 upstream 을 못 잡은 것이라, 엔드포인트가 틀린 배포에서는 기다려도 낫지 않는다
        if (status == HTTP_BAD_GATEWAY || status == HTTP_GATEWAY_TIMEOUT) {
            return GATEWAY_PREFIX + status + "). 같은 증상이 계속되면 관리자에게 문의해 주세요.";
        }
        // 408 은 상대가 늦은 것이라 5xx 와 처방이 같다
        if (status >= HTTP_INTERNAL_SERVER_ERROR || status == HTTP_REQUEST_TIMEOUT) {
            return UNAVAILABLE_PREFIX + status + "). 잠시 후 다시 시도해 주세요.";
        }
        // 나머지 4xx — 모델명 오타(404)·잘못된 요청(400) 처럼 재시도가 답이 아닌 것들.
        // 원인은 고객사 사용자가 아니라 배포 설정에 있으므로 원문(키·엔드포인트가 드러난다) 대신 관리자를
        // 가리키고, 진단은 trace 의 원문으로 한다.
        return REFUSED_PREFIX + status + "). 같은 증상이 계속되면 관리자에게 문의해 주세요.";
    }

    private static final String RATE_LIMIT_NOTICE =
            "LLM 서버 요청이 일시적으로 한도를 초과했습니다(429). 잠시 후 다시 시도해 주세요.";

    private static final String CONNECTION_NOTICE =
            "LLM 서버에 연결하지 못했습니다. 같은 증상이 계속되면 관리자에게 문의해 주세요.";

    private static final String TIMEOUT_NOTICE =
            "LLM 서버가 제한 시간 안에 응답하지 않았습니다. 잠시 후 다시 시도해 주세요.";

    private static final String AUTH_PREFIX = "LLM 서버 인증에 실패했습니다(";
    private static final String GATEWAY_PREFIX = "LLM 서버에 연결하지 못했습니다(";
    private static final String UNAVAILABLE_PREFIX = "LLM 서버가 일시적으로 응답하지 못했습니다(";
    private static final String REFUSED_PREFIX = "LLM 서버가 요청을 처리하지 못했습니다(";

    private static final int HTTP_REQUEST_TIMEOUT = 408;
    private static final int HTTP_INTERNAL_SERVER_ERROR = 500;
    private static final int HTTP_BAD_GATEWAY = 502;
    private static final int HTTP_GATEWAY_TIMEOUT = 504;
}
