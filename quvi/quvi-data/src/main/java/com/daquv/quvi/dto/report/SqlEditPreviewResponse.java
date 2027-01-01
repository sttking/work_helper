package com.daquv.quvi.dto.report;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * chip SQL 수정 검사 결과. 프론트는 {@link #grade} 로 분기한다 —
 * {@link SqlEditGrade#BREAKING} 이 아니면 곧바로 적용하고, BREAKING 이면 사용자에게
 * 깨지는 위치({@link #references})를 보여준 뒤 의사를 묻는다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SqlEditPreviewResponse {

    private SqlEditGrade grade;

    /** 기존 결과에 있었으나 새 결과에서 사라진 컬럼. */
    private List<String> removedColumns;

    /** 새 결과에서 새로 생긴 컬럼. 재바인딩 후보이기도 하다. */
    private List<String> addedColumns;

    /** 양쪽에 다 있는 컬럼. */
    private List<String> keptColumns;

    /** 사라진 컬럼이 view spec 안에서 쓰이는 위치. BREAKING 이 아니면 빈 목록. */
    private List<ColumnUsage> references;

    /** 새 SQL 실행 결과 행 수. */
    private int rowCount;

    /** 새 컬럼 구성에 맞춰 갱신된 컬럼 메타 JSON — 유지된 컬럼의 라벨은 보존된다. */
    private String columnMetadata;

    /** 이번 검사 결과 행이 적재된 편집용 draft id. 프론트가 보관해 재검사·저장에 동봉한다. */
    private String editDraftId;

    /** 이 검사가 연 workflow 행 — VOC 와 디버그 표시용. */
    private String workflowId;

    /**
     * 날짜 선택기가 끊길 가능성에 대한 경고 (없으면 null). SELECT 를 안 건드려도 WHERE 의 날짜
     * 값을 고치면 보고서의 날짜 override 가 죽을 수 있다. 텍스트
     * 대조 기반의 <b>근사</b> 판정이다.
     */
    private String formatFieldWarning;

    /** 템플릿을 기본값으로 채워 검사한 문장 — chip 의 문장이 이것으로 바뀐다. 문장으로 검사했으면 그 문장이다. */
    private String boundSql;

    /** 새 행이 부른 사람에게 가려질 때 서는 고지. 가려지지 않으면 빈 목록. */
    private List<String> notices;

    /** 사라진 컬럼 하나가 view spec 에서 쓰이는 한 지점. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ColumnUsage {
        private String column;
        private String file;
        private int line;
        private String snippet;
    }
}
