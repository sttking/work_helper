package com.daquv.quviagent.apps;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 보고서 하나를 앱으로 옮긴 결과 한 줄 — 보고서마다 하나라, 옮긴 보고서는 한 앱만 가리킨다(옛 보고서 주소가 그 앱으로 간다).
 * 옮기지 못한 것도 까닭과 함께 남고, 다시 옮기면 그 줄을 바꾼다. 원본은 quvi-data 에 그대로 있다. 시각은 UTC 벽시계다.
 */
@Entity
@Table(name = "quring_report_move")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
class QuringReportMove extends InsertedRow<Long> {

    /** 저장된 값이라 이름을 바꾸지 않는다. */
    enum Outcome {
        /** 앱이 됐다 — {@code leftOut} 이 있으면 일부가 빠졌다. */
        CONVERTED,
        /** 옮기지 못했다 — 만든 것은 거뒀다. */
        FAILED,
        /** 옮기지 않았다(한도 등). 아무것도 만들지 않았다. */
        SKIPPED,
        /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 옮긴 것으로 치지 않는다. */
        UNREAD
    }

    @Id
    @Column(name = "move_id", nullable = false)
    private Long moveId;

    @Column(name = "report_id", nullable = false)
    private Long reportId;

    @Column(name = "owner_id", length = 100, nullable = false)
    private String ownerId;

    @Column(name = "report_title", length = 500)
    private String reportTitle;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 16, nullable = false)
    private Outcome outcome;

    @Column(name = "app_id", length = 64)
    private String appId;

    @Column(name = "reason", length = 1000)
    private String reason;

    @Column(name = "left_out", length = 1000)
    private String leftOut;

    @Column(name = "moved_at", nullable = false)
    private LocalDateTime movedAt;

    @Override
    public Long getId() {
        return moveId;
    }
}
