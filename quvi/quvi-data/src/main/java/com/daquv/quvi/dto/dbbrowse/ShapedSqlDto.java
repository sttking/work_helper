package com.daquv.quvi.dto.dbbrowse;

import java.util.List;

/**
 * 요청자의 권한 셰이핑까지 마친 문장 — DB 도구에 가져가면 편집기와 같은 행이 나오는 문장이다.
 *
 * @param sql           실행문. 권한이 걸리지 않았으면 이름 해소까지만 마친 문장이다
 * @param accessApplied Access Rule 이 이 문장에 들어갔는가
 * @param placeholders  채워지지 않고 남은 {@code {{변수}}} — 비어 있지 않으면 DB 도구에서 그대로 돌릴 수 없다
 * @param rules         이 문장에 들어간 규칙 — 화면이 문장 속 어느 자리인지 짚는 데 쓴다. 걸린 것이 없으면 빈 목록이다
 */
public record ShapedSqlDto(String sql, boolean accessApplied, List<String> placeholders, List<Rule> rules) {

    public ShapedSqlDto {
        placeholders = placeholders == null ? List.of() : List.copyOf(placeholders);
        rules = rules == null ? List.of() : List.copyOf(rules);
    }

    /**
     * @param table       문장에서 그 규칙이 감싼 자리의 이름 — 문장 속 {@code FROM <table>} 과 맞춰 보는 키다
     * @param semanticTable Semantic Table 이름(Semantic Layer 이름)
     * @param type        규칙 종류({@code where} · {@code column} · {@code relation})
     * @param description 운영자가 쓴 사용자용 설명. 비어 있으면 null
     */
    public record Rule(String table, String semanticTable, String type, String description) {
    }
}
