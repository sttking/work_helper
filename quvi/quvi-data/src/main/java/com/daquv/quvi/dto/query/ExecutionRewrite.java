package com.daquv.quvi.dto.query;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Locale;

/**
 * SQL 이 실행 직전 후처리에서 겪은 변형 한 건 — 실행 경로마다 따로 두지 않는 단일 캐리어다. 질문 경로·federation·
 * NL2SQL 응답({@code rewrites})·Eval(gold 와 pred)·승인한 쓰기의 Audit Log 줄이 모두 이것을 싣고, 어느 판정에도 쓰이지 않는다.
 *
 * <p>함정: JSON 모양({@code kind}·{@code from}·{@code to}·{@code target} 과 {@code kind} 의 이름)은
 * {@code quvi_text_store} 의 run 결과와 외부 응답 필드 {@code rewrites} 에 그대로 남으므로 바꾸지 않는다.
 *
 * <p><b>{@code from} 의 유무가 소비자 계약이다.</b>
 * <ul>
 *   <li>{@code from != null} — <b>치환</b>. {@code from} 은 표시 중인 원문 SQL 에 그대로 등장하므로
 *       소비자가 그 자리를 찾아 제자리에 표시한다(색·hover).</li>
 *   <li>{@code from == null} — <b>주입</b>. 원문에 대응 자리가 없다(RLS 가 없던 조건을 덧붙인다).
 *       제자리 표시가 불가능하므로 소비자는 SQL 밖(캡션)에 따로 나열한다.</li>
 * </ul>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExecutionRewrite(Kind kind, String from, String to, String target) {

    public enum Kind {
        /**
         * 옛 자동 Code Mapping 변환 — 등록 명칭 → 코드값. target=코드 컬럼. 이제 만들지 않는다 — 그 전에 저장된 run 결과의
         * 변형 주석이 이 이름으로 남아 있어 읽기만 한다.
         */
        CODE,
        /** 날짜 템플릿 토큰 → 실행 시점 값. target 없음. */
        DATE,
        /** Access Rule 주입 — 원문에 없던 조건/재작성. from 없음, to=주입된 표현, target=대상 테이블. */
        ACCESS_RULE,
        /**
         * Semantic Layer 이름 해석 — semantic table 이름→실테이블 / semantic column 이름→실컬럼 / expression
         * 이름→그 본문 ({@code applied_rewrites}) / {@code *}·{@code t.*}→semantic schema 판정이 편 열 목록 /
         * 쓰기의 schema 없이 적힌 테이블 이름→DB Source 의 schema 를 붙인 이름.
         * 모두 <b>식별자 치환</b>이라 원문에 앵커가 남는다(구조를 만들지 않는다). target = COLUMN 일 때와
         * {@code *} 일 때 실제로 매칭된 semantic table 이름.
         */
        SL;

        /**
         * 옛 이름을 받아 준다 — {@code kind} 는 {@code quvi_text_store} 의 run 결과 JSON 에
         * <b>이름으로</b> 박히므로, 2026-07-31~08-31 사이에 저장된 행에는 {@code INJECT}/
         * {@code EXPAND} 가, 2026-09-07 이전 행에는 {@code RLS} 가 들어 있다. 이게 없으면 그 run 들의
         * 변형 주석이 통째로 사라진다.
         *
         * <p>함정: 비었거나 모르는 이름(새 빌드가 쓰고 롤백된 값, 앞으로 은퇴할 이름)은 던지지 않고 null 이다 —
         * 여기서 던지면 Jackson 이 목록 전체를 실패시켜 같은 이유로 주석이 통째로 사라진다. 소비자는 이미
         * kind 가 없는 원소를 다룬다({@code NON_NULL} 이라 빠질 수 있다).
         */
        @JsonCreator
        public static Kind from(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String v = raw.trim().toUpperCase(Locale.ROOT);
            return switch (v) {
                case "INJECT", "RLS" -> ACCESS_RULE;
                case "EXPAND" -> SL;
                default -> {
                    try {
                        yield valueOf(v);
                    } catch (IllegalArgumentException e) {
                        yield null;
                    }
                }
            };
        }
    }

    public static ExecutionRewrite date(String from, String to) {
        return new ExecutionRewrite(Kind.DATE, from, to, null);
    }

    /** 권한 셰이핑이 실제로 주입한 것 — 등록된 규칙이 아니라 이번 실행에 들어간 것. */
    public static ExecutionRewrite accessRule(String expression, String table) {
        return new ExecutionRewrite(Kind.ACCESS_RULE, null, expression, table);
    }

    /** SL 이름 해석 — 실제로 치환한 자리(semantic table→테이블 / semantic column→컬럼). */
    public static ExecutionRewrite sl(String from, String to, String target) {
        return new ExecutionRewrite(Kind.SL, from, to, target);
    }
}
