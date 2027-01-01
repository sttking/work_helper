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

@Entity
@Table(name = "quvi_custom_role")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringCustomRole {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_custom_role")
    @SequenceGenerator(name = "seq_quvi_custom_role", sequenceName = "seq_quvi_custom_role", allocationSize = 1)
    @Column(name = "custom_role_id", nullable = false)
    private Long customRoleId;

    @Column(name = "role_nm", length = 100, nullable = false)
    private String roleNm;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    QuringCustomRole(String roleNm, String description, String createdBy, LocalDateTime createdAt) {
        this.roleNm = roleNm;
        this.description = description;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    void describe(String roleNm, String description) {
        this.roleNm = roleNm;
        this.description = description;
    }
}
