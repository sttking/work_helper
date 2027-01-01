package com.daquv.quviagent.market;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 고른 사람의 사용 한 번 — skill 은 그것을 부른 턴(열쇠는 Workflow id), 앱은 그 화면을 연 날(열쇠는 UTC 날짜). 같은 열쇠는 한 번만
 * 센다. 항목을 내려도 남는다.
 */
@Entity
@Table(name = "quring_market_use")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MarketUse extends InsertedRow<Long> {

    @Id
    @Column(name = "use_id", nullable = false)
    private Long useId;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "use_key", length = 100, nullable = false)
    private String useKey;

    @Column(name = "used_at", nullable = false)
    private LocalDateTime usedAt;

    @Override
    public Long getId() {
        return useId;
    }

    @Builder
    MarketUse(Long useId, Long itemId, String userId, String useKey, LocalDateTime usedAt) {
        this.useId = useId;
        this.itemId = itemId;
        this.userId = userId;
        this.useKey = useKey;
        this.usedAt = usedAt;
    }
}
