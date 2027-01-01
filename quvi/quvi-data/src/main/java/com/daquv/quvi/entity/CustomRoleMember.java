package com.daquv.quvi.entity;

import jakarta.persistence.Column;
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

import java.time.LocalDateTime;

@Entity
@Table(name = "quvi_custom_role_member")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CustomRoleMember {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_custom_role_member")
    @SequenceGenerator(name = "seq_quvi_custom_role_member", sequenceName = "seq_quvi_custom_role_member",
            allocationSize = 1)
    @Column(name = "custom_role_member_id", nullable = false)
    private Long customRoleMemberId;

    @Column(name = "custom_role_id", nullable = false)
    private Long customRoleId;

    @Column(name = "user_id", nullable = false, length = 100)
    private String userId;

    @Column(name = "granted_by", nullable = false, length = 100)
    private String grantedBy;

    @Column(name = "granted_at", nullable = false)
    private LocalDateTime grantedAt;

    @Builder
    public CustomRoleMember(Long customRoleId, String userId, String grantedBy) {
        this.customRoleId = customRoleId;
        this.userId = userId;
        this.grantedBy = grantedBy;
        this.grantedAt = LocalDateTime.now();
    }
}
