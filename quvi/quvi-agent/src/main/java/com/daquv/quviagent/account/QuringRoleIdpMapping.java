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

/** "IdP 속성 {@code attrName} 이 {@code attrValue} 면 {@code role}" 한 줄. */
@Entity
@Table(name = "quvi_role_idp_mapping")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringRoleIdpMapping {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_role_idp_mapping")
    @SequenceGenerator(name = "seq_quvi_role_idp_mapping", sequenceName = "seq_quvi_role_idp_mapping", allocationSize = 1)
    @Column(name = "role_idp_mapping_id", nullable = false)
    private Long roleIdpMappingId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role_cd", length = 30, nullable = false)
    private Role role;

    @Column(name = "attr_name", length = 100, nullable = false)
    private String attrName;

    @Column(name = "attr_value", length = 200, nullable = false)
    private String attrValue;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    QuringRoleIdpMapping(Role role, String attrName, String attrValue, String createdBy, LocalDateTime createdAt) {
        this.role = role;
        this.attrName = attrName;
        this.attrValue = attrValue;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }
}
