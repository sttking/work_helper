package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * 수집 한 벌 — 같은 Universe 에서 같은 담당자가 같은 수집 쿼리를 돌린 결과의 자리. version 축 밖이다.
 *
 * <p>계약: (universeId, queryFingerprint) 가 자연키. 지문은 {@code CodeAutoValueStore#fingerprint} 하나가
 * 만든다 — main 과 branch 가 같은 쿼리·담당자를 들면 같은 행을 보고, 쿼리를 바꾼 branch 는 자기 행에 모은다.
 */
@Entity
@Table(name = "quvi_code_collection")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CodeCollection {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_code_collection")
    @SequenceGenerator(name = "seq_quvi_code_collection", sequenceName = "seq_quvi_code_collection", allocationSize = 50)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "query_fingerprint", nullable = false, length = 64)
    private String queryFingerprint;

    @Column(name = "last_collected_at")
    private LocalDateTime lastCollectedAt;

    @Column(name = "last_collection_status", length = 20)
    private String lastCollectionStatus;

    @Column(name = "last_collection_message", length = 4000)
    private String lastCollectionMessage;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) this.createdAt = LocalDateTime.now();
    }
}
