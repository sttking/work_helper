package com.daquv.quviagent.toolscreen;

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

/** Tool Screen 의 변경 하나. 쓴 뒤 고치지 않는다. */
@Entity
@Table(name = "quring_tool_screen_version")
@IdClass(QuringToolScreenVersionId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringToolScreenVersion extends InsertedRow<QuringToolScreenVersionId> {

    @Id
    @Column(name = "screen_id", length = 36, nullable = false)
    private String screenId;

    @Id
    @Column(name = "version_no", nullable = false)
    private Long versionNo;

    @Column(name = "change_kind", length = 16, nullable = false)
    @StoredCodes(value = {"set", "delete", "restore"},
            unread = "기록으로만 보인다")
    private String changeKind;

    @Column(name = "changed_by", length = 255, nullable = false)
    private String changedBy;

    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt;

    @Column(name = "change_reason", length = 500)
    private String reason;

    @Override
    public QuringToolScreenVersionId getId() {
        return new QuringToolScreenVersionId(screenId, versionNo);
    }

    @Builder
    QuringToolScreenVersion(String screenId, Long versionNo, String changeKind, String changedBy,
                            LocalDateTime changedAt, String reason) {
        this.screenId = screenId;
        this.versionNo = versionNo;
        this.changeKind = changeKind;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
        this.reason = reason;
    }
}
