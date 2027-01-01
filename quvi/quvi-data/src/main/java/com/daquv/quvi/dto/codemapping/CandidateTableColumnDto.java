package com.daquv.quvi.dto.codemapping;

/** 조합 컬럼 입력의 후보 — {@code tableName} 은 물리 테이블, {@code semanticTableName} 은 사람이 알아보라고 곁에 붙이는 Semantic Layer 이름. */
public record CandidateTableColumnDto(String tableName, String column, String semanticTableName) {
}
