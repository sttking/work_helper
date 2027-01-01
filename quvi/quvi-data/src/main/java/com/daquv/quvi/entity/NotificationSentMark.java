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
 * 받는 곳에 보낸 근거의 지문 — 중복 억제 시간 안에 같은 근거가 다시 오면 보류한다. 기본키 충돌로 받는 곳·지문마다 한 행만 선다.
 * 중복 억제 시간이 지난 행은 다음 자리 잡기가 걷고, Universe 해체가 함께 지운다.
 */
@Entity
@Table(name = "quvi_notification_sent_mark")
@IdClass(NotificationSentMarkId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationSentMark {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Id
    @Column(name = "recipient_id", length = 100, nullable = false)
    private String recipientId;

    /** 근거(SQL·행 수·행)의 SHA-256 hex. */
    @Id
    @Column(name = "fingerprint", length = 64, nullable = false)
    private String fingerprint;

    /** KST. */
    @Column(name = "sent_at", nullable = false)
    private LocalDateTime sentAt;
}
