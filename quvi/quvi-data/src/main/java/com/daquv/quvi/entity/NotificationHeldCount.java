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

/**
 * 받는 곳에 마지막으로 보낸 뒤 사유마다 보류한 Notification 수 — 다음에 나가는 알림이 싣고 지운다. Universe 해체가 함께 지운다.
 */
@Entity
@Table(name = "quvi_notification_held_count")
@IdClass(NotificationHeldCountId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationHeldCount {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Id
    @Column(name = "recipient_id", length = 100, nullable = false)
    private String recipientId;

    /** {@code NotificationOutcome.Reason#name()} — enum 이 아닌 글자로 둔다: 걷힌 사유의 옛 행이 읽기를 깨지 않게. */
    @Id
    @Column(name = "reason", length = 40, nullable = false)
    private String reason;

    @Column(name = "held_count", nullable = false)
    private int heldCount;
}
