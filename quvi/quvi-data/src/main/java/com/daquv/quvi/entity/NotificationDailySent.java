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

import java.time.LocalDate;

/**
 * 받는 곳 하나가 하루(KST)에 받은 Notification 수 — 하루 상한의 자리. 지난 날의 행은 다음 자리 잡기가 걷고, Universe 해체가 함께
 * 지운다.
 */
@Entity
@Table(name = "quvi_notification_daily_sent")
@IdClass(NotificationDailySentId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationDailySent {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    /** 받는 곳의 고정 id — 이름을 바꿔도 같은 수를 센다. */
    @Id
    @Column(name = "recipient_id", length = 100, nullable = false)
    private String recipientId;

    @Id
    @Column(name = "sent_day", nullable = false)
    private LocalDate sentDay;

    @Column(name = "sent_count", nullable = false)
    private int sentCount;
}
