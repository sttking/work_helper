package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * MCP Event 구독 하나 — 이 행이 있어야 구독이 있다. 만료와 확인 차례를 가르는 시각만 든다. 설정·확인 상태·쌓인 알림은 text_store
 * (MCP_EVENT_SUB, "{universeId}:{subscriptionId}") 본문이다. Universe 해체가 함께 지운다.
 */
@Entity
@Table(name = "quvi_mcp_event_subscription")
@IdClass(McpEventSubscriptionRowId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class McpEventSubscriptionRow {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Id
    @Column(name = "subscription_id", length = 64, nullable = false)
    private String subscriptionId;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "last_seen_at")
    private LocalDateTime lastSeenAt;

    @Column(name = "last_check_at")
    private LocalDateTime lastCheckAt;
}
