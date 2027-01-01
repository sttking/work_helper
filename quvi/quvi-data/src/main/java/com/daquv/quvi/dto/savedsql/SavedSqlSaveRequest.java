package com.daquv.quvi.dto.savedsql;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 사용자가 DB 화면에서 직접 저장하는 SQL. 보고서가 만드는 {@link SavedSqlBindingSaveRequest} 와 별개 표면. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SavedSqlSaveRequest {
    private String title;
    private String sql;

    /**
     * 이 문장이 나온 답변 turn. 화면이 아는 값이고, null 은 결측이 아니라 <b>turn 출처 없음</b>
     * 이다 — 손으로 연 탭·표 미리보기·과정 탭에는 가리킬 turn 이 없다.
     */
    private String workflowId;

    /** 그 SQL 이 나온 응답 항목 번호({@code sqls[].index}). 자립 판정·이름 제안에만 쓰고 저장하지 않는다. */
    private Integer sourceIndex;

    /** 그 turn 의 SQL 을 고쳐서 저장하는가. {@code workflowId} 가 없으면 의미가 없다. */
    private Boolean sqlEdited;

    /**
     * 이 SQL 이 돌 소스의 binding — 화면이 그때 보고 있던 소스다. null 이면 서버가 기본 좌표를 유도하는데,
     * 소스를 여럿 든 Universe 에서는 그 유도가 실행 시점에 거부된다({@code SavedSqlBindingService.resolveTarget}).
     */
    private Long universeSourceId;
}
