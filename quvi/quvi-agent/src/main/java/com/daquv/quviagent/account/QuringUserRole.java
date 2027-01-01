package com.daquv.quviagent.account;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "quvi_user_role")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringUserRole {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_user_role")
    @SequenceGenerator(name = "seq_quvi_user_role", sequenceName = "seq_quvi_user_role", allocationSize = 1)
    @Column(name = "user_role_id", nullable = false)
    private Long userRoleId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role_cd", length = 30, nullable = false)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_cd", length = 10, nullable = false)
    private RoleSource source;

    @Column(name = "granted_by", length = 100, nullable = false)
    private String grantedBy;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "granted_at", nullable = false)
    private LocalDateTime grantedAt;

    @Builder
    QuringUserRole(String userId, Role role, RoleSource source, String grantedBy, LocalDateTime grantedAt) {
        this.userId = userId;
        this.role = role;
        this.source = source;
        this.grantedBy = grantedBy;
        this.grantedAt = grantedAt;
    }
}
