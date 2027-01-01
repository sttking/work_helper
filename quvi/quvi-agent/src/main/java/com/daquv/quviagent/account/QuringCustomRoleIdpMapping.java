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

/** "IdP 속성 {@code attrName} 이 {@code attrValue} 면 Custom Role {@code customRoleId}" 한 줄. */
@Entity
@Table(name = "quring_custom_role_idp_mapping")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringCustomRoleIdpMapping extends InsertedRow<Long> {

    @Id
    @Column(name = "custom_role_idp_mapping_id", nullable = false)
    private Long customRoleIdpMappingId;

    @Column(name = "custom_role_id", nullable = false)
    private Long customRoleId;

    @Column(name = "attr_name", length = 100, nullable = false)
    private String attrName;

    @Column(name = "attr_value", length = 200, nullable = false)
    private String attrValue;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    QuringCustomRoleIdpMapping(Long customRoleId, String attrName, String attrValue, String createdBy,
                                 LocalDateTime createdAt) {
        this.customRoleIdpMappingId = Ids.newLong();
        this.customRoleId = customRoleId;
        this.attrName = attrName;
        this.attrValue = attrValue;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    @Override
    public Long getId() {
        return customRoleIdpMappingId;
    }
}
