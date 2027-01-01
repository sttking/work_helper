package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 한 사람이 조회 목적을 고른 한 번 — 로그인 때의 선택, 접속 중의 변경, 목적을 실어 온 호출이 각각 한 줄이다.
 *
 * <p>invariant: append-only. 고친 목적은 새 줄이고, 그 전에 물은 turn 은 그 전 줄을 가리킨 채 남는다.
 * 목적의 이름은 고른 때의 것을 담는다 — 목록에서 이름을 고쳐도 지난 기록은 그때 본 이름으로 읽힌다.
 */
@Entity
@Table(name = "quvi_inquiry_purpose_choice")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InquiryPurposeChoice {

    @Id
    @Column(name = "id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_inquiry_purpose_choice")
    @SequenceGenerator(name = "seq_quvi_inquiry_purpose_choice", sequenceName = "seq_quvi_inquiry_purpose_choice",
            allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false, updatable = false)
    private Long universeId;

    @Column(name = "user_id", length = 255, nullable = false, updatable = false)
    private String userId;

    @Column(name = "purpose_code", length = 50, nullable = false, updatable = false)
    private String purposeCode;

    // 폭은 앱이 받는 글자 수(이름 200·사유 500)의 4배다 — byte 로 재는 DBMS 에서도 한 글자 4 byte 까지 들어간다.
    @Column(name = "purpose_name", length = 800, nullable = false, updatable = false)
    private String purposeName;

    @Column(name = "reason", length = 2000, updatable = false)
    private String reason;

    @Column(name = "channel", length = 30, updatable = false)
    private String channel;

    @Column(name = "client_ip", length = 45, updatable = false)
    private String clientIp;

    @Column(name = "chosen_at", nullable = false, updatable = false)
    private LocalDateTime chosenAt;

    @Builder
    private InquiryPurposeChoice(Long universeId, String userId, String purposeCode, String purposeName, String reason,
                                 String channel, String clientIp, LocalDateTime chosenAt) {
        this.universeId = universeId;
        this.userId = userId;
        this.purposeCode = purposeCode;
        this.purposeName = purposeName;
        this.reason = reason;
        this.channel = channel;
        this.clientIp = clientIp;
        this.chosenAt = chosenAt;
    }
}
