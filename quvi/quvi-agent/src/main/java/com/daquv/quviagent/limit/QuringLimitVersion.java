package com.daquv.quviagent.limit;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 한도를 한 번 바꾼 것 — 바꾼 뒤의 내용 전체는 {@code quring_text_store} 에 {@link LimitVersions#TEXTS} 로 있다.
 *
 * <p>invariant: 더하기만 한다(setter 가 없다). Audit Log 의 보관 기간도 이 줄을 지우지 않는다(BND-I3).
 */
@Entity
@Table(name = "quring_limit_version")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringLimitVersion extends InsertedRow<Long> {

    // 배포에 하나인 오르는 번호 — 같은 순간의 두 바꿈은 기본 키가 하나를 거절한다.
    @Id
    @Column(name = "version_no", nullable = false)
    private Long versionNo;

    @Column(name = "limit_kind", length = 64, nullable = false)
    @StoredCodes(value = {"group-restrictions", "domain-users", "box-switch", "person-box-switch", "always-ask", "pc-files", "allowances"},
            unread = "적힌 글자 그대로 보인다")
    private String limitKind;

    @Column(name = "target", length = 255, nullable = false)
    private String target;

    @Column(name = "changed_by", length = 100, nullable = false)
    private String changedBy;

    // UTC 벽시계.
    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt;

    QuringLimitVersion(long versionNo, String limitKind, String target, String changedBy, LocalDateTime changedAt) {
        this.versionNo = versionNo;
        this.limitKind = limitKind;
        this.target = target;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
    }

    @Override
    public Long getId() {
        return versionNo;
    }
}
