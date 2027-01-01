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

/** 한 사람이 별표를 단 앱 하나. 앱이 사라져도 줄은 남는다 — 가리키는 앱은 FK 가 아니라 id 다. */
@Entity
@Table(name = "quring_app_star")
@IdClass(QuringAppStarId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAppStar extends InsertedRow<QuringAppStarId> {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "app_id", length = 64, nullable = false)
    private String appId;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "starred_at", nullable = false)
    private LocalDateTime starredAt;

    @Override
    public QuringAppStarId getId() {
        return new QuringAppStarId(userId);
    }

    @Builder
    QuringAppStar(String userId, String appId, LocalDateTime starredAt) {
        this.userId = userId;
        this.appId = appId;
        this.starredAt = starredAt;
    }
}
