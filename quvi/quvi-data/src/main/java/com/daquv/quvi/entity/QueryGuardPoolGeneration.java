package com.daquv.quvi.entity;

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
 * 한 DbSource 의 판정측 safe pool 세대. pool 을 바꾸는 트랜잭션이 올리고, 인스턴스는 자기가 반영한 값과
 * 달라지면 pool 을 다시 적재한다. 내용의 권위가 아니라 "바뀌었다"는 신호다.
 *
 * <p>값은 원자 UPDATE({@code QueryGuardPoolGenerationRepository#increment})로만 올린다 — 이 entity 를 읽어
 * 고쳐 저장하면 동시 커밋의 증가가 유실된다.
 */
@Entity
@Table(name = "quvi_yaja_pool_generation")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueryGuardPoolGeneration {

    @Id
    @Column(name = "db_connection_id", nullable = false)
    private Long dbConnectionId;

    @Column(name = "generation", nullable = false)
    private Long generation;
}
