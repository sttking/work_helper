package com.daquv.quviagent.usage;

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

/** 계정의 사용 창 하나의 5분 — 시각은 모두 UTC 벽시계다. */
@Entity
@Table(name = "quring_account_usage")
@IdClass(QuringAccountUsageId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAccountUsage extends InsertedRow<QuringAccountUsageId> {

    @Id
    @Column(name = "orchestrator", length = 16, nullable = false)
    private String orchestrator;

    @Id
    @Column(name = "account_nm", length = 100, nullable = false)
    private String accountName;

    @Id
    @Column(name = "window_nm", length = 16, nullable = false)
    private String windowName;

    @Id
    @Column(name = "bucket_start", nullable = false)
    private LocalDateTime bucketStart;

    @Column(name = "used_percent", nullable = false)
    private Integer usedPercent;

    @Column(name = "reset_at")
    private LocalDateTime resetAt;

    @Column(name = "read_at", nullable = false)
    private LocalDateTime readAt;

    @Override
    public QuringAccountUsageId getId() {
        return new QuringAccountUsageId(orchestrator, accountName, windowName, bucketStart);
    }

    @Builder
    QuringAccountUsage(String orchestrator, String accountName, String windowName, LocalDateTime bucketStart,
                       Integer usedPercent, LocalDateTime resetAt, LocalDateTime readAt) {
        this.orchestrator = orchestrator;
        this.accountName = accountName;
        this.windowName = windowName;
        this.bucketStart = bucketStart;
        this.usedPercent = usedPercent;
        this.resetAt = resetAt;
        this.readAt = readAt;
    }

    void replace(int percent, LocalDateTime reset, LocalDateTime at) {
        this.usedPercent = percent;
        this.resetAt = reset;
        this.readAt = at;
    }
}
