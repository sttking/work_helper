package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.NullableBooleanIntegerConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;

import java.time.LocalDateTime;

/**
 * 저장된 보고서 하나.
 *
 * <p>함정: {@code snapshotWrittenAt}·{@code accessNotices}·{@code agentSaved}·{@code agentTriggerId} 는 repository 의 UPDATE 문이 쓴다 — 갱신이 수정 시각을 움직이지 않게 {@code @PreUpdate} 를
 * 비켜 간다. 그래서 같은 트랜잭션에 이미 올라온 행은 그 값이 옛것일 수 있고, {@code @DynamicUpdate} 가 바뀐 컬럼만 쓰게 해 그 옛값으로
 * 덮지 않게 한다. 읽는 쪽은 repository 의 값 조회로 DB 를 읽는다.
 */
@Entity
@Table(name = "quvi_custom_report")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Report {

    @Id
    @Column(name = "report_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_custom_report")
    @SequenceGenerator(name = "seq_quvi_custom_report", sequenceName = "seq_quvi_custom_report", allocationSize = 1)
    private Long reportId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "title", nullable = false, length = 500)
    private String title;

    // user_question 은 더 이상 컬럼이 아니다 — 길이 무제한 사용자 질문은 quvi_text_store
    // (entity_type=CUSTOM_REPORT, field_name="userQuestion") 에 분할 저장한다. 쓰기/읽기는
    // ReportCrudService 등에서 다른 text_store 필드(sqlQuery 등)와 동일 경로.

    @Column(name = "bookmark_id")
    private Long bookmarkId;

    /**
     * 이 보고서가 누구에게 열려 있나. <b>null 은 {@link ReportVisibility#PERSONAL}</b> — 이 축이
     * 생기기 전 행은 전부 개인 것이라 백필 대신 읽는 쪽에서 해석한다. 내릴 때도 null 로 돌아간다:
     * 개인의 표현이 둘이면 조회 조건도 둘이 된다.
     */
    @Column(name = "visibility", length = 20)
    private String visibility;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** 소유자 스냅샷(dataset 행)이 마지막으로 바뀐(저장·갱신) 시각, UTC. null 이면 그 시각을 적기 전의 스냅샷이거나 스냅샷이 없다. */
    @Column(name = "snapshot_written_at")
    private LocalDateTime snapshotWrittenAt;

    /** 소유자 스냅샷을 낸 실행에 권한 셰이핑이 걸렸다는 고지(JSON 문자열 목록). null 이면 고지가 없다. */
    @Column(name = "access_notices", length = 1000)
    private String accessNotices;

    // 에이전트가 저장했다는 표시 — 에이전트가 덮어써도 되는 보고서를 가른다. null 이면 사람이 만든 보고서다.
    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "agent_saved")
    private Boolean agentSaved;

    // 저장한 Conversation Trigger. null 이면 Trigger 가 아닌 turn 이 저장했다(또는 사람이 만든 보고서다).
    @Column(name = "agent_trigger_id", length = 36)
    private String agentTriggerId;

    @Builder
    public Report(String userId, Long universeId, String title,
                        Long bookmarkId) {
        this.userId = userId;
        this.universeId = universeId;
        this.title = title;
        this.bookmarkId = bookmarkId;
        this.createdAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    public void rename(String title) {
        this.title = title;
    }

    public void attachSavedSql(Long bookmarkId) {
        this.bookmarkId = bookmarkId;
    }

    public void detachSavedSql() {
        this.bookmarkId = null;
    }

    public ReportVisibility resolveVisibility() {
        if (ReportVisibility.UNIVERSE.name().equals(visibility)) return ReportVisibility.UNIVERSE;
        if (ReportVisibility.USERS.name().equals(visibility)) return ReportVisibility.USERS;
        return ReportVisibility.PERSONAL;
    }

    /** 소유자 말고 누군가에게 열려 있나 — Universe 전체든 지정한 계정이든. */
    public boolean isShared() {
        return resolveVisibility() != ReportVisibility.PERSONAL;
    }

    /**
     * Universe 전체에 연다. 소유자는 그대로다 — 공유는 보는 폭만 넓히고, 고치고 지우는 것은 소유자의
     * 일로 남는다(남은 복사해 간다). 운영자가 대신 고치는 것은 공유가 아니라 역할이 여는 축이다.
     */
    public void shareToUniverse() {
        this.visibility = ReportVisibility.UNIVERSE.name();
    }

    /** 지정한 계정에게만 연다. 누구에게인지는 이 행이 아니라 {@code ReportShareTargets} 가 든다. */
    public void shareToUsers() {
        this.visibility = ReportVisibility.USERS.name();
    }

    public void makePersonal() {
        this.visibility = null;
    }
}
