package com.daquv.quvi.dto.eval;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * Eval 한 턴이 끝난 종류 (Outcome-type 축).
 *
 * <p>케이스 저작 시 각 턴이 기대 종류를 선언하고(미선언=PRODUCES_SQL), 실행 응답(status/sqls)을
 * 같은 종류로 분류해 일치 여부를 판정한다. <b>분류는 전부 결정적이다 — LLM judge 를 쓰지 않는다</b>.</p>
 *
 * <p>종류는 quvi-data 가 내는 데이터 레시피의 끝맺음만 가른다. 0행 결과는 SQL 결과의 하나일 뿐이고, 그것이나 SQL 없는
 * 답을 말로 옮기는 것은 orchestrator 의 몫이라 자연어 응답의 종류는 여기 두지 않는다. 범위 밖 질문을 거를지도
 * quvi-data 를 부를지 정하는 orchestrator 의 몫이라 거절의 종류가 없다.</p>
 */
public enum OutcomeType {
    /** SQL 을 산출한다 (+ gold 결과집합 비교). 기대·실제 공통. 미선언 턴의 기본값. */
    PRODUCES_SQL,
    /** ReQuestion 으로 되물어 사용자 입력을 기다린다 — status=input-required. 기대·실제 공통. */
    ASKS_CLARIFICATION,
    /**
     * 실행 실패, 또는 데이터 SQL 없이 끝남. <b>실제(actual) 전용</b> — 기대로 선언할 수 없다.
     * 어떤 기대와도 불일치 → Outcome-type 축 실패.
     */
    ERROR;

    /**
     * 저장된 문자열 → 종류. 알 수 없는 값이면 null(미선언 = {@link #PRODUCES_SQL}).
     *
     * <p>함정: 저장된 값은 케이스 본문 JSON 안에 산다 — 컬럼이 아니라 text_store 조각이라
     * changeset 으로 일괄 치환할 수 없다. 그래서 더는 없는 종류({@code REFUSES}·{@code NO_DATA}·{@code GROUNDED_IN_NOTE}·
     * {@code UNGROUNDED}·{@code EXTERNAL_KNOWLEDGE})도 여기서 터지지 않고 미선언으로 읽혀야 한다 — 예외를
     * 던지면 그 케이스의 후속 턴 JSON 전체가 읽히지 않아 단일 턴으로 조용히 강등된다. 미선언이 된 턴은 SQL
     * 기대로 채점되어 시끄럽게 실패한다 — 0행을 내는 gold 는 통과로 치지 않고, gold 가 없으면 채점할 정답이
     * 없다. 다음 저장 때 미선언으로 다시 쓰인다.</p>
     */
    @JsonCreator
    public static OutcomeType parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return valueOf(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 저장된 기대 종류 → 선언. 선언할 수 없는 종류는 미선언(null = {@link #PRODUCES_SQL})으로 읽는다.
     *
     * <p>함정: {@link #parse} 는 실제 종류도 읽어야 해서 {@link #ERROR} 를 살려 둔다. 저작 검증은 ERROR 선언을 막지만
     * Semantic Layer 파일 import 는 저장 JSON 을 그대로 쓰므로, 저장된 기대를 이것 없이 읽으면 ERROR 기대 턴이 gold 없이
     * 채점되어 실행이 실패한 턴이 통과한다.</p>
     */
    public static OutcomeType storedDeclaration(OutcomeType stored) {
        return stored != null && stored.declarable() ? stored : null;
    }

    /** 선언된 기대 종류 → 채점에 쓰는 종류. 미선언(null)은 {@link #PRODUCES_SQL}. */
    public static OutcomeType effective(OutcomeType declared) {
        return declared != null ? declared : PRODUCES_SQL;
    }

    /** 이 종류를 기대하는 턴이 gold SQL 을 요구하는가 — gold 필요 여부·Result 축 활성 여부의 단일 판정. */
    public boolean requiresGold() {
        return this == PRODUCES_SQL;
    }

    /** 실패 사유에서 기대 쪽을 말하는 구절 — {@link #actualPhrase()} 가 뒤에 붙는다. */
    public String expectedPhrase() {
        return switch (this) {
            case PRODUCES_SQL -> "SQL 을 만들어 답해야 하는데";
            case ASKS_CLARIFICATION -> "사용자에게 되물어야 하는데";
            case ERROR -> "실패해야 하는데";
        };
    }

    /** 실패 사유에서 실제로 일어난 일을 말하는 구절. */
    public String actualPhrase() {
        return switch (this) {
            case PRODUCES_SQL -> "SQL 을 만들어 결과를 냈습니다";
            case ASKS_CLARIFICATION -> "사용자에게 되물었습니다";
            case ERROR -> "실행이 실패했거나 SQL 없이 끝났습니다";
        };
    }

    /** 케이스 저작이 기대로 선언할 수 있는 종류인가 — ERROR 만 실제 전용이라 선언 불가. */
    public boolean declarable() {
        return this != ERROR;
    }
}
