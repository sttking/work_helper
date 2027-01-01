package com.daquv.quvi.entity;

import jakarta.persistence.Column;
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

/**
 * Universe ↔ Source 의 binding. 이 행들의 집합이 그 Universe 의 정체다.
 *
 * <p><b>행의 존재는 불변</b>. 이 행을 INSERT/DELETE 하는 것은 Universe 의 정체를
 * 바꾸는 것이고, 그건 다른 Universe 를 만드는 일이지 이 Universe 를 고치는 일이 아니다 —
 * 생성 트랜잭션 밖에서 이 테이블에 행을 넣거나 지우지 말 것.
 *
 * <p>소스를 가리키는 값은 {@code universeSourceId} 하나다. 종전에 사람이 읽는 이름(alias)을 함께
 * 들었으나 그 이름을 읽는 경로가 없어 걷었다(v2.9.12) — 저장·유일성·라우팅은 전부 이 id 로 돈다.
 */
@Entity
@Table(name = "quvi_universe_source")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UniverseSource {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_universe_source")
    @SequenceGenerator(name = "seq_quvi_universe_source", sequenceName = "seq_quvi_universe_source", allocationSize = 50)
    @Column(name = "universe_source_id", nullable = false)
    private Long universeSourceId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_kind", nullable = false, length = 16)
    private UniverseSourceKind sourceKind;

    @Column(name = "source_id", nullable = false)
    private Long sourceId;

    /** Fallback Policy Name — 결과 컬럼 하나에 정책이 다른 원본이 섞일 때 API 응답에 싣는 이름. 없으면 null. */
    @Column(name = "mask_policy_fallback_name", length = 200)
    private String maskPolicyFallbackName;

    @Builder
    public UniverseSource(Long universeId, UniverseSourceKind sourceKind, Long sourceId) {
        this.universeId = universeId;
        this.sourceKind = sourceKind;
        this.sourceId = sourceId;
    }

    public void nameMaskPolicyFallback(String name) {
        this.maskPolicyFallbackName = name;
    }
}
