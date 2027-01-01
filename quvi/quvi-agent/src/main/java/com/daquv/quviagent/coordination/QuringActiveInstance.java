package com.daquv.quviagent.coordination;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JavaType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.daquv.quviagent.storedtime.DatabaseClock;

/** 새 턴을 여는 인스턴스의 이름 한 줄. boot 가 아니라 이름이다 — 다시 떠도 자리는 그대로다. */
@Entity
@Table(name = "quring_active_instance")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringActiveInstance {

    @Id
    @Column(name = "slot", length = 16, nullable = false)
    private String slot;

    @Column(name = "instance_id", length = 64, nullable = false)
    private String instanceId;

    @Column(name = "changed_at", nullable = false)
    @JavaType(DatabaseClock.class)
    private LocalDateTime changedAt;
}
