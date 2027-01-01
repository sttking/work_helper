package com.daquv.quviagent.push;

import com.daquv.quviagent.storedvalue.StoredCodes;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 휴대폰에 알릴 일 하나. 이 줄을 쓴 인스턴스가 그 일을 맡은 것이고, 휴대폰의 연결을 쥔 인스턴스가 읽어 보낸다. */
@Entity
@Table(name = "quring_push_notice")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
class QuringPushNotice implements Persistable<String> {

    @Id
    @Column(name = "notice_id", length = 64, nullable = false)
    private String noticeId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "notice_kind", length = 16, nullable = false)
    @StoredCodes(value = {"waiting", "message", "answer", "call", "test", "none"},
            unread = "그 알림을 보내지 않는다")
    private String noticeKind;

    /** 누르면 열 화면. */
    @Column(name = "open_path", length = 300, nullable = false)
    private String openPath;

    /** 알릴 일이 생긴 때(epoch ms). */
    @Column(name = "noticed_at", nullable = false)
    private long noticedAt;

    /** 이때가 지나면 보내지 않는다(epoch ms). */
    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    @Override
    public String getId() {
        return noticeId;
    }

    // 늘 INSERT 다 — 앞서 읽고 고치는 저장(merge)이면 겹친 두 인스턴스가 모두 썼다고 안다.
    @Override
    public boolean isNew() {
        return true;
    }
}
