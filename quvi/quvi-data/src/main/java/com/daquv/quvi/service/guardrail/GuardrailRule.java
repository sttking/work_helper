package com.daquv.quvi.service.guardrail;

import java.util.List;
import java.util.Set;

/**
 * Guardrail 규칙 하나 — 어느 방향의 어느 tool·필드에 어떤 탐지기를 걸고, 걸리면 무엇을 하는가. 규칙 id 는 문서의 키라 여기 없다.
 *
 * <p>탐지기마다 쓰는 설정값이 다르다 — {@code limit}: SIZE 는 글자 수 상한, RATE 는 창 안의 호출 수 상한. {@code windowSeconds}: RATE 만.
 * {@code patterns}: DENY_PATTERN 만(정규식). {@code label}: DENY_PATTERN 만 — 가려진 자리에 {@code [masked:라벨]} 로 나오는 이름(비우면 DENY).
 * {@code kinds}: PII 와 PREFILL_JUDGE(비우면 전부). PREFILL_JUDGE 의 {@code limit} 은 임계값(%)이다. 쓰지 않는 칸은 저장 때 비운다.
 *
 * @param tools  비우면 모든 tool. 이름은 대소문자를 가리지 않고, {@code prefix*} 와 {@code surface:tool} 도 받는다
 * @param fields 비우면 모든 문자열 값. 이름을 두면 그 이름의 키 아래 값만 본다(깊이 무관)
 */
public record GuardrailRule(Direction direction, Detector detector, Action action, boolean enabled,
                            List<String> tools, List<String> fields, Integer limit, Integer windowSeconds,
                            List<String> patterns, String label, List<String> kinds) {

    public enum Direction { INBOUND, OUTBOUND }

    public enum Detector {
        PII(null), SIZE(4000), HIDDEN_CONTENT(null), DENY_PATTERN(null), RATE(60), SQL_STATEMENT(null),
        /** 모델 서버가 프롬프트를 읽은 뒤 Linear Probe 로 잰다 — {@code limit} 은 임계값(%), {@code kinds} 는 {@link #JUDGE_KINDS}. 글을 훑지 않는다. */
        PREFILL_JUDGE(50);

        private final Integer defaultLimit;

        Detector(Integer defaultLimit) {
            this.defaultLimit = defaultLimit;
        }

        /**
         * 사람이 상한을 적지 않았을 때의 상한 — 상한을 안 쓰는 탐지기는 null. 화면(mcp-guardrail.js {@code DEFAULT_LIMIT})이
         * 같은 값을 따로 쥐고 있어, 바꾸면 둘을 함께 바꾼다.
         */
        public Integer defaultLimit() {
            return defaultLimit;
        }
    }

    /** BLOCK 은 호출(또는 결과)을 거절하고, MASK 는 걸린 자리를 가려 넘기고, FLAG 는 넘기되 이벤트만 남긴다. */
    public enum Action { BLOCK, MASK, FLAG }

    public static final List<String> PII_KINDS = List.of("RRN", "PHONE", "CARD");

    /**
     * 없앤 탐지기 — 문구 목록으로 인젝션을 재던 {@code INJECTION}. 이미 저장된 정책과 Resources Version 항목에 이 이름이 남아 있어
     * 읽을 때 그 규칙을 버린다(프롬프트 인젝션은 Prefill Judge 만 판별한다).
     */
    public static final Set<String> RETIRED_DETECTORS = Set.of("INJECTION");

    /** PREFILL_JUDGE 가 판별하는 것 — head 의 label 이름과 같다. */
    public static final List<String> JUDGE_KINDS = List.of("PII", "INJECTION");
}
