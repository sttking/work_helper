package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.BooleanIntegerConverter;
import com.daquv.quviagent.support.InsertedRow;
import com.daquv.quviagent.support.NullableBooleanIntegerConverter;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Conversation Trigger 한 건 — 사건 하나와 skill·첫 말, 그리고 주인 한 사람. 시각은 모두 UTC 벽시계다. 첫 말은 긴 글 표
 * ({@value #TEXT_ENTITY}·{@value #TEXT_MESSAGE})에 있다.
 */
@Entity
@Table(name = "quring_trigger")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
class QuringTrigger extends InsertedRow<Long> {

    static final String TEXT_ENTITY = "trigger";
    static final String TEXT_MESSAGE = "message";

    @Id
    @Column(name = "trigger_id", nullable = false)
    private Long triggerId;

    @Column(name = "owner_id", length = 100, nullable = false)
    private String ownerId;

    // 대화가 설 Universe — 만든 대화의 것. UNIVERSE 범위가 읽는 Universe 이기도 하다.
    @Column(name = "universe_id")
    private Long universeId;

    @Column(name = "trigger_nm", length = 200, nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_kind", length = 16, nullable = false)
    private TriggerSourceKind sourceKind;

    @Enumerated(EnumType.STRING)
    @Column(name = "turn_scope", length = 16)
    private TurnScope turnScope;

    @Column(name = "cron_expr", length = 100)
    private String cron;

    @Column(name = "call_key_hash", length = 64)
    private String callKeyHash;

    @Column(name = "call_key_last4", length = 4)
    private String callKeyLast4;

    // 옮긴 트리거만 — 옛 id. 밖이 쥔 호출 주소가 이 id 로도 이 트리거를 연다.
    @Column(name = "legacy_id", length = 36)
    private String legacyId;

    // null·1 은 호출의 본문을 턴에 넘긴다. 0 이면 본문을 읽지 않는다(옮긴 트리거의 옛 설정). 변환기를 쓰지 않는다 — 변환기는 null 을 0 으로 읽는다.
    @Column(name = "pass_body")
    private Integer passBody;

    // 트리거가 여는 대화가 설 오케스트레이터(native|claude|codex) — null 이면 배포의 기본이다(AGH-C16 2행).
    @Column(name = "orchestrator", length = 16)
    private String orchestrator;

    // 그 오케스트레이터의 모델(자체 루프는 등록 모델의 id)과 effort — orchestrator 가 null 이면 둘 다 null 이다.
    @Column(name = "model", length = 255)
    private String model;

    @Column(name = "effort", length = 16)
    private String effort;

    // 옮긴 트리거(quvi-data 의 Conversation Trigger)는 skill 이 없다 — 첫 말만 든 보통 대화다.
    @Column(name = "skill_nm", length = 200)
    private String skill;

    // 이 트리거가 여는 대화의 머지 차단 — null 은 끔.
    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "merge_blocked")
    private Boolean mergeBlocked;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "enabled", nullable = false)
    private Boolean enabled;

    @Column(name = "enabled_at")
    private LocalDateTime enabledAt;

    // MCP 만 — 뜻은 McpSettings 에 있다.
    @Column(name = "source_server", length = 64)
    private String sourceServer;

    @Column(name = "resource_uri", length = 1000)
    private String resourceUri;

    @Column(name = "call_tool", length = 200)
    private String callTool;

    @Column(name = "call_arguments", length = 2000)
    private String callArguments;

    @Column(name = "poll_minutes")
    private Integer pollMinutes;

    @Column(name = "items_path", length = 200)
    private String itemsPath;

    @Column(name = "cursor_path", length = 200)
    private String cursorPath;

    @Column(name = "cursor_argument", length = 200)
    private String cursorArgument;

    // 모든 종류 — item 에서 사건 열쇠·대상 열쇠를 읽는 JSON Pointer. null 이면 사건 열쇠는 출처의 것이고 발화마다 새 대화다.
    @Column(name = "event_key_path", length = 200)
    private String eventKeyPath;

    @Column(name = "target_key_path", length = 200)
    private String targetKeyPath;

    // item 에서 대화의 제목을 읽는 JSON Pointer. null 이면 제목은 트리거의 이름이다.
    @Column(name = "title_path", length = 200)
    private String titlePath;

    // item 에서 대상이 끝났는지를 읽는 JSON Pointer — 그 값이 true 인 item 은 턴을 열지 않고 대상의 대화를 지운다. null 이면 대화는 남는다.
    @Column(name = "end_path", length = 200)
    private String endPath;

    // 마지막으로 다룬 MCP item 의 커서 값(JSON 글) — null 이면 아직 하나도 없었다.
    @Column(name = "cursor_value", length = 1000)
    private String cursorValue;

    @Column(name = "last_read_at")
    private LocalDateTime lastReadAt;

    @Column(name = "read_error", length = 1000)
    private String readError;

    @Column(name = "read_error_at")
    private LocalDateTime readErrorAt;

    // 잇따른 읽기 실패 — 읽기가 되면 0 이다. failure_count 와 따로 세는 까닭: 읽기는 되는데 턴마다 실패하는 트리거가 읽을 때마다 0 으로
    // 돌아가면 끝내 꺼지지 않는다. null 은 0 이다.
    @Column(name = "read_failure_count")
    private Integer readFailureCount;

    // TURN_ENDED 가 읽은 자리 — 이 뒤에 끝난 턴만 읽는다.
    @Column(name = "cursor_at")
    private LocalDateTime cursorAt;

    // SCHEDULE·ONCE 의 다음 시각, MCP 의 다음 읽기(null 이면 구독의 알림을 기다리거나, 구독이 없으면 곧 읽는다).
    @Column(name = "next_fire_at")
    private LocalDateTime nextFireAt;

    // 잇따른 실패 — 끝난 턴(DONE)이 0 으로 되돌린다.
    @Column(name = "failure_count", nullable = false)
    private Integer failureCount;

    @Column(name = "disabled_reason", length = 1000)
    private String disabledReason;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Override
    public Long getId() {
        return triggerId;
    }

    boolean blocksMerge() {
        return Boolean.TRUE.equals(mergeBlocked);
    }

    boolean on() {
        return Boolean.TRUE.equals(enabled);
    }

    /** 잇따른 실패 — 발화와 읽기를 합해서. */
    int failures() {
        return (failureCount == null ? 0 : failureCount) + (readFailureCount == null ? 0 : readFailureCount);
    }

    /** 이 버전이 아는 종류와 범위인가 — 더 새 버전이 만든 것은 발화하지도 고치지도 않는다. */
    boolean known() {
        return sourceKind != TriggerSourceKind.UNREAD && turnScope != TurnScope.UNREAD;
    }

    /** @return {@link TriggerSourceKind#MCP} 가 아니면 null */
    McpSettings mcp() {
        return sourceKind != TriggerSourceKind.MCP ? null : new McpSettings(sourceServer, resourceUri, callTool,
                callArguments, pollMinutes, itemsPath, cursorPath, cursorArgument);
    }

    void mcp(McpSettings s) {
        sourceServer = s.server();
        resourceUri = s.resource();
        callTool = s.tool();
        callArguments = s.arguments();
        pollMinutes = s.pollMinutes();
        itemsPath = s.itemsPath();
        cursorPath = s.cursorPath();
        cursorArgument = s.cursorArgument();
    }

    boolean readsBody() {
        return passBody == null || passBody != 0;
    }
}
