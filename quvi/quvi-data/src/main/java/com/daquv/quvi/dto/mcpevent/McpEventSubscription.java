package com.daquv.quvi.dto.mcpevent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP Event 구독 하나 — 누가(구독한 사람) 어느 조건을 어떤 인자로 어떻게 받는가와, 그 구독의 확인·알림 상태. 구독마다
 * {@code quvi_text_store} 의 칸 하나다. 설정은 MCP client 의 요청(또는 운영자가 받는 곳으로 건 구독)이, 상태는 확인 tick 이 쓴다 —
 * 저장소가 쓰기 직전에 최신본을 다시 읽어 자기 몫만 얹는다.
 *
 * <p>조건 SQL 은 늘 {@link #userId} 의 신원으로 돈다 — 그 사람의 Access Rule·Masking 과, 마지막으로 그 사람의 token 이 실어 온
 * Request Attribute({@link #requestAttributes})로.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class McpEventSubscription {

    private String id;
    private Long universeId;
    private String conditionId;
    private String eventName;
    private String userId;
    private Map<String, Object> arguments = new LinkedHashMap<>();
    private Mode mode;

    /** webhook 이면 client 의 https 주소. */
    private String url;
    /** webhook 이면 client 가 준 {@code whsec_} 비밀 — at-rest 키가 있으면 암호문이다. */
    private String secret;
    /** recipient 면 Notification 받는 곳의 이름 — 주소가 아니다. 보낼 때마다 그 이름을 Universe 의 받는 곳에서 다시 찾는다. */
    private String recipient;
    private Instant verifiedAt;

    private Instant createdAt;
    /** 이 시각이 지나면 확인을 멈추고 지운다. poll·push 는 마지막으로 받아 간 때부터, webhook 은 허락한 TTL 로 센다. */
    private Instant expiresAt;
    private Instant lastSeenAt;

    /** 구독한 사람의 token 이 마지막으로 실어 온 Request Attribute. */
    private Map<String, List<String>> requestAttributes = new LinkedHashMap<>();

    /** 운영자가 끊었다 — 다음 요청이 한 번 거절을 받고 이 칸이 지워진다. */
    private Instant cutAt;
    private String cutBy;

    // ── 확인 상태 ──
    private Instant lastCheckAt;
    /** 마지막 확인이 실패했으면 그 사유. 성공이면 null. */
    private String lastCheckError;
    private Integer lastRowCount;
    private Boolean lastMet;
    private List<String> seenKeys = new ArrayList<>();
    /**
     * 조건의 키 칸이나 알림 방식이 바뀌어 {@link #seenKeys} 가 새 결과와 맞지 않는다 — 다음에 성공한 확인이 버리고 다시 쌓는다.
     * 그때 지금 행을 알리지 않고 본 것으로 삼는 것은 {@link #lastMet} 이 true 인 구독뿐이다.
     */
    private boolean rebaseline;

    // ── 알림 ──
    private long lastSeq;
    private List<Occurrence> events = new ArrayList<>();
    /** webhook 이 받았다고 답한(또는 포기한) 마지막 seq. */
    private long deliveredSeq;
    private int deliveryAttempts;
    private Instant nextDeliveryAt;
    private Instant lastDeliveryAt;
    /** 마지막 알림의 결과 — HTTP 상태, {@code taken}(poll 이 가져감), 실패 분류, 또는 Notification 의 SENT·HELD·REFUSED. */
    private String lastDeliveryResult;
    /** 마지막 결과의 사유 — Notification 이 보류·거절한 까닭. 없으면 null. */
    private String lastDeliveryDetail;
    private Instant deliveryFailedSince;

    /** RECIPIENT 는 운영자가 화면에서 Notification 받는 곳으로 건 구독이다 — client 가 만들지 않는다. */
    public enum Mode { POLL, PUSH, WEBHOOK, RECIPIENT }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Occurrence {
        private long seq;
        private String eventId;
        private Instant timestamp;
        private JsonNode data;
    }
}
