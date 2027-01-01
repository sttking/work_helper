package com.daquv.quviagent.pccall;

import java.time.LocalDateTime;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.BooleanIntegerConverter;
import com.daquv.quviagent.support.NullableBooleanIntegerConverter;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * PC call 하나의 짧은 값과 상태. 긴 글(인자·판정의 이유·결과·거절의 말·표시의 글)은 {@code quring_text_store} 에 있다. 시각은 UTC 벽시계다.
 * 상태는 {@link QuringPcCallRepository} 의 조건부 갱신으로만 바뀐다.
 */
@Entity
@Table(name = "quring_pc_call")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringPcCall {

    @Id
    @Column(name = "call_id", length = 32, nullable = false)
    private String callId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "server_name", length = 100, nullable = false)
    private String serverName;

    @Column(name = "call_kind", length = 32, nullable = false)
    @StoredCodes(value = {},
            unread = "등록한 MCP Server 도 자기 종류를 정하므로 모르는 종류는 그 서버의 것으로 읽는다 — 기본 종류를 더하면 한 배포 먼저 읽게 한다")
    private String callKind;

    @Column(name = "target", length = 128, nullable = false)
    private String target;

    @Column(name = "requires", length = 200)
    private String requires;

    @Column(name = "status", length = 16, nullable = false)
    @StoredCodes(value = {"pending", "approved", "rejected", "done", "failed", "expired"},
            unread = "기다리지도 승인되지도 않은 호출이라 실행되지 않는다")
    private String status;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "unasked", nullable = false)
    private boolean runUnasked;

    @Column(name = "device", length = 128)
    private String device;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "flagged_at")
    private LocalDateTime flaggedAt;

    /** 샌드박스의 명령이 끝난 결과를 읽은 때 — quring 자신의 호출에만 선다(RD-I12). */
    @Column(name = "collected_at")
    private LocalDateTime collectedAt;

    /** 결과를 대화에 알린 때 — 한 번만 선다(RD-I12). */
    @Column(name = "told_at")
    private LocalDateTime toldAt;

    /** quring 이 실행을 맡은 승인된 호출을 실행하기 시작한 때 — 조건부 갱신 한 번으로만 서서, 두 장치·두 인스턴스 가운데 하나만 실행한다(RD-I31). */
    @Column(name = "started_at")
    private LocalDateTime startedAt;

    /** 반입({@code ship_send})의 마지막으로 보고된 단계 — {@code DONE}·{@code FAILED} 가 서면 더는 바뀌지 않는다(RD-I34). */
    @Column(name = "ship_stage", length = 16)
    private String shipStage;

    /** 그 단계를 보고한 기기 — 앱이 밝힌 이름, quring 이 올린 것이면 그 기기 이름 뒤에 그렇다고 적는다. */
    @Column(name = "ship_device", length = 128)
    private String shipDevice;

    @Column(name = "ship_reported_at")
    private LocalDateTime shipReportedAt;

    /** 대상에서 크기와 sha256 을 다시 확인했는가 — 말하기 전에는 null. */
    @Convert(converter = NullableBooleanIntegerConverter.class)
    @Column(name = "ship_verified")
    private Boolean shipRemoteVerified;

    /** 이번 업로드가 보낸 바이트(이어 올린 앞부분 포함) — 업로드가 시작하기 전에는 null. */
    @Column(name = "ship_sent_bytes")
    private Long shipSentBytes;

    /** 이번 업로드가 시작한 바이트 — 0, 또는 확인한 앞부분 뒤에서 이어 올린 자리. */
    @Column(name = "ship_resumed_from")
    private Long shipResumedFrom;

    /** 호출을 받은 프로세스 — 기다리는 요청, 파일, 앱의 연결이 거기 있다. */
    @Column(name = "owner_instance", length = 64)
    private String ownerInstance;

    @Column(name = "owner_boot_id", length = 64)
    private String ownerBootId;

    void ownedBy(AgentInstance owner) {
        this.ownerInstance = owner.instanceId();
        this.ownerBootId = owner.bootId();
    }

    QuringPcCall(String callId, String sessionId, String userId, String serverName, String callKind, String target,
                 String requires, boolean runUnasked, LocalDateTime createdAt, LocalDateTime expiresAt) {
        this.callId = callId;
        this.sessionId = sessionId;
        this.userId = userId;
        this.serverName = serverName;
        this.callKind = callKind;
        this.target = target;
        this.requires = requires;
        this.status = PcCalls.PENDING;
        this.runUnasked = runUnasked;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }
}
