package com.daquv.quviagent.account;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Custom Role 정의의 개정 한 줄 — 덧붙이기만 하고 고치지 않는다. 내용은 text store 에 있다. */
@Entity
@Table(name = "quring_custom_role_revision")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringCustomRoleRevision extends InsertedRow<String> {

    @Id
    @Column(name = "revision_id", length = 64, nullable = false)
    private String revisionId;

    @Column(name = "custom_role_id", nullable = false)
    private Long customRoleId;

    @Column(name = "revision_no", nullable = false)
    private int revisionNo;

    @Column(name = "kind", length = 16, nullable = false)
    @StoredCodes(value = {"create", "update", "holders", "idpMappings"},
            unread = "기록으로만 보인다")
    private String kind;

    @Column(name = "actor_id", length = 100, nullable = false)
    private String actorId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    QuringCustomRoleRevision(String revisionId, Long customRoleId, int revisionNo, String kind, String actorId,
                               LocalDateTime createdAt) {
        this.revisionId = revisionId;
        this.customRoleId = customRoleId;
        this.revisionNo = revisionNo;
        this.kind = kind;
        this.actorId = actorId;
        this.createdAt = createdAt;
    }

    @Override
    public String getId() {
        return revisionId;
    }
}
