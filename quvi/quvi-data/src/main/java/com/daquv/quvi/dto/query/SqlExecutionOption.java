package com.daquv.quvi.dto.query;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * SQL 실행 옵션 — {@code /nl2sql} 이 SQL 을 어디까지 다루는지 고른다. 어느 값도 자연어 답을 쓰지 않는다.
 */
public enum SqlExecutionOption {
    /**
     * DB 에 붙지 않고 파싱만으로 문법 완성도 검증 ({@code SqlCompiler}).
     * DB Source 불필요 — DB 없는 환경에서 LLM SQL의 문법 검증만 빠르게 거를 때 사용.
     * 파싱 실패 시 error response → self-correction loop.
     */
    NO_EXECUTION,

    /** SQL 완전 실행 + SafeGuard 재시도. 비면 이것이다. */
    EXECUTE;

    /** 응답을 글로 쓰게 하던 옛 값 — 새 turn 요청에서는 거부하고, 저장된 실행 기록에서는 {@link #EXECUTE} 로 읽는다. */
    static final String RETIRED_WITH_RESPONSE = "WITH_RESPONSE";

    public static final String RETIRED_WITH_RESPONSE_MESSAGE =
            "sqlExecutionOption WITH_RESPONSE 는 더 이상 지원하지 않습니다 — EXECUTE 를 쓰세요(SQL 과 행은 같고, "
                    + "답 문장은 만들지 않습니다).";

    /**
     * 요청 본문(REST·WebSocket)의 값. 옛 {@code WITH_RESPONSE} 는 조용히 {@code EXECUTE} 로 바꾸지 않고 거부한다 —
     * 그 이름은 답 문장을 약속하는데 이제 그 답이 없어서, 바꿔 받으면 호출자는 빈 {@code text} 를 오류로 알아챌 길이 없다.
     */
    @JsonCreator
    public static SqlExecutionOption fromWire(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (isRetired(raw)) {
            throw new RetiredOptionException(RETIRED_WITH_RESPONSE_MESSAGE);
        }
        String v = raw.trim();
        try {
            return valueOf(v);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("sqlExecutionOption 은 NO_EXECUTION·EXECUTE 중 하나입니다: " + v);
        }
    }

    /**
     * nl2sql 요청 본문이 실은 옛 {@code WITH_RESPONSE} 인가. 그 요청 DTO 는 읽을 때 거부하지 않고 이것으로 표시만 남긴다 — 거부는
     * 재개인지 가린 뒤라야 한다: 재개는 요청 값을 쓰지 않으므로 그 값 때문에 되물음의 답이 거부되면 안 된다.
     */
    public static boolean isRetired(String raw) {
        return raw != null && RETIRED_WITH_RESPONSE.equalsIgnoreCase(raw.trim());
    }

    /**
     * 저장된 실행 기록(재개 checkpoint 등)의 값. 옛 {@code WITH_RESPONSE} 는 {@code EXECUTE} 다 — 실행 범위는 같았고, 그 turn 을
     * 이어 끝내는 데 답 문장은 필요 없다. 모르는 값은 null(호출자의 기본값).
     */
    public static SqlExecutionOption fromPersisted(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.trim();
        if (RETIRED_WITH_RESPONSE.equalsIgnoreCase(v)) {
            return EXECUTE;
        }
        try {
            return valueOf(v);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 새 turn 요청이 실어 온 옛 {@code WITH_RESPONSE} — 진입마다 이 문장 그대로 400 으로 돌려준다. */
    public static final class RetiredOptionException extends IllegalArgumentException {
        public RetiredOptionException(String message) {
            super(message);
        }
    }
}
