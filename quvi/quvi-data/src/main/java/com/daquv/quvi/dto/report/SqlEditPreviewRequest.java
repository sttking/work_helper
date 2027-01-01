package com.daquv.quvi.dto.report;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * chip SQL 수정 검사 요청 — 저장하지 않고 "이렇게 고치면 보고서가 어떻게 되나"만 판정한다.
 *
 * <p>서버는 새 SQL 을 1회 실행해 결과 컬럼을 확정하고, 그 컬럼 집합을 기존 컬럼 및 view spec 의
 * 참조와 대조해 {@link SqlEditGrade} 를 돌려준다. 실행 결과 행은 편집용 draft namespace 에만
 * 기록되며 <b>보고서의 정식 스냅샷은 건드리지 않는다</b> — 사용자가 저장 버튼을 눌러야 반영된다.
 */
@Data
@NoArgsConstructor
public class SqlEditPreviewRequest {

    /** 대상 보고서. 저장된 보고서에서만 SQL 수정을 지원한다(미저장 보고서는 저장 후). */
    private Long reportId;

    /** 수정 대상 chip 의 위치 idx (= {@code dataset_N} 의 N — 수명 내 안정). */
    private int datasetIndex;

    /** 사용자가 모달에서 편집한 새 SQL. {@link #sqlTemplate} 가 있으면 읽지 않는다. */
    private String sql;

    /**
     * 대화상자가 고친 템플릿과 그 파라미터 선언({@code [{name,type,default,values}]}). 있으면 기본값으로 채운 문장을 검사한다.
     */
    private String sqlTemplate;
    private Object parameters;

    /** 현재 화면이 들고 있는 view spec (미저장 수정분 포함) — 참조 판정 대상. */
    private String templateSource;

    /**
     * 직전 검사에서 발급받은 편집용 draft id. 같은 chip 을 여러 번 고칠 때 재사용해 draft
     * namespace 가 누적되는 것을 막는다. 없으면 서버가 새로 발급한다.
     */
    private String editDraftId;
}
