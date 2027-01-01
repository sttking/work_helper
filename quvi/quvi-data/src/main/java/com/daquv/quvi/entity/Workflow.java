package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Duration;
import java.time.LocalDateTime;

@Entity
@Table(name = "quvi_workflow")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Workflow {

    @Id
    @Column(name = "workflow_id", nullable = false)
    private String workflowId;

    /**
     * 소속 conversation session. chat 진입 workflow 는 NotNull, direct caller workflow 는 null.
     */
    @Column(name = "session_id")
    private String sessionId;

    /** 어휘·같은 이름의 in-memory 채널과의 구분은 {@link WorkflowType}. */
    @Column(name = "workflow_type")
    private String workflowType;

    /**
     * 이 turn 을 띄운 부모 turn — 호출자가 알린 값이라 quvi-data 에 그 turn 이 없을 수 있다. 비면 최상위 turn 이다. 행이 설 때만
     * 적고 그 뒤에는 고치지 않는다({@code updatable = false}). 옛 기록을 옮기는 기동 이관만 비어 있는 행에 적는다.
     */
    @Column(name = "parent_workflow_id", length = 255, updatable = false)
    private String parentWorkflowId;

    @Column(name = "user_id")
    private String userId;

    /**
     * 이 turn 이 답한 Universe — 행위자의 배정은 옮겨질 수 있어 발화의 Universe 는 여기 적힌 값으로 판정한다.
     * v2.16.0 이전 행은 비어 있다(읽는 쪽이 session·지금 배정으로 푼다, {@code TraceQueryRepository}).
     */
    @Column(name = "universe_id")
    private Long universeId;

    @Column(name = "workflow_start")
    private LocalDateTime workflowStart;

    @Column(name = "workflow_end")
    private LocalDateTime workflowEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "workflow_status")
    private WorkflowStatus workflowStatus;

    /** 이 turn 을 돌리는 인스턴스({@code InstanceIdProvider}). NULL = 이 컬럼 도입 전 행. 대기 turn 을 재개로 가져가면 옮겨 간다. */
    @Column(name = "owner_instance", length = 255)
    private String ownerInstance;

    /** {@code ownerInstance} 와 한 쌍인 그 process 의 boot id — 둘이 함께 옮겨 간다. NULL = 이 컬럼 도입 전 행이거나 주인 없음. */
    @Column(name = "owner_boot_id", length = 36)
    private String ownerBootId;

    // 이 turn 이 돈 Effort Preset. null = 단계 없이 돌았다. 쓰기는 이 칸만 바꾸는 WorkflowRepository#updateEffortPreset 이다 —
    // 행 전체를 쓰면 그 사이 바뀐 상태 칸을 덮는다.
    @Column(name = "effort_preset", length = 16)
    private String effortPreset;

    // 이 turn 이 물을 때 선 조회 목적의 고른 기록(quvi_inquiry_purpose_choice). null = 조회 목적을 받지 않는 Universe 였거나 사람이 묻지 않은
    // turn. 쓰기는 이 칸만 바꾸는 WorkflowRepository#updateInquiryPurpose 다.
    @Column(name = "inquiry_purpose_choice_id")
    private Long inquiryPurposeChoiceId;

    // 조회 목적을 나중에 선언하는 Universe 에서 목적 없이 받은 질문이라는 표시 — 그때만 TRUE 이고 아니면 NULL 이다. 선언하면 걷힌다.
    // 쓰기는 이 칸만 바꾸는 WorkflowRepository#markInquiryPurposeUndeclared·declareInquiryPurpose 다.
    @Column(name = "inquiry_purpose_undeclared")
    @Getter(AccessLevel.NONE)
    private Boolean inquiryPurposeUndeclared;

    // 이 turn 을 연 요청의 접속 IP·채널. 행이 설 때만 적고 그 뒤에는 고치지 않는다. null = 요청 없이 열린 turn 이거나 이 칸 도입 전 행.
    @Column(name = "client_ip", length = 45, updatable = false)
    private String clientIp;

    @Column(name = "channel", length = 16, updatable = false)
    private String channel;

    // 중단된 workflow 를 이어 간 횟수와 마지막으로 이어 간 시각 — 둘 다 null = 이어 간 적 없음. 쓰기는 이 두 칸만 바꾸는
    // WorkflowRepository#recordResume 이다 — 행 전체를 쓰면 그 사이 바뀐 상태·owner 칸을 덮는다.
    @Column(name = "resume_count")
    private Integer resumeCount;

    @Column(name = "resumed_at")
    private LocalDateTime resumedAt;

    // 사용자가 멈춘(중지 요청·접속 끊김) turn 이라는 표시 — 멈췄을 때만 TRUE 이고 아니면 NULL 이다. canceled 는 되물음을 두고 새
    // 질문으로 넘어가 거둬진 turn·새 발화로 교체된 turn 도 내므로, history 는 이 표시가 있는 canceled turn 만 중단으로 싣는다. 쓰기는 이 칸만 바꾸는
    // WorkflowRepository#markUserStopped 다 — 행 전체를 쓰면 그 사이 바뀐 칸을 덮는다.
    @Column(name = "user_stopped")
    @Getter(AccessLevel.NONE)
    private Boolean userStopped;

    // 질문 수정으로 철회된 시각 — null = 철회되지 않음. 질문만 남긴 표시는 그 철회가 turn 안쪽의 말에서 시작됐을 때만 TRUE 이고
    // 아니면 NULL 이다. 쓰기는 이 두 칸만 바꾸는 WorkflowRepository 의 조건부 UPDATE 다 — 비어 있을 때만 적어 처음 철회한 시각이
    // 남고, 행 전체를 쓰면 그 사이 바뀐 칸을 덮는다.
    @Column(name = "retracted_at")
    private LocalDateTime retractedAt;

    @Column(name = "retracted_keeps_question")
    @Getter(AccessLevel.NONE)
    private Boolean retractedKeepsQuestion;

    // 답으로 고치는 run(SURVEY_ANSWER)만 적는다 — 답한 Issue 와 답한 사람이 고른 Branch(고르지 않았으면 null)는 제출 때, Branch 에
    // 쓴 표시는 편집 도구가 처음 쓴 순간 TRUE(아니면 NULL). 이어 도는 run 은 이 셋으로 답을 다시 세운다. 쓰기는 이 칸만 바꾸는
    // WorkflowRepository#recordAnswer·#markAnswerWroteToBranch 다 — 행 전체를 쓰면 그 사이 바뀐 상태·owner 칸을 덮는다.
    @Column(name = "answer_issue_id")
    private Long answerIssueId;

    @Column(name = "answer_branch_version_id")
    private Long answerBranchVersionId;

    @Column(name = "answer_wrote_to_branch")
    @Getter(AccessLevel.NONE)
    private Boolean answerWroteToBranch;

    // 이 turn 이 받은 분석 의도 판정(AnalysisIntentDecision 의 선택지 뜻) — null = 판정하지 않았거나 정하지 못했다. turn 이 답한 뒤
    // 따로 도는 판정이 적으므로 쓰기는 이 칸만 바꾸는 WorkflowRepository#updateAnalysisIntent 다 — 행 전체를 쓰면 그 사이 바뀐 칸을 덮는다.
    @Column(name = "analysis_intent", length = 32)
    private String analysisIntent;

    // 이 turn 의 문장이 받은 STARTER_HARVEST 평가(JSON) — null = 평가하지 않았거나 정하지 못했다. turn 이 답한 뒤 따로 도는 평가가
    // 적으므로 쓰기는 이 칸만 바꾸는 WorkflowRepository#updateStarterRating 이다 — 행 전체를 쓰면 그 사이 바뀐 칸을 덮는다.
    // 폭은 byte 로 잰다 — 바이트 길이 의미의 DBMS 에서 한글은 한 글자에 3바이트다.
    public static final int STARTER_RATING_MAX_BYTES = 4000;

    @Column(name = "starter_rating", length = STARTER_RATING_MAX_BYTES)
    private String starterRating;

    // 데이터 표면의 AskData 로 시작한 turn 이라는 표시 — 그랬을 때만 TRUE 이고 아니면 NULL 이다. GetAnswer 와 답 표의 SQL 을 받는
    // 길은 이 표시가 선 turn 만 받는다. 쓰기는 이 칸만 바꾸는 WorkflowRepository#markStartedByAskData 다 — 행 전체를 쓰면 그 사이
    // 바뀐 칸을 덮는다.
    @Column(name = "started_by_ask_data")
    @Getter(AccessLevel.NONE)
    private Boolean startedByAskData;

    // ── 아래 칸들은 엔티티로 쓰지 않는다(insertable·updatable = false) — 쓰기는 그 칸만 바꾸는 WorkflowRepository 의 UPDATE 다.
    // 함정: 엔티티가 이 칸을 쓰면 먼저 읽어 둔 사본이 상태 전이(complete·cancel·markError)를 저장하는 순간 그 사이 쓴 기록을 옛 값으로
    // 덮는다. 행이 서기 전에 부른 UPDATE 는 0행이라 아무것도 남지 않는다.

    // 이 turn 이 만든 보고서와 다룬 보고서 — 운영자 발화 상세가 그 턴에서 그 보고서로 건너가는 길이다. 만든 턴은 둘 다 적는다. null =
    // 보고서와 무관한 turn.
    @Column(name = "made_report_id", insertable = false, updatable = false)
    private Long madeReportId;

    @Column(name = "subject_report_id", insertable = false, updatable = false)
    private Long subjectReportId;

    // 이 turn 에 LLM 이 Column Label 을 정한 SQL 항목 번호(응답 sqls[].index). null = 라벨을 정하지 않은 turn.
    @Column(name = "decided_labels_index", insertable = false, updatable = false)
    private Integer decidedLabelsIndex;

    // error 로 끝난 turn 의 사유(WorkflowFailure) — 분류가 null 이면 사유가 없다. 폭은 byte 다 — 한글은 한 글자에 3바이트다.
    public static final int FAILURE_CATEGORY_MAX_BYTES = 64;
    public static final int FAILURE_MESSAGE_MAX_BYTES = 1500;
    public static final int FAILURE_ERROR_ID_MAX_BYTES = 255;

    @Column(name = "failure_category", length = FAILURE_CATEGORY_MAX_BYTES, insertable = false, updatable = false)
    private String failureCategory;

    @Column(name = "failure_message", length = FAILURE_MESSAGE_MAX_BYTES, insertable = false, updatable = false)
    private String failureMessage;

    @Column(name = "failure_error_id", length = FAILURE_ERROR_ID_MAX_BYTES, insertable = false, updatable = false)
    private String failureErrorId;

    // AskData 로 시작한 turn 이 멈추거나 끝난 순간의 기록(AskDataStore.Record) — 상태가 null 이면 기록이 없다.
    public static final int ASK_DATA_STATE_MAX_BYTES = 32;
    public static final int ASK_DATA_MESSAGE_MAX_BYTES = 1500;
    public static final int ASK_DATA_ERROR_CODE_MAX_BYTES = 32;

    @Column(name = "ask_data_state", length = ASK_DATA_STATE_MAX_BYTES, insertable = false, updatable = false)
    private String askDataState;

    @Column(name = "ask_data_recorded_at", insertable = false, updatable = false)
    private LocalDateTime askDataRecordedAt;

    @Column(name = "ask_data_message", length = ASK_DATA_MESSAGE_MAX_BYTES, insertable = false, updatable = false)
    private String askDataMessage;

    @Column(name = "ask_data_user_response", insertable = false, updatable = false)
    private Boolean askDataUserResponse;

    @Column(name = "ask_data_error_code", length = ASK_DATA_ERROR_CODE_MAX_BYTES, insertable = false, updatable = false)
    private String askDataErrorCode;

    // turn 끝에 굳힌 재검토 표식(WorkflowSignalRecorder, 쉼표로 이음) — 표식이 없으면 null 이지 빈 문자열이 아니다: 목록의 "표식 있는
    // 것만" 이 IS NOT NULL 로 건다.
    public static final int SIGNALS_MAX_BYTES = 1000;

    @Column(name = "signals", length = SIGNALS_MAX_BYTES, insertable = false, updatable = false)
    private String signals;

    // input_question 은 더 이상 컬럼이 아니다 — 길이 무제한 사용자 발화는 quvi_text_store 에
    // (entity_type=WORKFLOW, field_name="inputQuestion") 로 분할 저장한다. 쓰기는
    // WorkflowService.initializeWorkflow, 읽기는 TextStoreService.read 경로.

    public boolean isInquiryPurposeUndeclared() {
        return Boolean.TRUE.equals(inquiryPurposeUndeclared);
    }

    public boolean isUserStopped() {
        return Boolean.TRUE.equals(userStopped);
    }

    public boolean isAnswerWroteToBranch() {
        return Boolean.TRUE.equals(answerWroteToBranch);
    }

    public boolean isStartedByAskData() {
        return Boolean.TRUE.equals(startedByAskData);
    }

    /**
     * 이 turn 이 걸린 시간 — 화면이 turn 의 걸린 시간으로 보이는 모든 값의 출처다. 아직 끝나지 않았으면 null.
     * 되물음으로 대기한 turn 은 재개로 끝이 지워졌다가 다시 찍힌다.
     */
    public Long elapsedMs() {
        if (workflowStart == null || workflowEnd == null) {
            return null;
        }
        long ms = Duration.between(workflowStart, workflowEnd).toMillis();
        return ms >= 0 ? ms : null;
    }

    public void resume() {
        this.workflowStatus = WorkflowStatus.active;
        this.workflowEnd = null;
    }

    public void complete() {
        this.workflowStatus = WorkflowStatus.completed;
        this.workflowEnd = LocalDateTime.now();
    }

    public void markError() {
        this.workflowStatus = WorkflowStatus.error;
        this.workflowEnd = LocalDateTime.now();
    }

    /**
     * Workflow 취소 (사용자 협조적 stop) — 에러가 아닌 정규 종단
     */
    public void cancel() {
        this.workflowStatus = WorkflowStatus.canceled;
        // 먼저 찍힌 끝을 지킨다 — 중단 응답을 먼저 낸 turn·교체된 turn 은 실행이 끝날 때 다시 취소되는데, 그때 끝을 옮기면
        // 응답이 실은 걸린 시간과 Trace 가 어긋난다.
        if (this.workflowEnd == null) {
            this.workflowEnd = LocalDateTime.now();
        }
    }
}
