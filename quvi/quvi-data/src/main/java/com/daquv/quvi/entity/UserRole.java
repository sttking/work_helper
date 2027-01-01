package com.daquv.quvi.entity;

import com.daquv.quvi.config.security.QuviRole;
import jakarta.persistence.Column;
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

import java.time.LocalDateTime;

/**
 * 사람 하나에 붙은 역할 하나. 고치지 않는다 — 주는 것은 행을 세우는 것이고 거두는 것은 행을 지우는 것이다.
 *
 * <p>함정: 여기에 직접 쓰지 말 것 — {@code UserRoleService} 를 지난다. 마지막 Access Admin 보호와 Users Version 기록이
 * 거기 있다.
 */
@Entity
@Table(name = "quvi_user_role")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserRole {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_user_role")
    @SequenceGenerator(name = "seq_quvi_user_role", sequenceName = "seq_quvi_user_role", allocationSize = 1)
    @Column(name = "user_role_id", nullable = false)
    private Long userRoleId;

    @Column(name = "user_id", nullable = false, length = 100)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role_cd", nullable = false, length = 30)
    private QuviRole role;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_cd", nullable = false, length = 10)
    private UserRoleSource source;

    @Column(name = "granted_by", nullable = false, length = 100)
    private String grantedBy;

    @Column(name = "granted_at", nullable = false)
    private LocalDateTime grantedAt;

    @Builder
    public UserRole(String userId, QuviRole role, UserRoleSource source, String grantedBy) {
        this.userId = userId;
        this.role = role;
        this.source = source;
        this.grantedBy = grantedBy;
        this.grantedAt = LocalDateTime.now();
    }
}
