package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 옛 배타 영역 table — 정본은 {@code quvi_lease}({@link Lease})로 옮겼고, 롤링 배포 동안 옛 인스턴스가 이 행만 보므로 새 인스턴스도
 * 이 행을 함께 잡는다. 아래 이름은 두 table 에서 같은 키다. 옛 인스턴스가 남지 않는 다음 버전에 table 과 함께 걷는다.
 *
 * <p>멀티인스턴스 single-flight sentinel (Query Guard {@code QueryGuardSchedulerLock} 선례). 한 행 = 한 <b>배타 domain</b>이고
 * {@code lock_name} 으로 고른다 — 이름으로 고르는 표가 이것 하나라 새 배타 domain 은 표 없이 행 하나로 된다.
 *
 * <p>domain 은 두 갈래다. <b>lease domain</b>(배경 작업)은 {@code SELECT ... FOR UPDATE}(JPA PESSIMISTIC_WRITE)로 획득을
 * 직렬화하고 lease(owner_instance·leased_until)로 크래시 안전을 준다 — 점유 인스턴스가 죽어도 lease 만료 후 다른 인스턴스가
 * 인계한다. <b>울타리 domain</b>은 lease 없이 읽고-바꾸고-쓰는 짧은 트랜잭션 동안만 그 행을 lock 한다(commit 과 함께 놓인다).
 * lease 갱신을 위해 mutable(@Setter).
 */
@Entity
@Table(name = "quvi_note_scheduler_lock")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SchedulerLock {

    // ── lease domain — 한 번에 한 instance 만 돈다.
    /** Document Index 정합 한 바퀴. */
    public static final String LOCK_DOCUMENT_INDEX = "document_index";
    /** Prospector 한 바퀴. */
    public static final String LOCK_PROSPECTOR = "prospector";
    /** MCP Event 확인 tick — 구독을 확인·발송한다. */
    public static final String LOCK_MCP_EVENT = "mcp-event";
    /** 비정상 조회 점검 tick — 점검하고 탐지를 기록한다. */
    public static final String LOCK_ANOMALY_WATCH = "anomaly-watch";
    /** Semantic Layer Drift Watch 한 바퀴 — 고객 DB 를 다시 읽는다. */
    public static final String LOCK_SL_DRIFT_WATCH = "sl-drift-watch";
    /** Starter Question 발화 뽑기의 수확 — chat turn 을 읽고 확인 실행을 돌린다. */
    public static final String LOCK_STARTER_HARVEST = "starter-harvest";
    /** Bot/Eval turn 정리 한 주기 — 만료 turn 과 그 결과 저장소를 지운다. */
    public static final String LOCK_WORKFLOW_DATA_CLEANUP = "workflow-data-cleanup";
    /** Audit Log 보관 기간이 지난 줄을 지우는 한 주기. */
    public static final String LOCK_AUDIT_LOG_RETENTION = "audit-log-retention";
    /** 대화 보관 기간이 지난 session·turn 을 지우는 한 주기. */
    public static final String LOCK_CONVERSATION_RETENTION = "conversation-retention";

    /** 바깥 승인 신청의 뒷일 — 보내지 못한 것을 다시 보내고 상태 주소로 결정을 묻는다. */
    public static final String LOCK_APPROVAL_POLL = "approval-poll";

    // ── 울타리 domain — 읽고-바꾸고-쓰기를 instance 사이에서 한 줄로 세운다.
    /** Conversation Trigger 저장본. */
    public static final String LOCK_CONVERSATION_TRIGGER = "conversation-trigger";
    /** Notification 의 설정·장부. */
    public static final String LOCK_NOTIFICATION = "notification";
    /** Tool Policy 문서. */
    public static final String LOCK_TOOL_POLICY = "tool-policy";
    /** Guardrail 정책 문서(모든 층). */
    public static final String LOCK_GUARDRAIL_POLICY = "guardrail-policy";
    /** Suggestion 목록 — 목록의 읽고-바꾸고-쓰기와 판정(반영 중 표시 포함). */
    public static final String LOCK_SUGGESTION = "suggestion";
    /** 목록 폴더 — 운영자 여럿이 같은 폴더 칸을 읽고-바꾸고-쓴다. */
    public static final String LOCK_LIST_FOLDER = "list-folder";
    /** 속성 이름 매핑 — 한 칸을 통째로 읽고-바꾸고-쓴다. */
    public static final String LOCK_ATTRIBUTE_MAPPING = "attribute-mapping";
    /** 배포 공지 — 공지·그룹 두 칸을 통째로 읽고-바꾸고-쓴다. */
    public static final String LOCK_ANNOUNCEMENT = "announcement";
    /** Pipeline 실행의 자리 나누기 — 배포 전체의 동시 실행 상한을 instance 사이에서 한 줄로 센다. */
    public static final String LOCK_PIPELINE = "pipeline";
    /** Pipeline 저장 — 다른 Pipeline 과의 대상 겹침·앞 Pipeline 사슬 검사를 저장 둘이 함께 통과하지 못하게 한 줄로 세운다. */
    public static final String LOCK_PIPELINE_SAVE = "pipeline-save";

    @Id
    @Column(name = "lock_id")
    private Long lockId;

    /** 배타 domain 이름 — 조회 키(unique). */
    @Column(name = "lock_name", nullable = false, length = 32)
    private String lockName;

    @Column(name = "owner_instance", length = 255)
    private String ownerInstance;

    @Column(name = "leased_until")
    private LocalDateTime leasedUntil;
}
