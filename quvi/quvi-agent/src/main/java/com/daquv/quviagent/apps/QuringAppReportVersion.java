package com.daquv.quviagent.apps;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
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

/** 사람이 가진 앱의 Report Version 한 줄 — 그 저장이 남긴 번들의 해시. 쓴 뒤 고치지 않는다. */
@Entity
@Table(name = "quring_app_report_version")
@IdClass(QuringAppReportVersionId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAppReportVersion extends InsertedRow<QuringAppReportVersionId> {

    @Id
    @Column(name = "app_id", length = 64, nullable = false)
    private String appId;

    @Id
    @Column(name = "version_no", nullable = false)
    private Long versionNo;

    @Column(name = "bundle_hash", length = 64, nullable = false)
    private String bundleHash;

    @Column(name = "app_name", length = 255)
    private String appName;

    @Column(name = "saved_by", length = 16, nullable = false)
    @StoredCodes(value = {"OWNER", "OPERATOR", "UNTRACKED"},
            unread = "누가 저장했는지 모르는 것으로 보인다")
    private String savedBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "saved_at", nullable = false)
    private LocalDateTime savedAt;

    @Override
    public QuringAppReportVersionId getId() {
        return new QuringAppReportVersionId(appId, versionNo);
    }

    @Builder
    QuringAppReportVersion(String appId, Long versionNo, String bundleHash, String appName, String savedBy,
                             LocalDateTime savedAt) {
        this.appId = appId;
        this.versionNo = versionNo;
        this.bundleHash = bundleHash;
        this.appName = appName;
        this.savedBy = savedBy;
        this.savedAt = savedAt;
    }
}
