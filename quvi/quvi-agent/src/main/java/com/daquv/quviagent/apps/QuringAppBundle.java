package com.daquv.quviagent.apps;

import java.time.LocalDateTime;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 번들이 통째로 들어 있다는 표지 — 해시로 불변이라 한 번 쓰면 고치지 않는다. 파일 조각과 같은 트랜잭션에서, 조각보다 먼저 쓴다(같은 해시를 먼저 쓴 쪽이 이긴다). */
@Entity
@Table(name = "quring_app_bundle")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAppBundle implements Persistable<String> {

    @Id
    @Column(name = "bundle_hash", length = 64, nullable = false)
    private String bundleHash;

    @Column(name = "file_count", nullable = false)
    private int fileCount;

    @Column(name = "total_bytes", nullable = false)
    private long totalBytes;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    // 새 줄은 항상 INSERT 다 — merge 면 먼저 쓴 다른 인스턴스의 줄을 키 위반 없이 덮어써 둘 다 이겼다고 믿는다.
    @Transient
    @Getter(AccessLevel.NONE)
    private boolean fresh = true;

    @Override
    public String getId() {
        return bundleHash;
    }

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        fresh = false;
    }

    @Builder
    QuringAppBundle(String bundleHash, int fileCount, long totalBytes, LocalDateTime createdAt) {
        this.bundleHash = bundleHash;
        this.fileCount = fileCount;
        this.totalBytes = totalBytes;
        this.createdAt = createdAt;
    }
}
