package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "quvi_pr_selected_entry")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PrSelectedEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_pr_selected_entry")
    @SequenceGenerator(name = "seq_quvi_pr_selected_entry", sequenceName = "seq_quvi_pr_selected_entry", allocationSize = 1)
    @Column(name = "entry_id", nullable = false)
    private Long entryId;

    @Column(name = "version_id", nullable = false)
    private Long versionId;

    /**
     * 표시 전용 라벨 (바이트 안전 절단). <b>identity 가 아니다</b> — 잘린 값이라 서로 다른 두 항목이
     * 같은 라벨을 가질 수 있다. 매칭은 {@link #entryKeyHash} 로 한다.
     *
     */
    @Column(name = "entry_key", nullable = false, length = 500)
    private String entryKey;

    /**
     * 대조용 고정폭 지문 (SHA-256 hex). 매칭의 유일한 근거. v2.6.0 이전에 저장된 행은 {@code null} 이고 어느 항목과도
     * 맞지 않는다 — {@code entryKey} 로 폴백하면 라벨로 매칭하게 된다.
     */
    @Column(name = "entry_key_hash", length = 64)
    private String entryKeyHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Builder
    public PrSelectedEntry(Long versionId, String entryKey, String entryKeyHash) {
        this.versionId = versionId;
        this.entryKey = entryKey;
        this.entryKeyHash = entryKeyHash;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
