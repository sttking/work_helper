package com.daquv.quvi.agent.nl2sql.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ExecuteSql tool arguments.
 *
 * <p>agent가 작성한 raw SQL 한 줄. NL2SQL pipeline의 {@code SQL_AGENT} node 가 LLM에 노출하는
 * 도구 set의 하나. 탐색·재시도·최종 답변 모두 같은 도구로 처리. SQL 실행 실패(syntactic / runtime)
 * 시 에러 메시지가 반환되어 agent의 self-correction loop의 입력이 된다.
 *
 * <p>실행 전 변환은 {@code analyze_sql} 의 wrapping rewrite 하나다 — agent가 사용한 semantic table·semantic column
 * 이름을 원본 테이블·컬럼으로 바꾼다. 조건의 값은 쓴 그대로 나간다.
 *
 * <p><b>한 도구가 세 자리에 선다.</b> 갈림은 {@code load} 와 참조 이름이 만든다:
 * 아무것도 안 실으면 지금까지처럼 한 소스에서 실행하고 행을 돌려주며, {@code load} 를 실으면 그
 * 결과를 이번 질의 동안 보관해 보통 조회 결과에 이름·스키마·행 수를 더해 돌려주고(행을 대신하지
 * 않는다 — 같은 문장이 최종 답일 수도, 중간 재료일 수도 있다), 보관된 이름만 참조하는 문장은 보관본
 * 위에서 실행된다. 대상 소스는 어느 경우에도 인자가 아니다 — 참조 semantic table 이 정한다.
 *
 * <p>{@code resultIndex} 가 있으면 이어 읽기다 — 이 session 에서 그 번호로 실행한 문장을 다시 실행해 {@code offset}
 * 자리부터 읽는다. {@code sql} 과 함께 오지 않는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ExecuteSqlArgs(
        String sql,
        Boolean load,
        Integer offset,
        Integer resultIndex) {

    public boolean wantsLoad() {
        return Boolean.TRUE.equals(load);
    }

    /** 이어 읽기 호출이다 — {@code resultIndex} 없이 {@code offset} 만 온 잘못된 이어 읽기도 여기로 와 거부된다. */
    public boolean continuesReading() {
        return resultIndex != null || (offset != null && offset > 0);
    }
}
