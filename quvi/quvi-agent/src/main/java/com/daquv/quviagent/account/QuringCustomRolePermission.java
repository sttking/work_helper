package com.daquv.quviagent.account;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.Ids;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Custom Role 에 묶인 권한 하나 — {@code permissionCd} 는 부품이 선언한 권한의 이름이다. */
@Entity
@Table(name = "quring_custom_role_permission")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringCustomRolePermission extends InsertedRow<Long> {

    @Id
    @Column(name = "custom_role_permission_id", nullable = false)
    private Long customRolePermissionId;

    @Column(name = "custom_role_id", nullable = false)
    private Long customRoleId;

    @Column(name = "permission_cd", length = 100, nullable = false)
    private String permissionCd;

    @Column(name = "granted_by", length = 100, nullable = false)
    private String grantedBy;

    @Column(name = "granted_at", nullable = false)
    private LocalDateTime grantedAt;

    @Builder
    QuringCustomRolePermission(Long customRoleId, String permissionCd, String grantedBy, LocalDateTime grantedAt) {
        this.customRolePermissionId = Ids.newLong();
        this.customRoleId = customRoleId;
        this.permissionCd = permissionCd;
        this.grantedBy = grantedBy;
        this.grantedAt = grantedAt;
    }

    @Override
    public Long getId() {
        return customRolePermissionId;
    }
}
