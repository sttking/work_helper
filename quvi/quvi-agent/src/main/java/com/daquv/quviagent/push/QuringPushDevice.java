package com.daquv.quviagent.push;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 알림을 받을 휴대폰 앱 하나. {@code deviceId} 는 그 앱이 지닌 열쇠의 SHA-256 이고 열쇠는 어디에도 두지 않는다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_push_device")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
class QuringPushDevice {

    @Id
    @Column(name = "device_id", length = 64, nullable = false)
    private String deviceId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "login_session_id", length = 64, nullable = false)
    private String loginSessionId;

    @Column(name = "platform", length = 16, nullable = false)
    private String platform;

    @Column(name = "device_nm", length = 100)
    private String deviceNm;

    @Column(name = "notice_status", length = 16, nullable = false)
    @StoredCodes(value = {"on", "off"},
            unread = "알림을 보내지 않는다")
    private String noticeStatus;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** 사람이 앱을 연 마지막 때. */
    @Column(name = "seen_at", nullable = false)
    private LocalDateTime seenAt;

    /** 연결이 살아 있던 마지막 때. */
    @Column(name = "linked_at")
    private LocalDateTime linkedAt;

    /** 등록할 때 그 사람의 비밀번호가 마지막으로 바뀐 때. 계정 줄의 값과 같은지만 본다 — SQL 이 두 칸을 바로 견주므로 그 칸과 같은 변환기로 적는다. */
    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "password_changed_at")
    private LocalDateTime passwordChangedAt;
}
