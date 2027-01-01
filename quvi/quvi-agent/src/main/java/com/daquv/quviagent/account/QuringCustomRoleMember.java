package com.daquv.quviagent.account;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Custom Role 소유 한 줄 — quvi 의 표다. 이 줄을 IdP 로그인이 주었는지는 {@link QuringCustomRoleIdpHold} 가 지니고, 거기 없으면
 * 사람(Access Admin, 또는 quvi 의 화면)이 준 것이다.
 */
@Entity
@Table(name = "quvi_custom_role_member")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringCustomRoleMember {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_custom_role_member")
    @SequenceGenerator(name = "seq_quvi_custom_role_member", sequenceName = "seq_quvi_custom_role_member", allocationSize = 1)
    @Column(name = "custom_role_member_id", nullable = false)
    private Long customRoleMemberId;

    @Column(name = "custom_role_id", nullable = false)
    private Long customRoleId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "granted_by", length = 100, nullable = false)
    private String grantedBy;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "granted_at", nullable = false)
    private LocalDateTime grantedAt;

    @Builder
    QuringCustomRoleMember(Long customRoleId, String userId, String grantedBy, LocalDateTime grantedAt) {
        this.customRoleId = customRoleId;
        this.userId = userId;
        this.grantedBy = grantedBy;
        this.grantedAt = grantedAt;
    }
}
