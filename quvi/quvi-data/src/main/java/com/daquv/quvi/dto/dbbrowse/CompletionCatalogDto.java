package com.daquv.quvi.dto.dbbrowse;

import java.util.List;

/**
 * SQL 편집기 자동완성이 소스 하나에 대해 처음 한 번 받는 재료. 컬럼은 여기 없다 — 테이블이 수천 개인
 * 소스에서 컬럼까지 실으면 응답 하나가 편집기를 연 순간을 붙잡는다. 컬럼은 문장에 등장한 테이블만
 * {@link CompletionColumnsDto} 로 따로 받는다.
 *
 * @param labels      Semantic Column 이 물리 컬럼에 붙인 이름. 컬럼 목록과 달리 권한 셰이핑으로 좁히지 않는다 —
 *                    고객이 {@code /scope/semantic-layer} 로 이미 읽는 내용이고, 화면은 이 목록으로 후보를
 *                    만들지 않고 셰이핑을 지난 컬럼에 <b>붙는</b> 설명으로만 쓴다.
 * @param codeColumns Code Mapping 이 걸린 컬럼 이름. 값 목록은 {@link CompletionCodesDto} 로 필요할 때 받는다.
 */
public record CompletionCatalogDto(
        Long universeSourceId,
        String dbType,
        String schema,
        List<Table> tables,
        List<SemanticTable> semanticTables,
        List<Label> labels,
        List<Join> joins,
        List<String> codeColumns) {

    public record Table(String name, String schema, String type, String comment) {
    }

    /** 편집기 문장에 쓸 수 있는 Semantic Layer 이름 — 실행 전에 {@code table} 로 풀린다. */
    public record SemanticTable(String name, String table, String schema, String description) {
    }

    /** @param schema 그 Semantic Table 의 schema — 비면 소스의 기본값. 같은 이름의 테이블이 schema 마다 Semantic Table 이 되면 이것이 가른다 */
    public record Label(String table, String schema, String column, String name, String label, String description) {
    }

    /** {@code expr} 는 저장된 원문이라 JOIN 절·FROM 절·술어만 세 모양이 섞여 있다. */
    public record Join(String expr, String description) {
    }
}
