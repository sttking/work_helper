package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.NullableBooleanIntegerConverter;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import org.hibernate.annotations.DynamicUpdate;

/**
 * Universe 하나가 공유하는 설정 묶음. 같은 Universe 를 보는 사람들은 같은 값을 쓴다.
 *
 * <p>계약: {@code universeId} 가 {@link #DEPLOYMENT_ROW_ID} 인 행은 Universe 가 아니라 <b>배포</b>다 —
 * 아래 배포 인프라 세 항목만 의미가 있고 나머지 컬럼은 그 행에서 읽지 않는다. 반대로 실재 Universe
 * 행에서는 그 세 항목을 읽지 않는다.
 *
 * <p>함정: 항목이 null 이면 "비었다"가 아니라 "아래 층으로 넘긴다"이다. 지정하지 않은 항목까지
 * 통째로 덮어쓰면 그 항목이 이 층에 고정된다.
 */
@Entity
@Table(name = "quvi_universe_config")
@DynamicUpdate
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UniverseConfig {

    /** 배포 자신을 가리키는 관례 좌표 — 실재하는 Universe 가 아니다. */
    public static final long DEPLOYMENT_ROW_ID = 0L;

    @Id
    @Column(name = "universe_id")
    private Long universeId;

    // ── Universe 가 공유하는 값 ──

    @Column(name = "llm_url")
    private String llmUrl;

    @Column(name = "llm_model_name")
    private String llmModelName;

    @Column(name = "llm_model_type")
    private String llmModelType;

    @Column(name = "llm_temperature")
    private Double llmTemperature;

    @Column(name = "llm_max_tokens")
    private Integer llmMaxTokens;

    @Column(name = "llm_thinking_budget")
    private Integer llmThinkingBudget;

    @Column(name = "llm_verbosity")
    private String llmVerbosity;

    @Column(name = "llm_effort")
    private String llmEffort;

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "llm_parallel_tool_calls")
    private Boolean llmParallelToolCalls;

    // llm_retry_count 컬럼은 남아 있으나 매핑하지 않는다 — 옛 429 재시도 횟수(기본 0)는 배포의 LLM 호출 정책이 갈음했고,
    // 남은 0 을 이어 읽으면 재시도가 꺼진 채 남는다.

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "agent_context_enabled")
    private Boolean agentContextEnabled;

    // respondent_fstring_enabled 는 읽는 node 가 없다 — 읽는 것은 NodeSwitchSettingMigration 뿐이고, 비운다.
    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "respondent_fstring_enabled")
    private Boolean respondentFstringEnabled;

    @Column(name = "bot_max_overflow_recovery")
    private Integer quviBotMaxOverflowRecovery;

    @Column(name = "dictation_model_name")
    private String dictationModelName;

    @Column(name = "expression_top_k")
    private Integer expressionTopK;

    @Column(name = "table_top_k")
    private Integer tableTopK;

    @Column(name = "eval_global_tolerance")
    private Double evalGlobalTolerance;

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "eval_global_ignore_row_order")
    private Boolean evalGlobalIgnoreRowOrder;

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "eval_global_ignore_column_order")
    private Boolean evalGlobalIgnoreColumnOrder;

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "eval_global_allow_extra_column")
    private Boolean evalGlobalAllowExtraColumn;

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "eval_global_allow_wider_range")
    private Boolean evalGlobalAllowWiderRange;

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "eval_global_code_label_equivalent")
    private Boolean evalGlobalCodeLabelEquivalent;

    @Column(name = "eval_global_max_nl2sql_time_ms")
    private Long evalGlobalMaxNl2sqlTimeMs;

    @Column(name = "eval_global_max_sql_exec_time_ms")
    private Long evalGlobalMaxSqlExecTimeMs;

    @Column(name = "eval_global_max_total_tool_calls")
    private Integer evalGlobalMaxTotalToolCalls;

    @Column(name = "eval_retention_days")
    private Integer evalRetentionDays;

    @Column(name = "eval_retention_max_runs")
    private Integer evalRetentionMaxRuns;

    /**
     * 이 Universe 의 사람이 개인 조정으로 고를 수 있는 모델 목록(JSON 배열). 비어 있으면 아무도 모델을
     * 바꿀 수 없다 — 검증되지 않은 endpoint 로 새는 것을 막는 기본값이라 "제한 없음"이 아니다.
     */
    @Column(name = "allowed_llm_models", length = 4000)
    private String allowedLlmModels;

    /**
     * 고객 화면의 어느 자리를 누구부터 줄지 — {@code {"sqlEditor":"NONE", ...}} 꼴의 JSON
     * 한 칸이다. 키는 {@link ChatSurface#key()}, 값은 {@link ChatSurfaceFloor} 의 이름.
     *
     * <p><b>운영자가 명시한 자리만 담는다.</b> 비어 있는 자리는 제품 기본값을 따르므로, 기본값을
     * 나중에 고치면 손대지 않은 배포가 따라온다 — 전부 적어 두면 첫 저장 한 번에 지금 값이 굳는다.
     *
     * <p>자리마다 컬럼을 내지 않는 이유: 자리는 늘고 준다. 컬럼이면 늘 때마다 changeset 이 하나씩
     * 나고 뺄 때는 그것을 되돌리는 changeset 이 또 하나 난다.
     */
    @Column(name = "chat_surface_floors", length = 4000)
    private String chatSurfaceFloors;

    // 아래 묶음들은 각자 읽고 쓰는 서비스가 따로 있다 — 설정 화면의 해소값(writeRange)이 쓰지 않는다.

    /** 며칠 안 쓴 branch 를 자동으로 닫을지. null 이면 닫지 않는다(기본값이 없다). */
    @Column(name = "branch_auto_close_days")
    private Integer branchAutoCloseDays;

    /** 방치 branch 를 마지막으로 훑은 시각. 규칙을 쓴 뒤 아직 안 훑었으면 null. 규칙을 내리면 함께 비운다. */
    @Column(name = "branch_last_swept_at")
    private LocalDateTime branchLastSweptAt;

    /** Starter Question 아래 통과한 gold 를 몇 칸 뽑아 세울지. null 이면 뽑지 않는다(기본값이 없다). */
    @Column(name = "starter_question_draw_count")
    private Integer starterQuestionDrawCount;

    /** SearchWeb 이 부를 검색 백엔드. null 이면 검색이 꺼진다. */
    @Column(name = "web_search_backend", length = 50)
    private String webSearchBackend;

    /** null 이면 언어모델 이름을 쓴다. */
    @Column(name = "web_search_model", length = 255)
    private String webSearchModel;

    /** 백엔드가 mcp 일 때 부를 MCP 도구의 namespaced 이름. */
    @Column(name = "web_search_mcp_tool", length = 255)
    private String webSearchMcpTool;

    /** "누가 여기 서는가" 조건 원문. null 이면 조건이 없다. */
    @Column(name = "assignment_condition", length = 4000)
    private String assignmentCondition;

    /**
     * 이 Universe 의 알림 메일 서식 — {@code {"table":"…","header":"…","cell":"…","text":"…","title":"…"}} 꼴의 JSON 한 칸.
     * 적은 자리만 담고, 비면 기본 서식이다. 자리는 늘 수 있어 자리마다 컬럼을 내지 않는다.
     */
    @Column(name = "notification_mail_style", length = 4000)
    private String notificationMailStyle;

    /** Masking Exception 표 — JSON 한 칸(MaskingExceptionService). null 이면 예외가 없어 역할마다 기본 판정이다. */
    @Column(name = "masking_exception", length = 500)
    private String maskingException;

    // 채팅 화면 문구 — 자리마다, 화면 언어마다 한 칸. null 이면 그 자리에 제품 문구가 선다. UniverseConfigService 가 읽고 쓴다.

    @Column(name = "chat_empty_heading_ko", length = 500)
    private String chatEmptyHeadingKo;

    @Column(name = "chat_empty_heading_en", length = 500)
    private String chatEmptyHeadingEn;

    @Column(name = "chat_input_placeholder_ko", length = 500)
    private String chatInputPlaceholderKo;

    @Column(name = "chat_input_placeholder_en", length = 500)
    private String chatInputPlaceholderEn;

    @Column(name = "chat_footnote_ko", length = 500)
    private String chatFootnoteKo;

    @Column(name = "chat_footnote_en", length = 500)
    private String chatFootnoteEn;

    /** Suggestion 큐를 마지막으로 쓴 때 찍은 도장 — 같으면 instance 가 풀어 둔 큐를 다시 쓴다. null 이면 담아 두지 않는다. */
    @Column(name = "suggestion_queue_stamp", length = 36)
    private String suggestionQueueStamp;

    // 조회 목적 — InquiryPurposeService 가 읽고 쓴다. 켬은 null 이면 꺼짐, 접속 중 변경은 null 이면 허용(FALSE 만 막는다)이다.

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "inquiry_purpose_enabled")
    private Boolean inquiryPurposeEnabled;

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "inquiry_purpose_allow_change")
    private Boolean inquiryPurposeAllowChange;

    /** 고를 수 있는 목적 — {@code [{"code":"…","name":"…","reason":"REQUIRED|OPTIONAL|NONE"}]} 꼴의 JSON 한 칸. */
    @Column(name = "inquiry_purpose_options", length = 4000)
    private String inquiryPurposeOptions;

    /** 고른 목적의 코드를 실어 Access Rule 에 넘기는 Request Attribute 이름. null 이면 제품 기본 이름이다. */
    @Column(name = "inquiry_purpose_attribute", length = 100)
    private String inquiryPurposeAttribute;

    /** 조회 목적을 언제 받는가 — {@code AT_LOGIN}·{@code AT_EACH_INQUIRY}·{@code AFTER_THE_FACT}. null 이면 로그인 때 한 번이다. */
    @Column(name = "inquiry_purpose_timing", length = 30)
    private String inquiryPurposeTiming;

    /** 결과 파일 내려받기·내보내기도 조회로 세는가 — null 이면 세지 않는다. */
    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "inquiry_purpose_count_outputs")
    private Boolean inquiryPurposeCountOutputs;

    /** Detection 읽기가 이 Universe 를 어디까지 훑었나. null 이면 처음 보는 Universe 다 — 지금부터 훑는다. */
    @Column(name = "detection_cursor_at")
    private LocalDateTime detectionCursorAt;

    // Prospector 의 Universe 기본값 — ProspectorSettingsService 가 읽고 쓴다. 켬이 null 이면 꺼짐이다. 나머지 항목은 켬을 뺀 JSON 한
    // 칸이다 — 켬은 디스패처가 켜진 Universe 를 고르는 조건이라 따로 둔다.

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "prospector_enabled")
    private Boolean prospectorEnabled;

    @Column(name = "prospector_settings", length = 4000)
    private String prospectorSettings;

    // Drift Watch 설정 — DriftWatchStore 가 읽고 쓴다. 켬이 null 이면 꺼짐, 뺀 DB Source(Universe Source id 의 JSON 배열)가 null 이면
    // 빼 둔 것이 없다.

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "drift_watch_enabled")
    private Boolean driftWatchEnabled;

    @Column(name = "drift_watch_disabled_sources", length = 4000)
    private String driftWatchDisabledSources;

    @Column(name = "drift_watch_turned_on_at")
    private LocalDateTime driftWatchTurnedOnAt;

    /** Prospector 가 이 Universe 에서 훑기를 시작할 자리. null 이면 켠 시각부터다. 다시 켜면 비운다. */
    @Column(name = "prospector_cursor_at")
    private LocalDateTime prospectorCursorAt;

    /** 발화 뽑기 수확이 다음에 읽기 시작할 지점. null 이면 처음부터(창 전체)다. */
    @Column(name = "utterance_harvest_watermark_at")
    private LocalDateTime utteranceHarvestWatermarkAt;

    /** 발화 뽑기 수확을 마지막으로 시작한 시각. null 이면 시작한 적이 없다. */
    @Column(name = "utterance_harvest_attempt_at")
    private LocalDateTime utteranceHarvestAttemptAt;

    // 발화 뽑기의 단순·복합 칸 수와 그 칸을 켜 저장한 사람 — UtteranceDrawStore 가 읽고 쓴다. 칸 수가 null 이면 꺼져 있다.

    @Column(name = "utterance_draw_simple")
    private Integer utteranceDrawSimple;

    @Column(name = "utterance_draw_compound")
    private Integer utteranceDrawCompound;

    @Column(name = "utterance_draw_operator_user_id", length = 100)
    private String utteranceDrawOperatorUserId;

    /** 발화 뽑기의 수확 시간 — JSON 한 칸(UtteranceDrawStore.Schedule). null 이면 스케줄로 수확하지 않는다. */
    @Column(name = "utterance_harvest_schedule", length = 1200)
    private String utteranceHarvestSchedule;

    // Conversation Trigger 의 무인 발화 한도 — ConversationTriggerStore 가 읽고 쓴다. null 이면 걸지 않는다.

    @Column(name = "trigger_min_cron_interval_minutes")
    private Integer triggerMinCronIntervalMinutes;

    @Column(name = "trigger_api_min_interval_seconds")
    private Integer triggerApiMinIntervalSeconds;

    @Column(name = "trigger_api_max_per_hour")
    private Integer triggerApiMaxPerHour;

    // ── 배포 전체의 사실 (DEPLOYMENT_ROW_ID 행에서만 읽는다) ──

    @Column(name = "llm_json_key_file_path")
    private String llmJsonKeyFilePath;

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "llm_streaming")
    private Boolean llmStreaming;

    @Column(name = "llm_context_window_tokens")
    private Integer llmContextWindowTokens;

    /** 쓰지 않으면 web UI 로그인이 끝나는 분(5–1440). null 이면 web_quvi 배포의 기본 시간이다. */
    @Column(name = "login_idle_minutes")
    private Integer loginIdleMinutes;

    /** 한 계정이 함께 쥘 수 있는 web UI 로그인 수(1 이상). null 이면 제한이 없다. */
    @Column(name = "login_concurrent_limit")
    private Integer loginConcurrentLimit;

    /** 메일 통로의 SMTP 설정 — 화면에서 저장한 값의 JSON 한 칸(NotificationMailSettings). null 이면 env 로 선다. */
    @Column(name = "notification_mail_relay", length = 4000)
    private String notificationMailRelay;

    /** Anomaly Watch 의 배포 하한 — JSON 한 칸(AnomalyFloorStore). null 이면 기본 하한이다. */
    @Column(name = "anomaly_floor", length = 4000)
    private String anomalyFloor;

    /** 저장된 배포의 LLM 호출 정책(JSON 한 칸). 읽는 쪽이 없다 — 값만 남는다. */
    @Column(name = "llm_call_policy", length = 2000)
    private String llmCallPolicy;

    /** 메일 통로의 허용 도메인 — JSON 배열 한 칸(NotificationMailSettings). null 이면 제한이 없다. */
    @Column(name = "notification_mail_allowed_domains", length = 4000)
    private String notificationMailAllowedDomains;

    /** 속성 이름 매핑 — JSON 한 칸(AttributeMappingService). null 이면 매핑이 없다. */
    @Column(name = "attribute_mapping", length = 4000)
    private String attributeMapping;

    // Conversation Trigger 를 꺼 둔 instance 가 남긴 꺼짐 — ConversationTriggerStore 가 읽고 쓴다. marked 가 null 이면 꺼 둔 적이
    // 없고, until 이 null 이면 끝을 모른다(꺼 둔 instance 가 아직 돌거나 멈춤을 남기지 못했다). until 은 KST 다.

    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "trigger_off_marked")
    private Boolean triggerOffMarked;

    @Column(name = "trigger_off_until")
    private LocalDateTime triggerOffUntil;
}
