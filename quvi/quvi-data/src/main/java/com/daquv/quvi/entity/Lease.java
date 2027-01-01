package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 이름 붙은 배타 영역 하나 — 행은 키로 필요할 때 생긴다. 두 갈래가 같은 table 을 쓴다.
 *
 * <p><b>lease</b> 는 소유자 쌍(instance id + boot id)과 {@code leased_until} 을 적고, 놓으면 행을 지운다. 만료는 DB 시각으로
 * 판정하므로 인스턴스마다 시계가 달라도 같은 답이다. <b>울타리</b> 는 소유자 없이 트랜잭션 동안 행을 잠글 뿐이라
 * {@code leased_until} 이 늘 비어 있다 — 그래서 만료 정리가 울타리 행을 지우지 않는다.
 */
@Entity
@Table(name = "quvi_lease")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Lease {

    @Id
    @Column(name = "lease_key", length = 255, nullable = false)
    private String leaseKey;

    @Column(name = "owner_instance_id", length = 255)
    private String ownerInstanceId;

    @Column(name = "owner_boot_id", length = 36)
    private String ownerBootId;

    @Column(name = "leased_until")
    private LocalDateTime leasedUntil;
}
