package com.daquv.quviagent.apps;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 한 사람이 한 앱에 남긴 자국 — 핀을 꽂았는가, 마지막으로 연 때, 자기 목록에서 숨긴 때. 앱이 사라져도 줄은 남는다 — 가리키는 앱은 FK
 * 가 아니라 id 다. 핀도 연 적도 숨긴 적도 없는 줄은 두지 않는다.
 */
@Entity
@Table(name = "quring_app_mark")
@IdClass(QuringAppMarkId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAppMark extends InsertedRow<QuringAppMarkId> {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "app_id", length = 64, nullable = false)
    private String appId;

    // 0/1 — DBMS 마다 불리언 형이 달라 정수로 둔다.
    @Column(name = "pinned", nullable = false)
    private Integer pinned;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "pinned_at")
    private LocalDateTime pinnedAt;

    // 작은 것이 위 — null 은 순서를 정하지 않은 핀이다.
    @Column(name = "pin_order")
    private Integer pinOrder;

    @Column(name = "last_opened_at")
    private LocalDateTime lastOpenedAt;

    // 숨긴 때 — 비면 숨기지 않은 것이다.
    @Column(name = "hidden_at")
    private LocalDateTime hiddenAt;

    @Override
    public QuringAppMarkId getId() {
        return new QuringAppMarkId(userId, appId);
    }

    boolean isPinned() {
        return pinned != null && pinned == 1;
    }

    boolean isHidden() {
        return hiddenAt != null;
    }

    @Builder
    QuringAppMark(String userId, String appId, boolean pinned, LocalDateTime pinnedAt, LocalDateTime lastOpenedAt,
                  LocalDateTime hiddenAt) {
        this.userId = userId;
        this.appId = appId;
        this.pinned = pinned ? 1 : 0;
        this.pinnedAt = pinnedAt;
        this.lastOpenedAt = lastOpenedAt;
        this.hiddenAt = hiddenAt;
    }
}
