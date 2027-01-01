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

/**
 * agent SSE 연결 하나가 어느 process 에 있는지 — 연결을 열 때 적고 닫을 때 지운다. 주기적으로 갱신하지 않으며, 살아 있는지는 소유
 * process 의 {@link RegisteredInstance} 로 판정한다.
 */
@Entity
@Table(name = "quvi_sse_connection")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SseConnection {

    @Id
    @Column(name = "conn_id", length = 36, nullable = false)
    private String connId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "owner_instance_id", length = 255, nullable = false)
    private String ownerInstanceId;

    @Column(name = "owner_boot_id", length = 36, nullable = false)
    private String ownerBootId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
