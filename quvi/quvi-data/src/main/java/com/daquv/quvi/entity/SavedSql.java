package com.daquv.quvi.entity;

import jakarta.persistence.*;
import com.daquv.quvi.dto.savedsql.ParameterOrigin;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

import org.hibernate.annotations.DynamicUpdate;

/**
 * Saved SQL 한 행 — 사람이 저장한 것, 보고서가 만든 것, Data Endpoint 의 것({@code source=ENDPOINT}, {@code endpointId} 가 선다).
 *
 * <p>함정: {@code coordinateChecked}·{@code madeByReportId} 와 endpoint 컬럼은 repository 의 UPDATE 문이 쓴다 — 수정 시각을
 * 움직이지 않으려고 {@code @PreUpdate} 를 비켜 간다. 그래서 같은 트랜잭션에 이미 올라온 행은 그 값이 옛것일 수 있고,
 * {@code @DynamicUpdate} 가 바뀐 컬럼만 쓰게 해 그 옛값으로 덮지 않게 한다.
 */
@Entity
@Table(name = "quvi_sql_bookmark")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SavedSql {

    // Oracle 은 VARCHAR2(n) 을 바이트로 잰다 — 글자 수로 자르면 한글 이름이 폭을 넘어 저장이 실패한다.
    public static final int MAX_TITLE = 255;
    public static final int MAX_ENDPOINT_WATERMARK = 4000;

    @Id
    @Column(name = "bookmark_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_sql_bookmark")
    @SequenceGenerator(name = "seq_quvi_sql_bookmark", sequenceName = "seq_quvi_sql_bookmark", allocationSize = 1)
    private Long bookmarkId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    /**
     * 이 SQL 을 실행할 소스({@code quvi_universe_source} binding). {@code universeId} 가 소유 축이라면
     * 이쪽은 실행 축이다 — 저장 시점의 대상이 여기 박혀야 재실행이 늘 같은 엔진으로 간다.
     *
     * <p>{@code null} 은 "아직 안 옮김" 이 아니라 값이다: 첨부 표를 참조해 한 소스에 붙지 않는 SQL,
     * 소스를 지목할 수 없어 백필이 비워 둔 행, 좌표를 넘길 수 없는 저장 경로. 읽는 쪽이 그때
     * 사용자 설정에서 유도한다.
     */
    @Column(name = "universe_source_id")
    private Long universeSourceId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // 읽기 전용 — text_store 의 format field 칸이 생기기 전 행만 여기 값이 있다. 새 값은 text_store 에 쓴다:
    // 선언 목록이 4000(Oracle 에서는 byte)을 금방 넘고, 여기 써도 text_store 칸이 있으면 읽을 때 가려진다.
    @Column(name = "format_fields_json", length = 4000)
    private String formatFieldsJson;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** 사용자가 붙인 이름. 보고서가 만든 행은 비어 있다(기계 생성이라 이름이 없다). */
    @Column(name = "title", length = MAX_TITLE)
    private String title;

    @Column(name = "source", length = 20)
    private String source;

    /**
     * 이 저장물이 Universe 전체에 열려 있나. <b>null 은 {@link SavedSqlVisibility#PERSONAL}</b> — 이
     * 축이 생기기 전 행은 전부 개인 것이라 백필 대신 읽는 쪽에서 해석한다. 내릴 때도 null 로
     * 돌아간다: 개인의 표현이 둘이면 조회 조건도 둘이 된다.
     */
    @Column(name = "visibility", length = 20)
    private String visibility;

    /**
     * 이 저장물이 나온 답변 turn.
     *
     * <p>{@code null} 은 결측이 아니라 값이다 — 손으로 연 탭·표 미리보기·과정 탭에서 저장하면
     * 가리킬 turn 이 애초에 없다. session 은 여기 없다({@code quvi_workflow.session_id} 로 나온다).
     */
    @Column(name = "workflow_id", length = 255)
    private String workflowId;

    /**
     * 저장 시점에 그 turn 의 SQL 과 달랐나. 참이면 gold 후보 SQL 은 판정 행(기계가 낸 것)이
     * 아니라 이 저장물에서 온다.
     */
    @Column(name = "sql_edited")
    private Boolean sqlEdited;

    /** 좌표 바로잡기의 대상이 아니라는 표시 — null 이면 아직 본 적 없는 행이다. */
    @Column(name = "coordinate_checked")
    private Boolean coordinateChecked;

    /** 이 보고서 생성물을 만든 보고서. null 이면 소유자 단위 규칙으로 판정한다(이 기록이 생기기 전 행). */
    @Column(name = "made_by_report_id")
    private Long madeByReportId;

    /** {@link ParameterOrigin} 이름. null 이면 출처로 정한다 — 읽는 쪽이 해석한다. */
    @Column(name = "parameter_origin", length = 20)
    private String parameterOrigin;

    /** 밖에서 부르는 Data Endpoint id — endpoint 가 아닌 행은 null. 옛 endpoint 는 {@code query-} 접두사 그대로다. */
    @Column(name = "endpoint_id", length = 64)
    private String endpointId;

    /**
     * 소유자의 tools/list 에 서는 이름 — 처음 붙인 뒤 바뀌지 않는다. 도구가 아니면 null. 같은 사람 안에서 겹치지 않는 것은
     * {@link DataEndpointToolName} 의 선점이 지킨다 — NULL 이 여럿인 이 컬럼에는 UNIQUE 를 걸 수 없다(MSSQL).
     */
    @Column(name = "tool_name", length = 64)
    private String toolName;

    @Column(name = "tool_title", length = 400)
    private String toolTitle;

    @Column(name = "tool_description", length = 4000)
    private String toolDescription;

    /** 읽기 전용이 아닌 문장을 든 endpoint 의 승인 상태(PENDING·ACTIVE) — 읽기면 null. */
    @Column(name = "write_state", length = 20)
    private String writeState;

    /** 지금 승인 상태가 된 때 — PENDING 의 수명은 이것부터 잰다. */
    @Column(name = "write_state_since")
    private LocalDateTime writeStateSince;

    @Column(name = "write_approved_by", length = 255)
    private String writeApprovedBy;

    @Column(name = "write_approved_at")
    private LocalDateTime writeApprovedAt;

    /** endpoint 의 공유 범위({@link DataEndpointVisibility} 이름) — null 은 개인 것. 저장 SQL 목록의 {@code visibility} 와 다른 축이다. */
    @Column(name = "endpoint_visibility", length = 20)
    private String endpointVisibility;

    /** 지금 공유 범위로 연 때 — Universe 공유의 도구가 받는 사람의 tools/list 에 서는 순서다. 개인 것이면 null. */
    @Column(name = "endpoint_shared_at")
    private LocalDateTime endpointSharedAt;

    /** 예약 갱신이 남긴 결과 때 잰 감시 대상의 watermark — 비교 전용 불투명 문자열. 사람의 새로고침이 남기면 null 이다. */
    @Column(name = "endpoint_watermark", length = MAX_ENDPOINT_WATERMARK)
    private String endpointWatermark;

    /** @param createdAt null 이면 지금 — 옛 칸을 옮기는 기동 보정만 원래 시각을 준다 */
    @Builder
    public SavedSql(String userId, Long universeId, Long universeSourceId, String title,
                       SavedSqlSource source, String workflowId, Boolean sqlEdited, Boolean coordinateChecked,
                       ParameterOrigin parameterOrigin, String endpointId, LocalDateTime createdAt) {
        this.userId = userId;
        this.universeId = universeId;
        this.universeSourceId = universeSourceId;
        this.title = title;
        this.source = source != null ? source.name() : null;
        this.workflowId = workflowId;
        this.sqlEdited = sqlEdited;
        this.coordinateChecked = coordinateChecked;
        this.parameterOrigin = parameterOrigin != null ? parameterOrigin.name() : null;
        this.endpointId = endpointId;
        this.createdAt = createdAt != null ? createdAt : LocalDateTime.now();
    }

    /**
     * 이 행을 누가 만들었나. <b>null 은 {@link SavedSqlSource#REPORT}</b> — 이 컬럼이 생기기 전
     * 행은 전부 보고서 생성물이라 백필 대신 읽는 쪽에서 해석한다.
     */
    public SavedSqlSource resolveSource() {
        if (SavedSqlSource.USER.name().equals(source)) return SavedSqlSource.USER;
        if (SavedSqlSource.ENDPOINT.name().equals(source)) return SavedSqlSource.ENDPOINT;
        return SavedSqlSource.REPORT;
    }

    public SavedSqlVisibility resolveVisibility() {
        return SavedSqlVisibility.UNIVERSE.name().equals(visibility)
                ? SavedSqlVisibility.UNIVERSE
                : SavedSqlVisibility.PERSONAL;
    }

    /**
     * Universe 전체에 연다. 실행 좌표는 건드리지 않는다 — 같은 Universe 안이라 보는 사람이 달라져도
     * 문장이 나가는 곳은 그대로여야 한다.
     */
    public void shareToUniverse() {
        this.visibility = SavedSqlVisibility.UNIVERSE.name();
    }

    public void makePersonal() {
        this.visibility = null;
    }

    public void repointTo(Long universeSourceId) {
        this.universeSourceId = universeSourceId;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    /** 한 번 갈린 것은 되돌리지 않는다 — 고친 문장이 우연히 turn 의 것과 같아졌는지는 여기서 알 수 없다. */
    public void markSqlEdited() {
        this.sqlEdited = Boolean.TRUE;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
