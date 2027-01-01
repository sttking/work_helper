package com.daquv.quviagent.group;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.Ids;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** "IdP 의 이 값을 이 이름의 Request Attribute 로 지닌다" 한 줄. */
@Entity
@Table(name = "quring_idp_attribute_mapping")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringIdpAttributeMapping extends InsertedRow<Long> {

    @Id
    @Column(name = "mapping_id", nullable = false)
    private Long mappingId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_cd", length = 20, nullable = false)
    private IdpMappings.Source source;

    @Column(name = "idp_name", length = 255, nullable = false)
    private String idpName;

    @Column(name = "attribute_nm", length = 100, nullable = false)
    private String attributeName;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    QuringIdpAttributeMapping(IdpMappings.Source source, String idpName, String attributeName, String createdBy,
                                LocalDateTime createdAt) {
        this.mappingId = Ids.newLong();
        this.source = source;
        this.idpName = idpName;
        this.attributeName = attributeName;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    @Override
    public Long getId() {
        return mappingId;
    }
}
