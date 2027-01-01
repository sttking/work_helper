package com.daquv.quvi.entity;

import java.time.LocalDateTime;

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

/**
 * 살아 있는 quvi process 하나 — 기동이 적고 heartbeat 가 {@code seen_at} 을 DB 시각으로 늘리며, 정상 종료가 지운다. 늦은
 * heartbeat 는 죽은 것으로 보고 다른 인스턴스가 지우며 그 소유 기록도 함께 거둔다.
 */
@Entity
@Table(name = "quvi_instance")
@IdClass(RegisteredInstanceId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RegisteredInstance {

    @Id
    @Column(name = "instance_id", length = 255, nullable = false)
    private String instanceId;

    @Id
    @Column(name = "boot_id", length = 36, nullable = false)
    private String bootId;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "seen_at", nullable = false)
    private LocalDateTime seenAt;
}
