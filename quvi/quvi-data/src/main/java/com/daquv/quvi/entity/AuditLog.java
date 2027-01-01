package com.daquv.quvi.entity;

import com.daquv.quvi.util.Utf8Text;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

/**
 * Audit Log의 한 줄 — 조작 한 건이다.
 *
 * <p>invariant: append-only. setter 가 없고 {@code updated_at} 도 없다. 고칠 수 있는 기록은
 * 기록이 아니다.
 *
 * <p>invariant: 막힌 조작도 같은 모양으로 여기 앉는다 — {@code allowed} 가 거짓이고 {@code reason}
 * 이 왜인지를 든다. 통과한 것만 남기면 "누가 무엇을 하려다 막혔나" 에 답할 곳이 없다.
 *
 * <p>invariant: {@code actor} 는 <b>실제로 한 것</b>이다. 사람이면 식별자, 사람이 아니면 무엇이
 * 했는지. 비우지 않고, 부른 사람을 대신 적지도 않는다.
 */
@Entity
@Table(name = "quvi_audit_log")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AuditLog {

    // 칸마다 컬럼 폭과 같은 UTF-8 바이트 상한 — 넘으면 자른다. 바이트인 이유는 Utf8Text(Oracle 은 바이트로 잰다).
    // 넘친 값을 그대로 두면 저장이 실패하고, 기록 경로는 그 실패를 삼키므로 조작의 줄이 통째로 사라진다 —
    // 잘린 기록이 없는 기록보다 낫다.

    /** 요청 요약의 UTF-8 바이트 상한. */
    public static final int MAX_SUMMARY_LENGTH = 2000;

    /** 사유의 UTF-8 바이트 상한. */
    public static final int MAX_REASON_LENGTH = 1000;

    private static final int MAX_ACTOR_LENGTH = 100;
    private static final int MAX_ACTION_LENGTH = 200;
    private static final int MAX_TARGET_LENGTH = 500;
    private static final int MAX_CLIENT_IP_LENGTH = 45;
    private static final int MAX_CHANNEL_LENGTH = 30;
    private static final int MAX_REQUEST_ID_LENGTH = 64;
    private static final int MAX_USER_AGENT_LENGTH = 300;
    private static final int MAX_TOKEN_ID_LENGTH = 100;
    private static final int MAX_ACTING_CLIENT_LENGTH = 200;
    private static final String ELLIPSIS = "…";

    @Id
    @Column(name = "audit_log_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_audit_log")
    @SequenceGenerator(name = "seq_quvi_audit_log", sequenceName = "seq_quvi_audit_log",
            allocationSize = 1)
    private Long auditLogId;

    @Column(name = "logged_at", nullable = false, updatable = false)
    private LocalDateTime loggedAt;

    @Column(name = "actor", length = 100, nullable = false)
    private String actor;

    @Column(name = "verb", length = 200, nullable = false)
    private String action;

    @Column(name = "target", length = 500)
    private String target;

    @Column(name = "allowed", nullable = false)
    private boolean allowed;

    @Column(name = "reason", length = 1000)
    private String reason;

    @Column(name = "request_summary", length = 2000)
    private String requestSummary;

    // 아래 네 칸은 요청에서 온 줄만 값을 갖는다 — 스케줄러·조건 배정·agent tool 줄과 옛 줄은 null.

    @Column(name = "client_ip", length = 45)
    private String clientIp;

    @Column(name = "channel", length = 30)
    private String channel;

    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "user_agent", length = 300)
    private String userAgent;

    // 아래 두 칸은 access token 을 실은 요청의 줄만 값을 갖는다 — token 의 jti, 그리고 token 이 사람을 대신해 부르는 쪽으로
    // 이름 댄 client(act.sub). 잘린 token id 는 quring 의 줄과 이어지지 않는다: 폭은 발급자들의 jti 보다 넉넉히 잡았다.

    @Column(name = "token_id", length = 100)
    private String tokenId;

    @Column(name = "acting_client", length = 200)
    private String actingClient;

    // 그 호출 때 행위자가 선 Universe — 계정을 지우면 배정이 비므로 줄이 든다. MCP 로 받은 도구 호출의 줄만 값을 갖고, 그 밖의
    // 줄과 옛 줄은 null.
    @Column(name = "universe_id")
    private Long universeId;

    @Builder
    public AuditLog(String actor, String action, String target, boolean allowed, String reason,
                    String requestSummary, String clientIp, String channel, String requestId,
                    String userAgent, String tokenId, String actingClient, Long universeId) {
        this.actor = truncate(actor, MAX_ACTOR_LENGTH);
        this.action = truncate(action, MAX_ACTION_LENGTH);
        this.target = truncateMarked(target, MAX_TARGET_LENGTH);
        this.allowed = allowed;
        this.reason = truncate(reason, MAX_REASON_LENGTH);
        this.requestSummary = truncate(requestSummary, MAX_SUMMARY_LENGTH);
        this.clientIp = truncate(clientIp, MAX_CLIENT_IP_LENGTH);
        this.channel = truncate(channel, MAX_CHANNEL_LENGTH);
        this.requestId = truncate(requestId, MAX_REQUEST_ID_LENGTH);
        this.userAgent = truncate(userAgent, MAX_USER_AGENT_LENGTH);
        this.tokenId = truncate(tokenId, MAX_TOKEN_ID_LENGTH);
        this.actingClient = truncate(actingClient, MAX_ACTING_CLIENT_LENGTH);
        this.universeId = universeId;
        // 시각은 기록하는 쪽이 찍는다 — 요청이 실어 온 시각을 믿지 않는다.
        this.loggedAt = LocalDateTime.now();
    }

    private static String truncate(String value, int maxBytes) {
        return Utf8Text.truncateToBytes(value, maxBytes);
    }

    // 대상은 사람이 읽는 이름이라 잘렸다는 것이 보여야 한다. 말줄임표(3바이트)까지 상한 안이다.
    private static String truncateMarked(String value, int maxBytes) {
        String cut = Utf8Text.truncateToBytes(value, maxBytes);
        if (cut == null || cut.length() == value.length()) {
            return cut;
        }
        return Utf8Text.truncateToBytes(value, maxBytes - ELLIPSIS.getBytes(StandardCharsets.UTF_8).length) + ELLIPSIS;
    }
}
