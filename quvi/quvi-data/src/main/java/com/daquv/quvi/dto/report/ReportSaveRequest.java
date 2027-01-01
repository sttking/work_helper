package com.daquv.quvi.dto.report;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportSaveRequest {
    private String title;
    private String userQuestion;
    private String sqlQuery;
    private String columnMetadata;
    private String templateSource;
    private String datasetsJson;
    private String formatFieldsJson;
    private Long bookmarkId;
    /**
     * pre-save 단계에서 보유 중이던 draftId. dataset 을 draft namespace → report namespace 로
     * 마이그레이션할 때 lookup key. 없으면 SQL 재실행으로 fallback.
     */
    private String draftId;
    /**
     * chip SQL 수정 검사가 적재해 둔 편집용 draft id 들 — {@code {"2":"draft-edit-ab12cd34"}}
     * (key = dataset idx). 저장 시 그 draft 의 행을 보고서 정식 스냅샷의 해당 슬롯으로 옮긴다.
     *
     * <p>이게 없으면 datasetsJson 의 SQL 만 새것으로 바뀌고 화면이 읽는 데이터는 옛것으로 남아,
     * "SQL 을 고치고 저장했는데 숫자가 그대로"가 된다 — 기존 update 경로는 스냅샷을 건드리지 않는다.
     */
    private String editDraftIdsJson;
    /**
     * 이 데이터셋이 나온 답변 turn — single-chip 저장이 datasetsJson 없이 flat 으로 오므로 평면으로 받는다.
     * multi-chip 은 datasetsJson 의 각 항목이 자체 좌표를 갖는다.
     *
     * <p><b>보고서를 저장하는 지금의 workflow 가 아니다</b> — 그 데이터가 나온 turn 이다.
     */
    private String sourceWorkflowId;

    /** 그 turn 의 SQL 을 고쳐서 실어 왔는가. */
    private Boolean sourceSqlEdited;

    /** 데이터가 나온 SQL 항목 번호({@code sqls[].index}). 자립 판정에만 쓴다. */
    private Integer sourceIndex;

    /**
     * 지금 저장되는 이 문서를 만든 턴 — 그 문서를 낸 답의 workflow.
     * <b>저장하는 지금의 호출도, 데이터가 나온 답변 turn({@link #sourceWorkflowId})도 아니다.</b>
     *
     * <p>운영자 화면(trace)이 그 턴의 상세에서 보고서로 건너가는 손잡이다 — 프롬프트와 출력을
     * 읽는 자리와 사용자가 실제로 받은 보고서가 이어진다.
     */
    private String workflowId;
}
