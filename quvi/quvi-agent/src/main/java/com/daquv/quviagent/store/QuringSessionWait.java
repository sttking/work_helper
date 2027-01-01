package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 대화가 바깥에서 기다리는 것 하나. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_session_wait")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
class QuringSessionWait {

    static final String WAITING = "waiting";
    static final String READY = "ready";
    static final String TOLD = "told";
    static final String DROPPED = "dropped";
    static final String ENDING = "ending";
    static final String CANCELLED = "cancelled";

    @Id
    @Column(name = "wait_id", length = 64, nullable = false)
    private String waitId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "universe_id")
    private Long universeId;

    @Column(name = "waits_for", length = 200, nullable = false)
    private String waitsFor;

    @Column(name = "source_server", length = 64, nullable = false)
    private String sourceServer;

    @Column(name = "call_tool", length = 200, nullable = false)
    private String callTool;

    @Column(name = "call_arguments", length = 2000, nullable = false)
    private String callArguments;

    @Column(name = "value_path", length = 200, nullable = false)
    private String valuePath;

    // 문자열의 JSON 배열.
    @Column(name = "wanted_values", length = 1000, nullable = false)
    private String wantedValues;

    // last_value 는 MySQL 8 의 예약어다.
    @Column(name = "last_read_value", length = 200)
    private String lastReadValue;

    @Column(name = "poll_minutes", nullable = false)
    private int pollMinutes;

    @Column(name = "next_read_at", nullable = false)
    private LocalDateTime nextReadAt;

    @Column(name = "deadline_at")
    private LocalDateTime deadlineAt;

    @Column(name = "failing_since")
    private LocalDateTime failingSince;

    @Column(name = "read_error", length = 1000)
    private String readError;

    @Column(name = "wait_status", length = 16, nullable = false)
    // schema-overlap: ending 을 모르는 옛 버전은 waiting·ready 만 골라 읽어 그 줄을 이미 거둔 기다림으로 다룬다 — 명령을 마저 끝내지
    // 않을 뿐이고, 그것은 옛 버전이 샌드박스에 닿지 못한 취소에서 하던 그대로다.
    @StoredCodes(value = {"waiting", "ready", "told", "dropped", "ending", "cancelled"},
            unread = "살피지도 전하지도 않는다")
    private String waitStatus;

    @Column(name = "outcome", length = 16)
    @StoredCodes(value = {"met", "expired", "unreadable", "gone"},
            unread = "오지 않은 것으로 전한다")
    private String outcome;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "ready_at")
    private LocalDateTime readyAt;

    @Column(name = "told_at")
    private LocalDateTime toldAt;

    @Column(name = "told_workflow_id", length = 64)
    private String toldWorkflowId;
}
