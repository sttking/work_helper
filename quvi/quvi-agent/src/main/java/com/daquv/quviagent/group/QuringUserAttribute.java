package com.daquv.quviagent.group;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.BooleanIntegerConverter;
import com.daquv.quviagent.support.Ids;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 계정이 지닌 Request Attribute 의 값 하나 — 값이 여럿인 이름은 줄이 여럿이다. */
@Entity
@Table(name = "quring_user_attribute")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringUserAttribute extends InsertedRow<Long> {

    @Id
    @Column(name = "attribute_id", nullable = false)
    private Long attributeId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "attribute_nm", length = 100, nullable = false)
    private String name;

    @Column(name = "attribute_value", length = 1000, nullable = false)
    private String value;

    @Column(name = "value_no", nullable = false)
    private Integer valueNo;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "multi_valued", nullable = false)
    private Boolean multiValued;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_cd", length = 20, nullable = false)
    private AttributeSource source;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringUserAttribute(String userId, String name, String value, int valueNo, boolean multiValued,
                          AttributeSource source, String by, LocalDateTime at) {
        this.attributeId = Ids.newLong();
        this.userId = userId;
        this.name = name;
        this.value = value;
        this.valueNo = valueNo;
        this.multiValued = multiValued;
        this.source = source;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    @Override
    public Long getId() {
        return attributeId;
    }
}
