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

/** 이름 붙은 배타 영역 한 줄 — 보유자 쌍과 만료. 시각은 DB 가 적는다. */
@Entity
@Table(name = "quring_lease")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringLease {

    @Id
    @Column(name = "lease_key", length = 128, nullable = false)
    private String leaseKey;

    @Column(name = "owner_instance_id", length = 64, nullable = false)
    private String ownerInstanceId;

    @Column(name = "owner_boot_id", length = 64, nullable = false)
    private String ownerBootId;

    @Column(name = "leased_until", nullable = false)
    @JavaType(DatabaseClock.class)
    private LocalDateTime leasedUntil;
}
