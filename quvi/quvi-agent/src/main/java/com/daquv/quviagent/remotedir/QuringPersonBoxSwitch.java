package com.daquv.quviagent.remotedir;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.BooleanIntegerConverter;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 박스 관리자가 바꾼 한 사람의 사내 박스 스위치. 줄이 없는 사람은 켜져 있다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_person_box_switch")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringPersonBoxSwitch {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "switched_on", nullable = false)
    private boolean enabled;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringPersonBoxSwitch(String userId, boolean enabled, String updatedBy, LocalDateTime updatedAt) {
        this.userId = userId;
        this.enabled = enabled;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }
}
